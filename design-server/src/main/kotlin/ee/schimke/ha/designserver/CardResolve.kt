package ee.schimke.ha.designserver

import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.SystemHaClock
import ee.schimke.ha.rc.cards.PlainCards
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Which library design draws a card, and what to push into it: `POST /api/cards/resolve`.
 *
 * Give it a card's Lovelace config (and optionally its entities' states, a card style and light or
 * dark), and it answers with the design's `.rc` and the values to push into it, so a player that
 * has no card converters (UI Builder's canvas, the `<ha-card>` embed, a web page) can draw the card
 * as the app would.
 *
 * With the states of every entity the card shows, the server runs the app's own converter for it
 * (on the JVM, [resolveExact]): the card's exact design key, that design (the library's, or
 * captured now by the [DesignGenerator]) and the values the converter pushes. That match is always
 * [CardMatch.exact].
 *
 * Without them (an anonymous card: its type and slot ids, as the web app sends it) the card's
 * generation properties can't be told, so it picks the closest library design instead: same card
 * type, same slots, the requested card style and mode, the default variant. When several shapes
 * fit, it takes the first and says so ([CardMatch.exact] false). The values are the card's slot
 * bindings computed from its states, plus the converter-only ones with the library example's values
 * ([CardSchema.fromCard]). A card that binds no entity but says what it shows (a markdown card's
 * `content`) never gets the example's: a design it can't fill with its own is no match. Neither
 * does a player ([ResolveRequest.player]), for any card: it shows the values as the home's own.
 */
@Serializable
data class CardMatch(
  /** The library design's id (`/designs/<id>`). */
  val design: String,
  val sha256: String,
  /** Where its `.rc` is served. */
  val blob: String,
  val key: DesignKey,
  /** False when the card's shape couldn't be told and another design may fit it better. */
  val exact: Boolean,
  /**
   * Every named value to push, by name: the card's own where known, else the example's. Null is a
   * value the card has but can't be written in JSON, such as an unavailable entity's number.
   */
  val bindings: Map<String, JsonPrimitive>,
  val notes: List<String> = emptyList(),
  /**
   * How tall each own design drawn in it ([OwnDesigns]) is, in dp, by its design id and then by the
   * width it has: a host that packs cards onto a screen can't tell from the card.
   */
  val ownHeights: Map<String, Map<Int, Int>>? = null,
)

