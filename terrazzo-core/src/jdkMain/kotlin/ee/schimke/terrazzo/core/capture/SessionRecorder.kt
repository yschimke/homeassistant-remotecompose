package ee.schimke.terrazzo.core.capture

import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.design.DeviceMatch
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Records one session capture into [dir]: every event as it is reported, stamped with the time it
 * was reported at, and the files they name, each once. All of it goes through [redactor] first, so
 * nothing secret reaches the disk.
 *
 * Only entities a recorded card uses are recorded ([watch]): a home has thousands, and what the
 * rest are doing is nobody's business. Safe to call from any thread; the writing happens on the
 * recorder's own.
 */
class SessionRecorder(
  private val dir: File,
  private val manifest: CaptureManifest,
  private val redactor: CaptureRedactor = CaptureRedactor(),
  private val limits: Limits = Limits(),
  private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
  /**
   * A document with the pictures inside it blank, for a capture that keeps none. One it throws on,
   * like every one when there is no such function, is recorded empty.
   */
  private val withoutPictures: (ByteArray) -> ByteArray = { error("Can't blank pictures") },
  /** The recording reached one of its [limits] and takes nothing more; the host should [finish]. */
  private val onLimit: (reason: String) -> Unit = {},
) : CaptureTap {
  class Limits(val durationMs: Long = 15 * 60_000L, val bytes: Long = 64L * 1024 * 1024)

  /** A design a card names, as the app holds it. */
  class Design(val key: DesignKey, val device: DeviceMatch?, val bytes: ByteArray)

  private val startedAt = nowMs()
  private val lock = Any()
  private val writer = Executors.newSingleThreadExecutor {
    Thread(it, "session-capture").apply { isDaemon = true }
  }
  private val events = dir.apply { mkdirs() }.resolve(CaptureArchive.EVENTS)

  private val watched = HashSet<String>()
  private val latest = HashMap<String, EntityState>()
  private val devices = HashMap<String, DeviceInfo>()
  private val fromSocket = HashSet<String>()
  private val cards = HashMap<String, CaptureEvent.Card>()
  private val shown = HashMap<String, Map<String, EntityState?>>()
  private val files = HashSet<String>()
  private val named = java.util.WeakHashMap<ByteArray, String>()
  private var latestSnapshot: HaSnapshot? = null
  private var bytesWritten = 0L
  private var eventCount = 0
  private var nextCall = 0
  private var stoppedBy: String? = null
  private var finished = false

  val elapsedMs: Long
    get() = nowMs() - startedAt

  val recorded: Int
    get() = synchronized(lock) { eventCount }

  init {
    writeManifest(manifest)
    writer.execute { events.writeText("") }
  }

  /**
   * The session with the home at [origin] is now [status]; its address is left out from here on.
   */
  fun connection(status: String, origin: String) =
    synchronized(lock) {
      redactor.addOrigin(origin)
      record { CaptureEvent.Connection(it, status) }
    }

  fun note(text: String) = record { CaptureEvent.Note(it, redactor.text(text)) }

  override fun states(snapshot: HaSnapshot) =
    synchronized(lock) {
      latestSnapshot = snapshot
      for (id in watched) {
        fromSocket += id
        state(id, snapshot, CaptureEvent.State.VIA_SOCKET)
      }
    }

  /** Records [entities] from now on, starting with what they are now if a push has said. */
  private fun watch(entities: Collection<String>) {
    for (id in entities) {
      if (!watched.add(id)) continue
      latestSnapshot?.let {
        fromSocket += id
        state(id, it, CaptureEvent.State.VIA_SCREEN)
      }
    }
  }

  /**
   * The sun as a design shades by it, and no finer: where it stands at a known time, or when it
   * rises, says where the home is. To a whole degree and a quarter of an hour that is a region.
   */
  private fun coarse(sun: EntityState): EntityState =
    EntityState(
      sun.entityId,
      sun.state,
      JsonObject(
        buildMap {
          for (key in HaSharedValues.values.mapNotNull { it.attribute }) {
            val value = sun.attributes[key] as? JsonPrimitive ?: continue
            val number = if (value.isString) null else value.doubleOrNull
            val time =
              if (value.isString) runCatching { Instant.parse(value.content) }.getOrNull() else null
            when {
              number != null -> put(key, JsonPrimitive(number.roundToInt()))
              time != null -> {
                val quarter = (time.epochSeconds / QUARTER_S.toDouble()).roundToLong() * QUARTER_S
                put(key, JsonPrimitive(Instant.fromEpochSeconds(quarter).toString()))
              }
              value.booleanOrNull != null -> put(key, value)
            }
          }
        },
      ),
    )

  private fun state(id: String, snapshot: HaSnapshot, via: String) {
    val now = snapshot.states[id]?.let { if (id == HaSharedValues.SUN) coarse(it) else it }
    val before = latest[id]
    // The registry can load after the states.
    val device = snapshot.devices[id]?.takeIf { now != null && it != devices[id] }
    if (now == before && device == null) return
    device?.let { devices[id] = it }
    if (now == null) latest.remove(id) else latest[id] = now
    // Together, so a password helper's `mode` attribute covers its state.
    val clean =
      redactor.obj(JsonObject((now?.attributes.orEmpty()) + ("state" to JsonPrimitive(now?.state))))
    record { t ->
      CaptureEvent.State(
        t = t,
        entity = id,
        state = now?.let { (clean["state"] as JsonPrimitive).content },
        attributes = JsonObject(clean - "state"),
        via = via,
        updatedAtMs = now?.lastUpdated?.toEpochMilliseconds(),
        changedAtMs = now?.lastChanged?.toEpochMilliseconds(),
        device = device,
      )
    }
  }

  fun dashboard(path: String?, dashboard: Dashboard) =
    synchronized(lock) {
      val json = CaptureJson.encodeToJsonElement(Dashboard.serializer(), dashboard)
      val file = file(redactor.json(json).toString().encodeToByteArray(), "json")
      if (dashboards.put(path, file) != file) {
        record { CaptureEvent.DashboardLoaded(it, path, file) }
      }
    }

  private val dashboards = HashMap<String?, String>()

  /**
   * [slot] now plays [document], drawn for [snapshot]. Reported as often as the host likes; only a
   * new document, or a change in how it is drawn, is recorded.
   */
  fun card(
    slot: String,
    surface: String,
    card: CardConfig,
    entities: Collection<String>,
    snapshot: HaSnapshot,
    document: ByteArray,
    source: String,
    look: CardLook,
    bindings: Boolean = true,
    designId: String? = null,
    designs: List<Design> = emptyList(),
    fallback: String? = null,
    actions: Map<Int, JsonElement> = emptyMap(),
    /** Entities its design reads besides the card's own, such as the sun. */
    shared: Collection<String> = emptyList(),
    designVariant: String? = null,
  ) =
    synchronized(lock) {
      watch(entities + shared)
      onScreen(entities + shared, snapshot)
      data(slot, entities, snapshot)
      val event =
        CaptureEvent.Card(
          t = 0,
          slot = slot,
          surface = surface,
          card = CardConfig(card.type, redactor.obj(card.raw)),
          document = document(document),
          source = source,
          look = look,
          bindings = bindings,
          designId = designId,
          designs = designs.map { CapturedDesign(it.key, it.device, document(it.bytes)) },
          designVariant = designVariant,
          fallback = fallback,
          actions = actions.mapValues { action(it.value) },
        )
      if (cards.put(slot, event) != event) record { event.copy(t = it) }
      if (surface == CaptureSurfaces.DASHBOARD) shown(slot, entities, snapshot)
    }

  /** [slot]'s composition has [snapshot]: what its player draws next frame. */
  fun shown(slot: String, entities: Collection<String>, snapshot: HaSnapshot) =
    synchronized(lock) {
      if (slot !in cards) return@synchronized
      onScreen(entities, snapshot)
      data(slot, entities, snapshot)
      val now = entities.associateWith { snapshot.states[it] }
      val before = shown.put(slot, now)
      val changed = now.filter { (id, state) -> before == null || before[id] != state }
      if (changed.isEmpty()) return@synchronized
      record { t ->
        CaptureEvent.Shown(t, slot, changed.mapValues { (id, state) -> summary(id, state) })
      }
    }

  /** A state as a person would name it, with the position of what moves. */
  private fun summary(id: String, state: EntityState?): String {
    if (state == null) return "missing"
    val clean = redactor.obj(JsonObject(state.attributes + ("state" to JsonPrimitive(state.state))))
    val position = (clean["current_position"] as? JsonPrimitive)?.content
    return (clean["state"] as JsonPrimitive).content + position?.let { " $it%" }.orEmpty()
  }

  /** Records what [slot]'s card draws besides its states, when that changed. */
  private fun data(slot: String, entities: Collection<String>, snapshot: HaSnapshot) {
    // A password helper's past is passwords.
    val ids =
      entities.filterTo(HashSet()) {
        (snapshot.states[it]?.attributes?.get("mode") as? JsonPrimitive)?.content != "password"
      }
    val now =
      HaSnapshot(
        history = snapshot.history.filterKeys { it in ids },
        statistics = snapshot.statistics.filterKeys { it in ids },
        forecasts = snapshot.forecasts.filterKeys { it in ids },
        listItems = snapshot.listItems.filterKeys { it in ids },
        // A statistic without an entity (`opower:electricity`) is no state of this home's.
        cardStatistics =
          snapshot.cardStatistics.filterValues { answer ->
            answer.buckets.keys.any { it in ids } &&
              answer.buckets.keys.all { it in ids || ':' in it }
          },
        temperatureUnit = snapshot.temperatureUnit,
      )
    if (now == (data.put(slot, now) ?: HaSnapshot())) return
    val json = CaptureJson.encodeToJsonElement(HaSnapshot.serializer(), now) as JsonObject
    // Each entity's by itself: an entity id is no field name, whatever word is in it.
    val clean = json.mapValues { (_, value) ->
      if (value is JsonObject) JsonObject(value.mapValues { redactor.json(it.value) }) else value
    }
    val file = file(JsonObject(clean).toString().encodeToByteArray(), "json")
    record { CaptureEvent.Data(it, slot, file) }
  }

  private val data = HashMap<String, HaSnapshot>()

  /** States a surface shows that no push has reported: demo mode, or a widget's stored ones. */
  private fun onScreen(entities: Collection<String>, snapshot: HaSnapshot) {
    entities
      .filter { it !in fromSocket }
      .forEach {
        state(it, snapshot, CaptureEvent.State.VIA_SCREEN)
      }
  }

  /** Whether pictures are recorded at all. */
  val takesImages: Boolean
    get() = manifest.images

  /** Whether [url] has no picture yet: false once one is recorded, or without pictures. */
  fun wantsImage(url: String): Boolean =
    manifest.images && synchronized(lock) { !finished && redactor.imageUrl(url) !in images }

  /** The last picture's file, by address. */
  private val images = HashMap<String, String>()

  /** What [url] showed [at] that time; the same picture again is not recorded. */
  fun image(url: String, bytes: ByteArray, extension: String, at: Long = elapsedMs) =
    synchronized(lock) {
      val name = redactor.imageUrl(url)
      if (!manifest.images) return@synchronized
      val file = file(bytes, extension)
      if (images.put(name, file) != file) record { CaptureEvent.Image(at, name, file) }
    }

  fun touch(slot: String, phase: String, x: Float, y: Float) = record {
    CaptureEvent.Touch(it, slot, phase, x, y)
  }

  fun action(surface: String, action: JsonElement, outcome: String, slot: String? = null) = record {
    CaptureEvent.Action(it, surface, action(action), outcome, slot)
  }

  /**
   * [data] without the text it submits to a password helper, which is a password before any state
   * says so. Only a helper known to take plain text keeps what was typed.
   */
  private fun submitted(domain: String?, service: String?, entity: String?, data: JsonObject) =
    synchronized(lock) {
      if (service != "set_value" || domain !in TEXT_DOMAINS) return@synchronized data
      val id = entity ?: (data["entity_id"] as? JsonPrimitive)?.content
      val mode = (latest[id] ?: latestSnapshot?.states?.get(id))?.attributes?.get("mode")
      if ((mode as? JsonPrimitive)?.content == "text") return@synchronized data
      (data["value"] as? JsonPrimitive)?.let { redactor.addSecret(it.content) }
      JsonObject(data + ("value" to JsonPrimitive(CaptureRedactor.REDACTED)))
    }

  private fun action(asked: JsonElement): JsonElement {
    fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.content
    val data = (asked as? JsonObject)?.get("serviceData") as? JsonObject
    val action =
      if (data == null) asked
      else
        JsonObject(
          asked +
            ("serviceData" to
              submitted(
                asked.string("domain"),
                asked.string("service"),
                asked.string("entityId"),
                data,
              )),
        )
    val clean = redactor.json(action)
    // A keypad press is one digit of a code.
    val keypad =
      clean is JsonObject &&
        (clean["type"] as? JsonPrimitive)?.content?.endsWith("AlarmKey") == true
    return if (keypad)
      JsonObject((clean as JsonObject) + ("key" to JsonPrimitive(CaptureRedactor.REDACTED)))
    else clean
  }

  override fun call(domain: String, service: String, entityId: String?, data: JsonObject): Int =
    synchronized(lock) {
      val id = nextCall++
      val clean = redactor.obj(submitted(domain, service, entityId, data))
      record { CaptureEvent.Call(it, id, domain, service, entityId, clean) }
      id
    }

  override fun callResult(id: Int, error: Throwable?) = record {
    val message = error?.let { e -> redactor.text(e.message ?: e::class.simpleName.orEmpty()) }
    CaptureEvent.CallResult(it, id, message)
  }

  /** Stops recording and zips the capture to [target]; the working directory goes. */
  fun finish(target: File): File {
    synchronized(lock) {
      check(!finished) { "This capture is already finished" }
      finished = true
      writeManifest(manifest.copy(durationMs = elapsedMs, stoppedBy = stoppedBy))
    }
    writer.shutdown()
    check(writer.awaitTermination(WRITE_TIMEOUT_S, TimeUnit.SECONDS)) {
      "The capture is still being written"
    }
    // Written beside and renamed, so a reader never sees half of one.
    val partial = File(target.path + ".part")
    partial.outputStream().use { CaptureArchive.zip(dir, it) }
    check(partial.renameTo(target)) { "Couldn't write $target" }
    dir.deleteRecursively()
    return target
  }

  private fun writeManifest(value: CaptureManifest) {
    val text = CaptureJson.encodeToString(CaptureManifest.serializer(), value)
    writer.execute { dir.resolve(CaptureArchive.MANIFEST).writeText(text) }
  }

  private fun record(event: (t: Long) -> CaptureEvent) {
    synchronized(lock) {
      if (finished || stoppedBy != null) return
      val t = elapsedMs
      val line = CaptureJson.encodeToString(CaptureEvent.serializer(), event(t)) + "\n"
      eventCount++
      bytesWritten += line.length
      writer.execute { events.appendText(line) }
      if (t >= limits.durationMs) limit("time limit")
      else if (bytesWritten >= limits.bytes) limit("size limit")
    }
  }

  private fun limit(reason: String) {
    stoppedBy = reason
    onLimit(reason)
  }

  private fun document(bytes: ByteArray): String =
    named.getOrPut(bytes) {
      val kept =
        if (manifest.images) bytes
        else runCatching { withoutPictures(bytes) }.getOrDefault(byteArrayOf())
      file(redactor.bytes(kept), "rc")
    }

  /** Writes [bytes] under a name from their content, once. */
  private fun file(bytes: ByteArray, extension: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).take(8)
    val name = CaptureArchive.FILES + hash.joinToString("") { "%02x".format(it) } + "." + extension
    if (!finished && stoppedBy == null && files.add(name)) {
      bytesWritten += bytes.size
      writer.execute { dir.resolve(name).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
    }
    return name
  }

  private companion object {
    const val WRITE_TIMEOUT_S = 20L
    const val QUARTER_S = 15 * 60L
    val TEXT_DOMAINS = setOf("input_text", "text")
  }
}
