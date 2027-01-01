package ee.schimke.ha.designserver

import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.designs.JvmCardPreviewRenderer
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.cards.PlacedDesignCardConverter
import ee.schimke.ha.rc.cards.PlainCards
import ee.schimke.ha.rc.components.HA_ACTION_NAME
import ee.schimke.ha.rc.components.HA_ENTITY_ACTION_NAME
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A person's own designs (`user:<id>`) on a small player's cards, beside others on one screen.
 *
 * The account's designs are known to who is signed in to it, not to a resolve, so the host sends
 * what its account lists ([Offered]: the manifest entry of each design its cards name), and this
 * server draws them from the bytes it has under that hash. A server without the account's designs
 * (the Home Assistant add-on) answers which it lacks ([Outcome.Missing]), and is sent them.
 *
 * Every other card of a screen is captured as part of the screen's own design; a published one is
 * already a document, so the screen is captured with room for it and it is put there
 * ([PlacedDesigns]). So is a device design of the library (`pack:<name>`) that a card on the screen
 * is set to.
 */
object OwnDesigns {
  /** What the ids of the library's device designs start with. */
  private const val PACK_PREFIX = "pack:"

  /** One design the host's account has: its manifest [entry], and its bytes when they were sent. */
  class Offered(val entry: DesignEntry, val data: ByteArray? = null)

  sealed interface Outcome {
    /** The card with its own designs in it: [match], whose [CardMatch.sha256] is [bytes]'. */
    class Drawn(val match: CardMatch, val bytes: ByteArray) : Outcome

    /** Designs the card needs that this server doesn't have: send their bytes. */
    class Missing(val sha256: List<String>) : Outcome
  }

  /** `ownDesigns`: a list of manifest entries, each with its bytes in base64 as `data`, if sent. */
  fun parse(json: JsonElement?): List<Offered> =
    (json as? JsonArray).orEmpty().take(MAX_OFFERED).mapNotNull { element ->
      val obj = element as? JsonObject ?: return@mapNotNull null
      val entry =
        runCatching { lenient.decodeFromJsonElement(DesignEntry.serializer(), obj) }.getOrNull()
          ?: return@mapNotNull null
      val text = obj["data"]?.primitiveOrNull?.contentOrNull
      val data = text?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
      Offered(entry, data)
    }

  /** A card that draws an own design: which of the screen's it is, and the slots it binds. */
  private class Own(
    val index: Int,
    val card: CardConfig,
    val entry: DesignEntry,
    val firstSlot: Int,
  )