/** A resolve request: the card, its states, and the look wanted. */
data class ResolveRequest(
  val card: JsonObject,
  val states: Map<String, EntityState>,
  /** An `HaUberTheme` id; `classic` draws in an app palette. */
  val cardStyle: String = DesignKey.CLASSIC_STYLE,
  val dark: Boolean = false,
  /** For `classic`: the app palette (`baked:<palette>:<mode>`); null takes the library's first. */
  val palette: String? = null,
  /**
   * Observable shape discriminators a converter-less client (the web app) can read from a
   * single-slot card and its entity's attributes — `device_class`, `unit`, `icon`, `card_icon` —
   * never an entity id, name or value. They let [resolve] pick the one design the card's shape
   * names, instead of the first of the shapes its slots fit. Empty when none was sent.
   */
  val shapeHint: Map<String, String> = emptyMap(),
  /**
   * The home's IANA time zone (Home Assistant's `time_zone`): the zone the card's times and the
   * shared sun times ([HaSharedValues]) read in. Null, or one this JVM doesn't know, is the
   * server's own.
   */
  val timeZone: String? = null,
  /**
   * The player the design is for (PlayerFolding.parsePlayer): its display (`{"density": 1,
   * "fontScale": 1, "width": 800, "height": 480}`) and its profile (`"kobento-mcu"`, or `{"base":
   * "androidx", "without": ["op:CORE_TEXT", "feature:variable-float-fields"]}`). The design served
   * is the one made for it, under its own sha. Null for a full player.
   */
  val player: PlayerFolding.Player? = null,
  /**
   * The design the card was set to (`library:tile`, a device design's id): its entry for the card's
   * key is served when the library has one, else the card resolves as if none were chosen.
   */
  val designId: String? = null,
  /**
   * The readings a graph draws, by entity: evenly spaced over the graph's window, oldest first.
   * Empty when the caller has none, and the graph then says it has no history.
   */
  val history: Map<String, List<HistoryPoint>> = emptyMap(),
  /** The caller's own designs that cards in [card] name by their `design_id` ([OwnDesigns]). */
  val ownDesigns: List<OwnDesigns.Offered> = emptyList(),
) {
  /** The clock values are computed with: now, in [timeZone]. */
  val clock: HaClock
    get() {
      val zone =
        timeZone?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: return SystemHaClock
      return object : HaClock {
        override fun now(): Instant = SystemHaClock.now()

        override fun zone(): TimeZone = zone
      }
    }

  companion object {
    /**
     * [CardSchema.parseRequest]'s body, plus optional `cardStyle`, `dark`, `palette`, `shapeHint`,
     * `timeZone`, `player`, `designId`, `history` (`{"sensor.a": ["20.5", "21"]}`), `ownDesigns`
     * ([OwnDesigns.parse]).
     */
    fun parse(body: JsonElement): ResolveRequest {
      val (card, states) = CardSchema.parseRequest(body)
      val obj = body.jsonObject
      fun text(name: String) = (obj[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
      val shapeHint =
        (obj["shapeHint"] as? JsonObject)
          ?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let { k to it }
          }
          ?.toMap()
          .orEmpty()
      return ResolveRequest(
        card = card,
        states = states,
        cardStyle = text("cardStyle") ?: DesignKey.CLASSIC_STYLE,
        dark = (obj["dark"] as? JsonPrimitive)?.booleanOrNull ?: false,
        palette = text("palette"),
        shapeHint = shapeHint,
        timeZone = text("timeZone"),
        player = (obj["player"] as? JsonObject)?.let(PlayerFolding::parsePlayer),
        designId = text("designId")?.takeIf { it.isNotBlank() },
        history = (obj["history"] as? JsonObject)?.mapValues { (_, v) -> readings(v) }.orEmpty(),
        ownDesigns = OwnDesigns.parse(obj["ownDesigns"]),
      )
    }

    /** Only their order counts: a graph spaces its readings evenly. */
    private fun readings(values: JsonElement): List<HistoryPoint> =
      (values as? JsonArray).orEmpty().take(MAX_READINGS).mapIndexedNotNull { i, value ->
        (value as? JsonPrimitive)?.contentOrNull?.let {
          HistoryPoint(Instant.fromEpochSeconds(i.toLong()), it)
        }
      }

    private const val MAX_READINGS = 1000
  }
}

object CardResolve {
  /**
   * Shape properties a converter-less client can observe from a single-slot card and its entity's
   * attributes. [narrowByShapeHint] constrains on these; any other shape property (a slot's domain,
   * a list card's `count`, a state enum) only a converter can tell, so a hint never speaks to it.
   */
  private val OBSERVABLE_SHAPE_KEYS = setOf("device_class", "unit", "icon", "card_icon")

  /**
   * Narrow [designs] to the shape the [hint] names. The hint lists every observable property the
   * card has, so a design matches only when its shape accounts for all of them: each observable
   * property equals the hint's, and the design declares no observable property the hint lacks. A
   * hint property no design carries — a custom icon the library was never built for — means the
   * card's true shape isn't in the library, so it must stay inexact and fall back rather than
   * borrow a design that drops the property and shows the wrong icon. Returns [designs] unchanged
   * when there is no hint or nothing matches, keeping the previous "first of the fitting shapes"
   * behaviour for the shapeless path.
   */
  internal fun narrowByShapeHint(
    designs: List<LibraryDesign>,
    hint: Map<String, String>,
  ): List<LibraryDesign> {
    if (hint.isEmpty()) return designs
    val wanted = hint.filterKeys { it in OBSERVABLE_SHAPE_KEYS }
    val matching = designs.filter { design ->
      val props = DesignProperties.parse(design.key.shape)
      OBSERVABLE_SHAPE_KEYS.all { k -> props[k] == wanted[k] }
    }
    return if (matching.isEmpty()) designs else matching
  }

  /**
   * [request]'s exact design, from the app's converter: null when the request lacks the state of an
   * entity the card shows (its generation properties can't be told), the request is [isAnonymous],
   * or it has no template shape. A card that binds no entity (a markdown card, a clock) needs none.
   * Throws [DesignGenerator.UnsupportedKey] when its design can't be captured here.
   */
  suspend fun resolveExact(generator: DesignGenerator, request: ResolveRequest): CardMatch? {
    val type = (request.card["type"] as? JsonPrimitive)?.contentOrNull ?: return null
    // A player has no converter for what a design leaves out, so it gets the plain card's.
    val raw = if (request.player == null) request.card else PlainCards.of(request.card)
    val card = CardConfig(type = type, raw = raw)
    val slots = CardDesignSlots.slotEntries(inner(card)).orEmpty()
    if (slots.any { it.entityId !in request.states }) return null
    if (slots.isEmpty() && isAnonymous(request, card)) return null
    val snapshot = HaSnapshot(states = request.states, history = request.history)
    val cardStyle = HaUberTheme.byId(request.cardStyle)
    val palette =
      request.palette?.let { name -> ThemeStyle.entries.firstOrNull { it.name == name } }
        ?: ThemeStyle.entries.first()
    // A player that shows the card at a width it knows gets a design captured for that width: a
    // grid's columns chosen now, not by a size gate the player evaluates on every layout.
    val key =
      CardDesignTemplates.keyFor(card, snapshot, palette, request.dark, cardStyle = cardStyle)
        ?.let { key -> request.player?.display?.width?.let { key.copy(widthDp = it) } ?: key }
        ?: return null
    val design = generator.design(key)
    val bytes = generator.bytes(design) ?: return null
    val bindings =
      CardDesignTemplates.playback(CardDesignTemplates.designCard(card, snapshot), bytes)
        .bindings(snapshot, request.clock)
        .withoutUndeclaredShared(declaredShared(bytes))
    return CardMatch(
      design = DesignLibrary.idOf(key),
      sha256 = design.sha256,
      blob = design.blob,
      key = key,
      exact = true,
      bindings = bindings.toJson(),
      notes =
        if (design.generated) listOf("Captured on request: the library has no such design.")
        else emptyList(),
    )
  }

  /** The card a Remote Compose card wraps, else [card] itself. */
  private fun inner(card: CardConfig): CardConfig = remoteComposeInnerCard(card) ?: card

  /**
   * Whether [request] is a client that keeps its values to itself, asking about a card that binds
   * no entity: only the card's type, and nothing of the home. A home's own clock card can be only
   * its type too, but its time zone comes with it.
   */
  private fun isAnonymous(request: ResolveRequest, card: CardConfig): Boolean =
    inner(card).raw.keys.all { it == "type" } &&
      request.states.isEmpty() &&
      request.timeZone == null &&
      request.player == null

  /**
   * The shared names (`HA:sun.sun.elevation`) [bytes] declares, or null when it can't be decoded. A
   * playback computes every shared value; only the ones the document reads are worth pushing, and a
   * host that keeps a card's values (the wall API) then knows which cards read the sun.
   */
  private fun declaredShared(bytes: ByteArray): Set<String>? = runCatching {
    RcDocumentCodec.decode(bytes, RcWireLimits())
      .namedVariables
      .map { it.name }
      .filter(HaSharedValues::isShared)
      .toSet()
  }
    .getOrNull()

  /** These bindings without the shared names outside [declared]; all of them when it's null. */
  private fun CardSnapshotBindings.withoutUndeclaredShared(
    declared: Set<String>?,
  ): CardSnapshotBindings {
    if (declared == null) return this
    fun <V> Map<String, V>.keep() = filterKeys { !HaSharedValues.isShared(it) || it in declared }
    return CardSnapshotBindings(strings.keep(), booleans.keep(), ints.keep(), floats.keep())
  }

  /** Every binding as JSON; a number with no JSON form (NaN, an unavailable reading) is null. */
  internal fun CardSnapshotBindings.toJson(): Map<String, JsonPrimitive> = buildMap {
    strings.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
    booleans.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
    ints.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
    floats.forEach { (k, v) -> put(k, if (v.isFinite()) JsonPrimitive(v) else JsonNull) }
  }

  /**
   * The value pushed for each of [names]: the card's [own] where it has the binding, even one with
   * no JSON form (an unavailable entity's `numeric_state` is NaN), which is null, never the
   * example's reading. Only bindings the card lacks, those its converter would add, take the
   * library [example]'s value.
   */
  internal fun pushedValues(
    names: List<String>,
    own: List<BindingSchema>,
    example: Map<String, JsonPrimitive>,
  ): Map<String, JsonPrimitive> {
    val byName = own.associateBy { it.name }
    return buildMap {
      for (name in names) {
        val value = if (name in byName) byName.getValue(name).example ?: JsonNull else example[name]
        if (value != null) put(name, value)
      }
    }
  }

  /** What [card]'s own converter pushes into [design]; empty when it can't be told. */
  private fun converterValues(
    library: DesignLibrary,
    design: LibraryDesign,
    card: CardConfig,
    request: ResolveRequest,
  ): Map<String, JsonPrimitive> = runCatching {
    val snapshot = HaSnapshot(states = request.states, history = request.history)
    val bytes = library.blob(design.entry.sha256) ?: return emptyMap()
    CardDesignTemplates.playback(CardDesignTemplates.designCard(card, snapshot), bytes)
      .bindings(snapshot, request.clock)
      .toJson()
  }
    .getOrDefault(emptyMap())

  /**
   * The chosen design's ([ResolveRequest.designId]) entry for [request]'s card, or null when there
   * is no choice or the library has no entry of that design that draws it.
   */
  fun resolveChosen(library: DesignLibrary, request: ResolveRequest): CardMatch? =
    request.designId?.let { resolve(library, request, onlyDesign = it) }

  /** The design [request]'s card renders as, or null when no library design has its slots. */
  fun resolve(library: DesignLibrary, request: ResolveRequest): CardMatch? =
    resolve(library, request, onlyDesign = null)

  /** Whether [designId] is a design a person published, not the library's. */
  fun isOwn(designId: String?): Boolean = designId?.startsWith(DesignEntry.userDesignId("")) == true

  /**
   * A person's own design for a card in a style it wasn't published for: its entries in one style
   * it was, in the same mode and [request]'s palette if it can (`DesignsById.find` does the same in
   * the apps).
   */
  private fun inAnotherStyle(
    candidates: List<LibraryDesign>,
    request: ResolveRequest,
  ): List<LibraryDesign> {
    val inMode = candidates.filter {
      it.key.theme.endsWith(if (request.dark) ":dark" else ":light")
    }
    val palette = DesignKey.bakedTheme(request.palette.orEmpty(), request.dark)
    val theme = (inMode.firstOrNull { it.key.theme == palette } ?: inMode.firstOrNull())?.key?.theme
    return inMode.filter { it.key.theme == theme }
  }

  private fun resolve(
    library: DesignLibrary,
    request: ResolveRequest,
    onlyDesign: String?,
  ): CardMatch? {
    val schema = CardSchema.fromCard(request.card, request.states, library)
    val candidates =
      CardSchema.templatesWithSlots(library, schema.cardType, schema.slots.map { it.slot }).filter {
        it.key.surface == DesignSurface.MobileApp &&
          !it.entry.revoked &&
          (onlyDesign == null || it.entry.stableDesignId == onlyDesign)
      }
    if (candidates.isEmpty()) return null

    val mode = if (request.dark) "dark" else "light"
    val inStyle =
      if (request.cardStyle == DesignKey.CLASSIC_STYLE) {
          val baked = candidates.filter { it.key.theme.startsWith("baked:") }
          val palette = request.palette ?: baked.firstOrNull()?.key?.theme?.split(':')?.getOrNull(1)
          baked.filter { it.key.theme == DesignKey.bakedTheme(palette.orEmpty(), request.dark) }
        } else {
          val styled = candidates.filter { it.key.cardStyle == request.cardStyle }
          // A style with one mode (Trinitron, Nixie and Console are dark only) uses it either way.
          styled.filter { it.key.theme.endsWith(":$mode") }.ifEmpty { styled }
        }
        .ifEmpty { if (isOwn(onlyDesign)) inAnotherStyle(candidates, request) else emptyList() }
    if (inStyle.isEmpty()) return null
    val inVariant =
      inStyle.filter { it.key.variant == DesignKey.DEFAULT_VARIANT }.ifEmpty { inStyle }
    val variant = narrowByShapeHint(inVariant, request.shapeHint)
    val shapes = variant.map { it.key.shape }.distinct()
    val chosen = variant.first()

    val example = chosen.catalog?.example?.bindings.orEmpty()
    // The shared values (`HA:sun.sun.*`) are the home's, from the states sent, never the example's.
    val shared =
      HaSharedValues.bindings(HaSnapshot(states = request.states), request.clock.zone()).toJson()
    val names = library.decode(chosen).bindings.map { it.name }
    // A card that binds no entity shows only its own words: its converter's, never the example's.
    val outer = CardConfig(type = schema.cardType, raw = schema.card ?: request.card)
    val ownWords =
      CardDesignSlots.slotEntries(outer).isNullOrEmpty() && !isAnonymous(request, outer)
    if (request.player != null) {
      // A value only the example has is no value of the home, and a design with none to fill in is
      // all example: the card has no design here, and the host says so.
      val known = schema.bindings.mapTo(mutableSetOf()) { it.name } + shared.keys
      if (!ownWords && names.any { it !in known && it in example }) return null
      if (ownWords && names.isEmpty() && onlyDesign == null) return null
    }
    val others =
      if (ownWords) converterValues(library, chosen, outer, request) + shared else example + shared
    val bindings = pushedValues(names, if (ownWords) emptyList() else schema.bindings, others)
    if (ownWords && !bindings.keys.containsAll(names)) return null
    return CardMatch(
      design = chosen.id,
      sha256 = chosen.entry.sha256,
      blob = "$API_BASE/blobs/${chosen.entry.sha256}.rc",
      key = chosen.key,
      exact = shapes.size == 1,
      bindings = bindings,
      notes =
        buildList {
          if (shapes.size > 1)
            add(
              "${shapes.size} shapes of `${schema.cardType}` have these slots, and the card's " +
                "shape can't be told without its converter: this is the first of them.",
            )
          addAll(schema.notes)
        },
    )
  }
}
