package ee.schimke.terrazzo.capture

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cards.bambuEntityIds
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.encodeHaAction
import ee.schimke.ha.rc.sharedDesignDependencies
import ee.schimke.terrazzo.BuildConfig
import ee.schimke.terrazzo.core.capture.CaptureManifest
import ee.schimke.terrazzo.core.capture.CaptureRedactor
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import ee.schimke.terrazzo.core.capture.CaptureTap
import ee.schimke.terrazzo.core.capture.SessionRecorder
import ee.schimke.terrazzo.dashboard.CardDesigns
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * The app's one session capture: what it shows, what it is told and what is tapped, recorded so a
 * problem can be replayed without the phone or the home (docs/testing/session-capture.md).
 *
 * Off until started, from Settings → Developer or over adb ([SessionCaptureProvider]). While it
 * runs a notification and a mark on the dashboard say so. A capture stays on the phone, out of
 * backups, until the person shares it or an adb shell reads it.
 */
object SessionCaptures {
  private const val TAG = "SessionCapture"
  private const val DIR = "session-captures"
  private const val EXTENSION = ".hacapture.zip"
  private const val KEEP = 5
  private const val IMAGE_MAX_PX = 1024
  private val NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private class Running(val id: String, val recorder: SessionRecorder)

  private val lock = Any()
  private var running: Running? = null

  /** Captures that ended but are still being saved, from their working directories. */
  private val saving = HashSet<String>()

  private val _active = MutableStateFlow<SessionRecorder?>(null)

  /** The running capture's recorder, or null. Surfaces report to it while it is there. */
  val active: StateFlow<SessionRecorder?> = _active.asStateFlow()

  private val _saved = MutableStateFlow<File?>(null)

  /** The capture last saved by this process, once its file can be read: after [active] is null. */
  val saved: StateFlow<File?> = _saved.asStateFlow()

  /**
   * Starts a capture and returns its id. [origins] are the home's addresses, which are taken out of
   * everything recorded, with [secrets].
   */
  fun start(
    context: Context,
    label: String = "",
    images: Boolean = true,
    origins: Collection<String> = emptyList(),
    secrets: Collection<String> = emptyList(),
    limits: SessionRecorder.Limits = SessionRecorder.Limits(),
  ): String =
    synchronized(lock) {
      check(running == null) { "Capture ${running?.id} is already running; stop it first" }
      val app = context.applicationContext
      // What an earlier process was recording when it died has no end and can't be read.
      directory(app)
        .listFiles { file -> file.isDirectory && file.name !in saving }
        ?.forEach { it.deleteRecursively() }
      val now = System.currentTimeMillis()
      // Named by the second; the next free one, when the last capture began in this one.
      val id =
        generateSequence(Instant.ofEpochMilli(now)) { it.plusSeconds(1) }
          .map(NAME::format)
          .first { it !in saving && !directory(app).resolve(it + EXTENSION).exists() }
      val recorder =
        SessionRecorder(
          dir = directory(app).resolve(id),
          manifest =
            CaptureManifest(
              label = label,
              appVersion = BuildConfig.VERSION_NAME,
              androidSdk = Build.VERSION.SDK_INT,
              startedAtMs = now,
              timeZone = ZoneId.systemDefault().id,
              images = images,
            ),
          redactor = CaptureRedactor(origins, secrets),
          limits = limits,
          withoutPictures = ::withoutPictures,
          onLimit = { reason ->
            Log.i(TAG, "Capture $id reached its $reason")
            // Off the caller's thread: it may be the main one, inside a composition.
            scope.launch { runCatching { stop(app) } }
          },
        )
      running = Running(id, recorder)
      CaptureTap.active = recorder
      _active.value = recorder
      CaptureNotification.show(app)
      // A recording left running with nothing happening still ends.
      scope.launch {
        kotlinx.coroutines.delay(limits.durationMs)
        if (synchronized(lock) { running?.recorder === recorder }) runCatching { stop(app) }
      }
      Log.i(TAG, "Capture $id started")
      id
    }

  /** Ends the running capture and returns its file, or null when none runs. Blocks on the disk. */
  fun stop(context: Context): File? {
    val app = context.applicationContext
    val ended =
      synchronized(lock) {
        val ended = running ?: return null
        running = null
        saving += ended.id
        CaptureTap.active = null
        // Before anyone hears it ended, and may start another with a notification of its own.
        CaptureNotification.cancel(app)
        _active.value = null
        ended
      }
    val file =
      try {
        ended.recorder.finish(directory(app).resolve(ended.id + EXTENSION))
      } finally {
        synchronized(lock) { saving -= ended.id }
      }
    list(app).drop(KEEP).forEach { it.delete() }
    _saved.value = file
    Log.i(TAG, "Capture ${ended.id} saved: ${file.length()} bytes")
    return file
  }