  /**
   * [request]'s card with the own designs its cards name, or null when it names none that draws it
   * here: it is then resolved as any other. [stored] finds a design's bytes by hash, and
   * [keepsSent] is whether this server takes the bytes a request sends.
   */
  suspend fun resolve(
    generator: DesignGenerator,
    request: ResolveRequest,
    stored: (String) -> ByteArray?,
    keepsSent: Boolean,
  ): Outcome? {
    val packs = packDesigns(request.card, generator.library())
    if (request.ownDesigns.isEmpty() && packs.isEmpty()) return null
    if (keepsSent) request.ownDesigns.forEach(::keep)
    val snapshot = HaSnapshot(states = request.states, history = request.history)
    val own = mutableListOf<Own>()
    var slot = 0
    fun withRoom(card: JsonObject, chosen: String?): JsonObject {
      val type = card["type"]?.primitiveOrNull?.contentOrNull ?: return card
      // A card's own design is found by its config alone, as the apps have it.
      val config = CardConfig(type = type, raw = JsonObject(card - "design_id"))
      val designId = card["design_id"]?.primitiveOrNull?.contentOrNull ?: chosen
      val entry = designId?.let { entryFor(it, config, snapshot, request, packs) }
      if (entry != null) {
        val room = PlacedDesignCardConverter.card(own.size, slotsOf(config))
        own += Own(own.size, config, entry, slot)
        slot += slotsOf(config).size
        return room.raw
      }
      val children = card["cards"] as? JsonArray
      if (children == null || "entity" in card) {
        slot += slotsOf(config).size
        return JsonObject(card - "design_id")
      }
      return JsonObject(
        card - "design_id" +
          ("cards" to JsonArray(children.map { if (it is JsonObject) withRoom(it, null) else it })),
      )
    }
    val drawn = withRoom(request.card, request.designId)
    if (own.isEmpty()) return null
    val blobs =
      own
        .map { it.entry.sha256 }
        .distinct()
        .associateWith { sha ->
          stored(sha) ?: sent(sha) ?: generator.library().blob(sha)
        }
    blobs
      .filterValues { it == null }
      .keys
      .let {
        if (it.isNotEmpty()) return Outcome.Missing(it.toList())
      }
    // Always in a container: a screen's own document around the design.
    val container =
      if ("cards" in drawn) drawn
      else
        JsonObject(
          mapOf("type" to JsonPrimitive("vertical-stack"), "cards" to JsonArray(listOf(drawn))),
        )
    val match = CardResolve.resolveExact(generator, request.copy(card = container)) ?: return null
    val frame = generator.blob(match.sha256) ?: generator.library().blob(match.sha256)
    if (frame == null) return null
    val placed = own.map { it to blobs.getValue(it.entry.sha256)!! }
    val bytes = composed(match.sha256, frame, placed) ?: return null
    return Outcome.Drawn(
      match.copy(
        sha256 = Sha256.hex(bytes),
        blob = match.blob.replace(match.sha256, Sha256.hex(bytes)),
        bindings =
          match.bindings +
            placed.fold(emptyMap<String, JsonPrimitive>()) { all, (one, design) ->
              all + values(one, design, snapshot, request)
            },
        ownHeights = heights(placed, snapshot, request),
      ),
      bytes,
    )
  }

  private fun slotsOf(card: CardConfig): List<String> = CardDesignSlots.slotEntities(card).orEmpty()

  /**
   * The [library]'s entries of the device designs (`pack:<name>`) that cards in [card] are set to.
   * One card alone is resolved with its design as any other (`CardResolve.resolveChosen`); on a
   * screen of several each has to be put in its place, as a person's own is.
   */
  private fun packDesigns(card: JsonObject, library: DesignLibrary): List<DesignEntry> {
    val ids = mutableSetOf<String>()
    fun find(cards: JsonElement?) {
      for (child in (cards as? JsonArray).orEmpty()) {
        val obj = child as? JsonObject ?: continue
        obj["design_id"]
          ?.primitiveOrNull
          ?.contentOrNull
          ?.takeIf { it.startsWith(PACK_PREFIX) }
          ?.let(ids::add)
        find(obj["cards"])
      }
    }
    find(card["cards"])
    return if (ids.isEmpty()) emptyList()
    else library.designs.map { it.entry }.filter { it.designId in ids }
  }

  /**
   * The entry of [designId] that draws [card], as the apps pick it (`DesignsById.find`): one for
   * the card as it is, else for another state of its entity, else in another card style.
   */
  private fun entryFor(
    designId: String,
    card: CardConfig,
    snapshot: HaSnapshot,
    request: ResolveRequest,
    packs: List<DesignEntry>,
  ): DesignEntry? {
    val offered =
      (request.ownDesigns.map { it.entry }.filter { it.device == null } + packs)
        .filter { it.designId == designId && !it.revoked }
        .filter { it.key.surface == DesignSurface.MobileApp && it.slots == slotsOf(card).size }
    if (offered.isEmpty()) return null
    val key =
      CardDesignTemplates.selectedDesignKeyFor(
        CardConfig(card.type, PlainCards.of(card.raw)),
        snapshot,
        request.palette?.let { name -> ThemeStyle.entries.firstOrNull { it.name == name } }
          ?: ThemeStyle.entries.first(),
        request.dark,
        cardStyle = HaUberTheme.byId(request.cardStyle),
      ) ?: return null
    val fits =
      offered
        .filter { it.key.accepts(key) }
        .ifEmpty { offered.filter { it.key.acceptsInAnyState(key) } }
        .ifEmpty {
          val inAny = offered.filter { it.key.acceptsInAnyStyle(key) }
          val palette = request.palette?.let { DesignKey.bakedTheme(it, request.dark) }
          val theme = (inAny.firstOrNull { it.key.theme == palette } ?: inAny.firstOrNull())
          val inTheme = inAny.filter { it.key.theme == theme?.key?.theme }
          inTheme.filter { it.key.copy(theme = key.theme).accepts(key) }.ifEmpty { inTheme }
        }
    return fits.firstOrNull { it.key.variant == DesignKey.DEFAULT_VARIANT } ?: fits.firstOrNull()
  }

  /** What [own]'s card pushes into its [design], under the names they have on the screen. */
  private fun values(
    own: Own,
    design: ByteArray,
    snapshot: HaSnapshot,
    request: ResolveRequest,
  ): Map<String, JsonPrimitive> {
    val declared = namesIn(design)
    return with(CardResolve) { bindings(own, design, snapshot, request).toJson() }
      .filterKeys { it in declared }
      .flatMap { (name, value) ->
        // A shared value also under its own name: how a host knows that the screen reads it.
        listOfNotNull(
          nameOf(own, name) to value,
          (name to value).takeIf { HaSharedValues.isShared(name) },
        )
      }
      .toMap()
  }

  private fun bindings(
    own: Own,
    design: ByteArray,
    snapshot: HaSnapshot,
    request: ResolveRequest,
  ): CardSnapshotBindings {
    val card = CardDesignTemplates.designCard(own.card, snapshot)
    return CardDesignTemplates.playback(card, design).bindings(snapshot, request.clock)
  }

  private fun namesIn(design: ByteArray): Set<String> =
    RcDocumentCodec.decode(design, RcWireLimits()).namedVariables.mapTo(mutableSetOf()) {
      it.name.removePrefix(DesignLibrary.USER_PREFIX)
    }

  /** The name [own]'s value [name] has on the screen: its slots', and apart from other cards'. */
  private fun nameOf(own: Own, name: String): String =
    when {
      // Another card may declare the same one, and a player pushes a name to one value.
      HaSharedValues.isShared(name) -> "own${own.index}.${name.substringAfter(':')}"
      SLOT.containsMatchIn(name) -> offset(name, own.firstSlot)
      else -> "own${own.index}.$name"
    }

  private fun offset(text: String, by: Int): String =
    if (by == 0) text
    else SLOT.replace(text) { "${it.groupValues[1]}.s${it.groupValues[2].toInt() + by}" }

  private fun composed(
    frameSha: String,
    frame: ByteArray,
    placed: List<Pair<Own, ByteArray>>,
  ): ByteArray? {
    val id = "$frameSha " + placed.joinToString(" ") { (own, _) -> own.entry.sha256 }
    synchronized(composites) { composites[id]?.also { served[Sha256.hex(it)] = it } }
      ?.let {
        return it
      }
    val limits = RcWireLimits()
    val bytes =
      runCatching {
        val document =
          PlacedDesigns.place(
            RcDocumentCodec.decode(frame, limits),
            placed.map { (own, design) ->
              PlacedDesigns.Placed(
                marker = PlacedDesignCardConverter.marker(own.index),
                design = RcDocumentCodec.decode(design, limits),
                rename = { name ->
                  DesignLibrary.USER_PREFIX +
                    nameOf(own, name.removePrefix(DesignLibrary.USER_PREFIX))
                },
                text = { text ->
                  when {
                    // The wall's one kind of action: its host tells them apart by what they say.
                    text == HA_ENTITY_ACTION_NAME -> HA_ACTION_NAME
                    text.startsWith("{") || text.startsWith(SLOT_PICTURE) ->
                      offset(text, own.firstSlot)
                    else -> text
                  }
                },
              )
            },
          )
        document?.let(RcDocumentCodec::encode)
      }
        .getOrNull() ?: return null
    synchronized(composites) {
      composites[id] = bytes
      served[Sha256.hex(bytes)] = bytes
    }
    return bytes
  }