  /** Finished captures, newest first. */
  fun list(context: Context): List<File> =
    directory(context.applicationContext)
      .listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) }
      .orEmpty()
      .sortedByDescending { it.name }

  fun idOf(file: File): String = file.name.removeSuffix(EXTENSION)

  val runningId: String?
    get() = synchronized(lock) { running?.id }

  private fun directory(app: Context): File = app.noBackupFilesDir.resolve(DIR).apply { mkdirs() }

  /** Names the place [card] is drawn on [surface]: the same through every document it plays. */
  fun slot(surface: String, card: CardConfig, widgetId: Int? = null): String {
    if (widgetId != null) return "$surface-$widgetId"
    val digest =
      MessageDigest.getInstance("SHA-256").digest(card.raw.toString().encodeToByteArray())
    return "$surface-${card.type.substringAfter(':')}-" +
      digest.take(3).joinToString("") { "%02x".format(it) }
  }

  /**
   * The entities [card] draws: those its config names in any field (a `camera_image:`, a markdown
   * template), and for a Bambu Lab card, which finds its printer by device, the printers' own. A
   * template that goes through a whole domain (`states.light`) names none.
   */
  fun entities(card: CardConfig, snapshot: HaSnapshot): Set<String> =
    cardEntityIds(card) + named(card.raw, snapshot) + bambuEntityIds(card, snapshot)

  private fun named(
    element: kotlinx.serialization.json.JsonElement,
    snapshot: HaSnapshot,
  ): Set<String> =
    when (element) {
      is kotlinx.serialization.json.JsonObject ->
        element.values.flatMapTo(LinkedHashSet()) { named(it, snapshot) }
      is kotlinx.serialization.json.JsonArray ->
        element.flatMapTo(LinkedHashSet()) { named(it, snapshot) }
      is kotlinx.serialization.json.JsonPrimitive ->
        if (!element.isString) emptySet()
        else
          ENTITY_ID.findAll(element.content)
            .map { it.groupValues[1] }
            .filterTo(LinkedHashSet()) { it in snapshot.states }
    }

  /** Looked for from every word, since `states.sensor.porch` has one in it. */
  private val ENTITY_ID = Regex("""(?<![a-z0-9_])(?=([a-z][a-z0-9_]*\.[a-z0-9_]+))""")

  /** Whether where [card] is touched would give a code away. */
  fun touchesAreSecret(card: CardConfig): Boolean =
    cardEntityIds(card).any { it.startsWith("alarm_control_panel.") || it.startsWith("lock.") }

  /** Every entry the app holds of the design a card names, for a replay to look up afresh. */
  fun designs(designId: String?, designs: CardDesigns?): List<SessionRecorder.Design> =
    designId
      ?.let { designs?.byDesign?.entries?.get(it) }
      .orEmpty()
      .map { SessionRecorder.Design(it.key, it.device, it.bytes) }

  /** The home's shared entities (the sun) [documents] read besides their card's own. */
  fun sharedEntities(documents: Collection<ByteArray>): Set<String> =
    synchronized(sharedBy) {
      documents.flatMapTo(LinkedHashSet()) { bytes ->
        sharedBy.getOrPut(bytes) { sharedDesignDependencies(listOf(bytes)).keys }
      }
    }

  private val sharedBy = WeakHashMap<ByteArray, Set<String>>()

  fun action(surface: String, action: HaAction, outcome: String, slot: String? = null) {
    val recorder = _active.value ?: return
    if (action == HaAction.None) return
    recorder.action(surface, Json.parseToJsonElement(encodeHaAction(action)), outcome, slot)
  }

  fun widgetAction(widgetId: Int, action: HaAction, outcome: String) =
    action(CaptureSurfaces.WIDGET, action, outcome, "${CaptureSurfaces.WIDGET}-$widgetId")

  /** The pictures [card] may already have on screen: its entities', and any its config names. */
  fun pictureUrls(card: CardConfig, snapshot: HaSnapshot): Set<String> = buildSet {
    fun string(element: kotlinx.serialization.json.JsonElement?) =
      (element as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.takeIf { it.startsWith("/") || it.startsWith("http") }
    entities(card, snapshot).forEach { id ->
      string(snapshot.states[id]?.attributes?.get("entity_picture"))?.let(::add)
    }
    fun visit(element: kotlinx.serialization.json.JsonElement) {
      when (element) {
        is kotlinx.serialization.json.JsonObject ->
          element.forEach { (key, value) ->
            if (key == "image" || key == "picture") string(value)?.let(::add)
            visit(value)
          }
        is kotlinx.serialization.json.JsonArray -> element.forEach(::visit)
        else -> Unit
      }
    }
    visit(card.raw)
  }

  /**
   * Records [bitmap], loaded from [url], if a capture runs and hasn't got it. A camera's picture
   * changes at the same address, so it is the bitmap that says whether this one is new.
   */
  fun image(url: String, bitmap: Bitmap) {
    val recorder = _active.value ?: return
    if (!recorder.takesImages) return
    synchronized(seen) {
      if (seenBy?.get() !== recorder) {
        seen.clear()
        seenBy = WeakReference(recorder)
      }
      if (!seen.getOrPut(bitmap) { HashSet() }.add(url)) return
    }
    val at = recorder.elapsedMs
    // Encoding is slow and this is called as a card draws. The bitmap is Coil's, never recycled.
    scope.launch(oneByOne) {
      runCatching { recorder.image(url, png(bitmap), "png", at) }
        .onFailure { Log.w(TAG, "Couldn't record a picture: ${it.javaClass.simpleName}") }
    }
  }

  private val seen = WeakHashMap<Bitmap, MutableSet<String>>()
  private var seenBy: WeakReference<SessionRecorder>? = null

  /** So an address's pictures are recorded in the order they came. */
  private val oneByOne = Dispatchers.IO.limitedParallelism(1)

  private fun png(bitmap: Bitmap): ByteArray {
    val readable =
      if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false)
      else bitmap
    val scale = minOf(1f, IMAGE_MAX_PX.toFloat() / maxOf(readable.width, readable.height))
    val scaled =
      if (scale == 1f) readable
      else
        Bitmap.createScaledBitmap(
          readable,
          (readable.width * scale).toInt().coerceAtLeast(1),
          (readable.height * scale).toInt().coerceAtLeast(1),
          true,
        )
    return ByteArrayOutputStream()
      .also { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
      .toByteArray()
  }
}