  /**
   * How tall each design is, by its id and then by its width: across the player's screen and in
   * parts of it, since one with texts or sizes of its own isn't half as tall in half the width. The
   * tallest of the cards that share a design: they may have other texts, or other states' entries.
   */
  private suspend fun heights(
    placed: List<Pair<Own, ByteArray>>,
    snapshot: HaSnapshot,
    request: ResolveRequest,
  ): Map<String, Map<Int, Int>> {
    val display = request.player?.display ?: return emptyMap()
    val width = display.width ?: return emptyMap()
    val all = mutableMapOf<String, Map<Int, Int>>()
    for ((own, design) in placed) {
      val id = own.entry.designId ?: continue
      try {
        val values = bindings(own, design, snapshot, request)
        val shown = shown(values, namesIn(design))
        val heights = PARTS.associate { part ->
          val measure = Measure(own.entry.sha256, width / part, display.fontScale, shown)
          width / part to height(measure, design, values)
        }
        val others = all[id].orEmpty()
        all[id] = heights.mapValues { (at, height) -> maxOf(height, others[at] ?: 0) }
      } catch (e: Exception) {
        if (e is CancellationException) throw e
      }
    }
    return all
  }

  /**
   * What a design's height may depend on, of the [values] it reads ([names]): its texts and what is
   * on. A digit counts as any other, or each new reading would be measured.
   */
  private fun shown(values: CardSnapshotBindings, names: Set<String>): Map<String, String> =
    values.strings.filterKeys { it in names }.mapValues { DIGIT.replace(it.value, "0") } +
      values.booleans.filterKeys { it in names }.mapValues { "${it.value}" }

  private data class Measure(
    val sha256: String,
    val width: Int,
    val fontScale: Float,
    val shown: Map<String, String>,
  )

  private suspend fun height(
    measure: Measure,
    design: ByteArray,
    values: CardSnapshotBindings,
  ): Int {
    synchronized(measured) { measured[measure] }
      ?.let {
        return it
      }
    return withContext(compiles) {
        renderer.heightDp(design, measure.width, measure.fontScale, values)
      }
      .also { synchronized(measured) { measured[measure] = it } }
  }

  /** A card with its own designs in it as a full player gets it: a small one's is folded. */
  fun blob(sha256: String): ByteArray? = synchronized(composites) { served[sha256] }

  private fun keep(offered: Offered) {
    val data = offered.data ?: return
    if (data.size > MAX_BYTES || Sha256.hex(data) != offered.entry.sha256) return
    synchronized(sent) { sent[offered.entry.sha256] = data }
  }

  private fun sent(sha256: String): ByteArray? = synchronized(sent) { sent[sha256] }

  private fun <K, V> recent(size: Int): LinkedHashMap<K, V> =
    object : LinkedHashMap<K, V>(16, 0.75f, true) {
      override fun removeEldestEntry(eldest: Map.Entry<K, V>): Boolean = this.size > size
    }

  private val sent = recent<String, ByteArray>(MAX_KEPT)
  private val composites = recent<String, ByteArray>(MAX_KEPT)
  private val served = recent<String, ByteArray>(MAX_KEPT)
  private val measured = recent<Measure, Int>(1024)
  private val renderer by lazy { JvmCardPreviewRenderer() }
  private val lenient = Json { ignoreUnknownKeys = true }

  /** A slot id, as in `cover.s0.is_on`. */
  private val SLOT = Regex("""\b([a-z_]+)\.s(\d+)\b""")

  private val DIGIT = Regex("[0-9]")

  /** How a picture of a slot's entity is named (`CardDesignSlots`), for the host to fetch. */
  private const val SLOT_PICTURE = "rc-slot://"

  /** The parts of the screen's width a design is measured in. A host reckons those between. */
  private val PARTS = listOf(1, 2, 3, 4, 6, 8)

  private const val MAX_OFFERED = 256
  private const val MAX_KEPT = 64
  private const val MAX_BYTES = 4 * 1024 * 1024
}
