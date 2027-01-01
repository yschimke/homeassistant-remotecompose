@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.drawWithContent
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.RemoteValue
import ee.schimke.composeai.rcplayer.edit.hardcodeDensity
import ee.schimke.composeai.rcplayer.edit.optimize
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.BuiltDesign
import ee.schimke.ha.design.CardBindingRecipe
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.cards.PlacedDesignCardConverter
import ee.schimke.ha.rc.cards.SizedCardConverter
import ee.schimke.ha.rc.cards.defaultConverters
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaTheme
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LocalTemplateBindings
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ProvideExpressionNames
import ee.schimke.ha.rc.components.TemplateBindings
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Card design templates: build them (pipeline side) and key them (client side). */
object CardDesignTemplates {

  /** RC document API level the mobile-app template targets — the capture profile's level. */
  val MOBILE_APP_API_LEVEL: Int = DOCUMENT_API_LEVEL

  /**
   * The [DesignKey] a live [card] renders with on [surface], or null when the card has no template
   * shape (it then renders through the local converter). The shape is the card converter's
   * [CardConverter.designProperties]: discrete generation inputs, never values.
   */
  fun keyFor(
    card: CardConfig,
    snapshot: HaSnapshot,
    style: ThemeStyle,
    dark: Boolean,
    registry: CardRegistry = defaultTemplateRegistry,
    surface: DesignSurface = DesignSurface.MobileApp,
    cardStyle: HaUberTheme = HaUberTheme.Classic,
  ): DesignKey? {
    if (surface != DesignSurface.MobileApp) return null
    val design = designCard(card, snapshot, registry)
    val shape =
      registry.converterFor(design.type)?.framedDesignProperties(design, snapshot)?.shape
        ?: return null
    return DesignKey(
      cardType = design.type,
      surface = surface,
      rcApiLevel = MOBILE_APP_API_LEVEL,
      shape = shape,
      theme = bakedTheme(style, dark, cardStyle),
    )
  }

  /**
   * A library anchor for an explicitly selected design when a card has no template of its own. The
   * selected design still plays against the original card's slot bindings and actions. Limit this
   * projection to one entity: a tile cannot describe a multi-entity card's binding contract.
   */
  fun selectedDesignKeyFor(
    card: CardConfig,
    snapshot: HaSnapshot,
    style: ThemeStyle,
    dark: Boolean,
    registry: CardRegistry = defaultTemplateRegistry,
    cardStyle: HaUberTheme = HaUberTheme.Classic,
  ): DesignKey? {
    // A generic unsupported-card delegate is useful for display, but its key does not necessarily
    // have a library entry. Only use a card's own key when this host actually registers its type.
    if (registry.get(card.type) != null) {
      keyFor(card, snapshot, style, dark, registry, cardStyle = cardStyle)?.let {
        return it
      }
    }
    val entry = CardDesignSlots.slotEntries(card)?.singleOrNull() ?: return null
    val tile =
      CardConfig(
        type = "tile",
        raw =
          JsonObject(
            mapOf("type" to JsonPrimitive("tile"), "entity" to JsonPrimitive(entry.entityId)),
          ),
      )
    return keyFor(tile, snapshot, style, dark, registry, cardStyle = cardStyle)
  }

  /**
   * The `theme` of a design key. Classic is baked in the app palette, `baked:<palette>:<mode>`. Any
   * other card style brings its own palette ([cardPalette]), so its theme names only the style and
   * the mode it is drawn in, `style:<id>:<mode>`: one design per shape whichever app palette is
   * picked, and a style with a single mode has one design in either.
   */
  fun bakedTheme(style: ThemeStyle, dark: Boolean, cardStyle: HaUberTheme): String =
    if (cardStyle.id == HaUberTheme.Classic.id) DesignKey.bakedTheme(style.name, dark)
    else DesignKey.styledTheme(cardStyle.id, drawnDark(cardStyle, dark))

  /**
   * Whether [cardStyle]'s designs take the active Home Assistant theme's colours where a host has
   * them (the web card): only the Home Assistant style. Any other is a look of its own.
   */
  private fun followsHostTheme(cardStyle: HaUberTheme): Boolean =
    cardStyle.id == HaUberTheme.HomeAssistant.id

  /** The mode [cardStyle] draws in when the host asks for [dark]: its only one, if it has one. */
  private fun drawnDark(cardStyle: HaUberTheme, dark: Boolean): Boolean =
    when {
      cardStyle.light == null -> true
      cardStyle.dark == null -> false
      else -> dark
    }

  /** The modes [cardStyle] draws in, as `dark` flags: what a library captures it in. */
  fun modesOf(cardStyle: HaUberTheme): List<Boolean> =
    listOf(false, true).map { drawnDark(cardStyle, it) }.distinct()

  /**
   * The card whose design [card] renders as for [snapshot]: [card] itself, or the card its
   * converter delegates to ([CardConverter.designDelegate]), followed to the end. Callers key and
   * play the result, so a delegate's bindings and taps are its own.
   */
  fun designCard(
    card: CardConfig,
    snapshot: HaSnapshot,
    registry: CardRegistry = defaultTemplateRegistry,
  ): CardConfig {
    var current = card
    repeat(MAX_DELEGATION) {
      current =
        registry.converterFor(current.type)?.designDelegate(current, snapshot) ?: return current
    }
    return current
  }

  private const val MAX_DELEGATION = 8

  /** A template's capture canvas: 400 × 800 dp at mdpi, whatever machine captures it. */
  internal val TEMPLATE_DISPLAY = RemoteCreationDisplayInfo(400, 800, 160)

  /**
   * Template playback for [card] with [bytes] from the design repository. Bindings and tap actions
   * all come from the card's own config; nothing but layout is taken from the template.
   */
  fun playback(
    card: CardConfig,
    bytes: ByteArray,
    registry: CardRegistry = defaultTemplateRegistry,
  ): CardTemplatePlayback {
    val converter = registry.converterFor(card.type)
    val entityId = card.raw["entity"]?.primitiveOrNull?.contentOrNull
    val rows = card.raw["entities"] as? JsonArray
    val slotTaps =
      if (rows != null) {
        // Same rows, in the same order, as CardDesignSlots.slotEntries.
        rows.mapNotNull { row ->
          val obj = row as? JsonObject
          val id =
            (obj?.get("entity") as? JsonPrimitive)?.contentOrNull
              ?: (row as? JsonPrimitive)?.contentOrNull
              ?: return@mapNotNull null
          tapActionOf(card, obj?.get("tap_action") as? JsonObject, id)
        }
      } else if (card.raw["cards"] is JsonArray) {
        // A container: every child slot's tap is resolved by the container (designAction).
        List(CardDesignSlots.slotEntities(card)?.size ?: 0) { HaAction.None }
      } else {
        listOfNotNull(
          entityId?.let { tapActionOf(card, card.raw["tap_action"] as? JsonObject, it) },
        )
      }
    // A template that carries its own recipe (a device pack's design, which reads attributes its
    // card type's converter doesn't push) is bound by it, as the browser card binds it.
    val embedded = embeddedRecipe(bytes)
    return CardTemplatePlayback(
      bytes = bytes,
      bindings = { snapshot, clock ->
        // A design may also read the values every home shares (`HA:sun.sun.elevation`), its times
        // in the clock's zone, the one `time.minuteOfDay` and the slots' timestamps read in.
        val slots =
          HaSharedValues.bindings(snapshot, clock.zone()) +
            CardDesignSlots.slotBindings(card, snapshot, clock.zone())
        val level =
          embedded?.evaluate(card, snapshot) ?: converter?.designBindings(card, snapshot, clock)
        level?.let { slots + it } ?: slots
      },
      tapAction = tapActionOf(card, card.raw["tap_action"] as? JsonObject, entityId),
      slotTapActions = slotTaps,
      bitmapUrl = { url, snapshot -> CardDesignSlots.resolvePictureUrl(url, card, snapshot) },
      slotAction = { snapshot, slot, action ->
        converter?.designAction(card, snapshot, slot, action)
      },
      slotEntities = CardDesignSlots.slotEntities(card).orEmpty(),
      // A tile with its own tap_action is one target, whatever the template's tap says.
      detailsTapAction =
        entityId
          ?.takeIf { card.type == CardTypes.TILE && card.raw["tap_action"] !is JsonObject }
          ?.let { HaAction.MoreInfo(it) },
    )
  }

  /**
   * The card's own whole-card action: its `tap_action`, else Home Assistant's default for its
   * entity. The same action [playback] runs for a tap on no slot, from the card's local config
   * only. Pass the [designCard], so a delegating card answers with its delegate's action.
   */
  fun primaryAction(card: CardConfig): HaAction =
    tapActionOf(
      card,
      card.raw["tap_action"] as? JsonObject,
      (card.raw["entity"] as? JsonPrimitive)?.contentOrNull,
    )

  private fun tapActionOf(card: CardConfig, config: JsonObject?, entityId: String?) =
    if (config != null) parseHaAction(config, entityId) else defaultTapActionFor(card, entityId)

  /**
   * The keys the spike publishes to a server: tile × domain × theme style × light/dark, mobile app
   * only, for entities with no `device_class` or `icon` attribute. Every other shape is served by
   * the local [CardDesignLibrary].
   */
  fun spikeKeys(): List<DesignKey> = buildList {
    for (domain in ee.schimke.ha.rc.cards.TileCardConverter.TEMPLATE_DOMAINS) {
      for (style in ThemeStyle.entries) {
        for (dark in listOf(false, true)) {
          val key =
            DesignKey(
              cardType = ee.schimke.ha.model.CardTypes.TILE,
              surface = DesignSurface.MobileApp,
              rcApiLevel = MOBILE_APP_API_LEVEL,
              shape =
                DesignProperties.build {
                    string(ee.schimke.ha.rc.cards.TileCardConverter.DOMAIN, domain)
                  }
                  .shape,
              theme = DesignKey.bakedTheme(style.name, dark),
            )
          add(key)
        }
      }
    }
  }

  /**
   * Capture the template for [key]: the card's converter, run against slot entity ids and a
   * placeholder snapshot, with [LocalTemplateBindings] set. Wrap mode at the dashboard's capture
   * profile, so the bytes play exactly where a live tile would.
   */
  fun capture(
    context: CaptureHost,
    key: DesignKey,
    registry: CardRegistry = defaultTemplateRegistry,
  ): BuiltDesign {
    return captureWith(context, key, registry) { card, snapshot, modifier ->
      RenderChild(card, snapshot, modifier)
    }
  }

  /**
   * The capture harness [capture] runs a converter in, around any [content]: the key's design card
   * and placeholder snapshot, its theme, the dashboard's profile at host density and
   * [LocalTemplateBindings]. A card design authored in UI Builder is captured through this too, so
   * it and the converter's template differ only in what [content] draws. [content] draws the card
   * with the modifier it is given, which fills the width and declares the key's binding recipe.
   */
  fun captureWith(
    context: CaptureHost,
    key: DesignKey,
    registry: CardRegistry = defaultTemplateRegistry,
    content: @Composable (card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) -> Unit,
  ): BuiltDesign = runCaptureBlocking {
    captureSuspending(context, key, registry, content = content)
  }

  /**
   * [captureWith], the template carrying [recipe] instead of its card type's: for a design that
   * reads values its card type's converter doesn't push (a device pack's garage door reads its
   * cover's `current_position`). [content] must apply the modifier it is given, which declares it.
   */
  fun captureWithRecipe(
    context: CaptureHost,
    key: DesignKey,
    recipe: CardBindingRecipe,
    content: @Composable (card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) -> Unit,
  ): BuiltDesign = runCaptureBlocking {
    captureSuspending(context, key, defaultTemplateRegistry, recipe, content)
  }

  /**
   * The recipe [template] carries ([CardBindingRecipe.BINDING]), or null when it has none or isn't
   * a document: what a host binds it with, ahead of its card type's converter.
   */
  fun embeddedRecipe(template: ByteArray): CardBindingRecipe? = runCatching {
    val operations = RcDocumentCodec.decode(template, RcWireLimits()).operations
    val variable =
      operations.filterIsInstance<RcNamedVariable>().firstOrNull {
        it.name.removePrefix("USER:") == CardBindingRecipe.BINDING
      } ?: return null
    val text = operations.filterIsInstance<RcTextData>().first { it.id == variable.id }.text
    CardBindingRecipe.parse(Json.parseToJsonElement(text) as JsonObject)
  }
    .getOrNull()

  /** [capture], suspending: what a host that cannot block (wasmJs) calls. */
  suspend fun captureSuspending(
    context: CaptureHost,
    key: DesignKey,
    registry: CardRegistry = defaultTemplateRegistry,
  ): BuiltDesign =
    captureSuspending(context, key, registry) { card, snapshot, modifier ->
      RenderChild(card, snapshot, modifier)
    }

  /** [captureWith], suspending: what a host that cannot block (wasmJs) calls. */
  suspend fun captureSuspending(
    context: CaptureHost,
    key: DesignKey,
    registry: CardRegistry = defaultTemplateRegistry,
    /** The recipe the template carries, when not its card type's ([CardConverter.designRecipe]). */
    recipeOverride: CardBindingRecipe? = null,
    content: @Composable (card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) -> Unit,
  ): BuiltDesign {
    require(key.surface == DesignSurface.MobileApp) { "spike only builds mobile-app templates" }
    val (style, dark, cardStyle) = parseBakedTheme(key.theme)
    val (card, snapshot) = designInput(key, registry)
    val recipe =
      recipeOverride
        ?: registry.converterFor(key.cardType)?.designRecipe(DesignProperties.parse(key.shape))
    val palette = cardStyle.cardPalette(style, dark)
    val bytes = run {
      // Host density: every dp and sp reads the player's display, never the capture's, so a design
      // captured once (on the design server) plays at any phone's density and font scale. The
      // device folds its own display in once (forDisplay).
      // The header records a canvas; a fixed one keeps the bytes the same on every machine (a
      // wrap-mode card lays out for the width its host gives it, not this).
      captureTemplateDocument(context, TEMPLATE_DISPLAY) {
        // Bound name / title text instead of literals: see LocalTemplateBindings.
        CompositionLocalProvider(
          LocalTemplateBindings provides TemplateBindings(),
          // The same bytes whenever it is captured; the client binds the real time.
          LocalHaClock provides TemplateHaClock,
          // A player that knows the width it plays at (a wall panel's screen): width breakpoints
          // pick their layout now (RemoteSizeBreakpoint).
          LocalPlaybackWidthDp provides key.widthDp,
        ) {
          ProvideExpressionNames {
            ProvideCardRegistry(registry) {
              ProvideCardStyle(cardStyle, palette, dark, hostColors = followsHostTheme(cardStyle)) {
                content(card, snapshot, RemoteModifier.fillMaxWidth().declaringRecipe(recipe))
              }
            }
          }
        }
      }
    }
    return BuiltDesign(
      key = key,
      slots = CardDesignSlots.slotEntities(card)?.size ?: 0,
      bytes = bytes,
    )
  }

  /**
   * The design card and placeholder snapshot for [key]: the slot entity ids and the structural
   * properties its shape names, with no Home Assistant values.
   */
  fun designInput(
    key: DesignKey,
    registry: CardRegistry = defaultTemplateRegistry,
  ): DesignTemplateInput {
    val converter =
      requireNotNull(registry.converterFor(key.cardType)) { "no converter: ${key.cardType}" }
    return requireNotNull(converter.framedDesignTemplate(DesignProperties.parse(key.shape))) {
        "${key.cardType} has no template for ${key.shape}"
      }
      // The placeholder converter templates its own type; the key names the card's.
      .let {
        if (it.card.type == key.cardType) it else it.copy(card = it.card.ofType(key.cardType))
      }
  }

  /**
   * [template] (a Host-density design) with this display's [density] and [fontScale] written in and
   * the document optimised: the expressions that read the player's display become constants, so a
   * phone pays for them once rather than on every frame. Folded once per template and display;
   * [template] itself when it can't be folded, which still plays correctly.
   */
  fun forDisplay(template: ByteArray, density: Float, fontScale: Float): ByteArray =
    // Per template, so a background warm-up and the first frame asking at once fold it once: the
    // second waits for the first's result instead of folding it again.
    folded.locked(template) {
      val display = density to fontScale
      value
        ?.takeIf { it.display == display }
        ?.let {
          return@locked it.bytes ?: template
        }
      val bytes = runCatching {
        RcDocumentCodec.encode(
          RcDocumentCodec.decode(template, RcWireLimits())
            .hardcodeDensity(density, fontScale)
            .optimize(),
        )
      }
        .getOrNull()
      value = Folded(display, bytes)
      bytes ?: template
    }

  /** A template folded for [display]; null [bytes] when it can't be folded. */
  private class Folded(val display: Pair<Float, Float>, val bytes: ByteArray?)

  /**
   * Folded templates, by the template's own array (arrays compare by identity): designs and library
   * templates keep one array per key, so a key is folded once. Bounded well above the keys a
   * dashboard shows, so a template dropped from both is forgotten here in time too.
   */
  private val folded = OncePerKey<ByteArray, Folded>(maxKeys = 256)

  /** Build every spike template. */
  fun buildAll(context: CaptureHost): List<BuiltDesign> = spikeKeys().map { capture(context, it) }

  /**
   * This modifier, also declaring [recipe] in the document being captured as the named string
   * [CardBindingRecipe.BINDING], for hosts that compute card-level bindings from the template alone
   * (the JavaScript embed). Nothing draws it. It is written from the draw pass because the capture
   * forbids document writes during composition; with no recipe the modifier is unchanged, so such
   * templates' bytes are too.
   */
  private fun RemoteModifier.declaringRecipe(recipe: CardBindingRecipe?): RemoteModifier {
    if (recipe == null) return this
    val text =
      RemoteString.createNamedRemoteString(
        CardBindingRecipe.BINDING,
        recipe.toJson().toString(),
        RemoteValue.Domain.User,
      )
    return drawWithContent {
      remoteComposeCreationState.getId(text)
      drawContent()
    }
  }

  /** Registry used when the caller doesn't pass its own; designs only need the built-in cards. */
  /**
   * The recipe [key]'s template carries ([CardConverter.designRecipe]): the values beyond the slot
   * bindings its hosts push, such as a cover's `current_position`. Null when it carries none.
   */
  fun recipeFor(key: DesignKey): CardBindingRecipe? =
    defaultTemplateRegistry
      .converterFor(key.cardType)
      ?.designRecipe(DesignProperties.parse(key.shape))

  internal val defaultTemplateRegistry: CardRegistry by lazy {
    CardRegistry(defaultConverters() + PlacedDesignCardConverter() + SizedCardConverter())
  }

  /**
   * The card palette [key]'s theme draws in: its app palette and mode under its card style, as
   * [captureWith] provides it.
   */
  fun paletteOf(key: DesignKey): HaTheme {
    val (style, dark, cardStyle) = parseBakedTheme(key.theme)
    return cardStyle.cardPalette(style, dark)
  }

  private fun parseBakedTheme(theme: String): Triple<ThemeStyle, Boolean, HaUberTheme> {
    val parts = theme.split(':')
    // A card style's own palette: the app palette doesn't change it, so any will do.
    if (parts.size == 3 && parts[0] == "style") {
      return Triple(ThemeStyle.entries.first(), parts[2] == "dark", HaUberTheme.byId(parts[1]))
    }
    require(parts.size in 3..4 && parts[0] == "baked") { "not a baked theme: $theme" }
    val cardStyle = parts.getOrNull(3)?.let(HaUberTheme::byId) ?: HaUberTheme.Classic
    return Triple(ThemeStyle.valueOf(parts[1]), parts[2] == "dark", cardStyle)
  }
}

/**
 * A local design library: every template a host can build from its own converters. The phone app no
 * longer uses one (its designs come only from the design server); the watch still captures its
 * cards' templates through it.
 *
 * A template is captured on first use, on the calling thread like any local card capture, and kept
 * for the process. A key is captured once even when two threads ask at once (a background warm-up
 * and the first frame): the second waits for the first's capture rather than repeating it. With a
 * [store] it is also kept on disk, so a key is captured once per store rather than on every start:
 * the host scopes the store to what a capture depends on (this build of the app, the display's
 * density and font scale).
 */
object CardDesignLibrary {
  private val templates = OncePerKey<DesignKey, ByteArray>()

  /** Keys whose capture failed this process: not retried, since a capture costs a frame loop. */
  private val failedLock = PlatformLock()
  private val failed = HashSet<DesignKey>()

  /** Where captured templates persist, or null to keep them for the process only. */
  @Volatile var store: LocalDesignStore? = null

  /**
   * Told about each template capture that fails ([templateOrNull]), so the host can report it: a
   * failed capture no longer reaches the app's uncaught-exception handler.
   */
  @Volatile var onCaptureFailure: ((DesignKey, Throwable) -> Unit)? = null

  /**
   * [template], or null when its capture fails, for a card that can still draw through its
   * converter. A capture can fail at runtime, for instance a composition that never settles
   * ("captureSingleRemoteDocument did not reach a quiescent Idle state"), and the card is better
   * drawn without its template than the app crashing over it. A failed key is not retried in this
   * process.
   */
  fun templateOrNull(
    context: CaptureHost,
    key: DesignKey,
    registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
  ): ByteArray? {
    if (failedLock.withLock { key in failed }) return null
    return try {
      template(context, key, registry)
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      if (failedLock.withLock { failed.add(key) }) {
        logWarning("CardDesignLibrary", "template capture failed for $key", e)
        val report = IllegalStateException("template capture failed for $key", e)
        runCatching { onCaptureFailure?.invoke(key, report) }
      }
      null
    }
  }

  fun template(
    context: CaptureHost,
    key: DesignKey,
    registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
  ): ByteArray =
    templates.getOrCompute(key) {
      val store = store
      store?.read(key)
        ?: CardDesignTemplates.capture(context, key, registry).bytes.also { store?.write(key, it) }
    }

  /**
   * Forgets the templates held in memory when a [store] can give them back: each is a disk read
   * away rather than a capture. Without a store they stay, since a capture costs a frame loop.
   */
  fun releaseMemory() {
    if (store != null) templates.clear()
  }
}

/** Persisted [CardDesignLibrary] templates. Reads and writes must not throw. */
interface LocalDesignStore {
  fun read(key: DesignKey): ByteArray?

  fun write(key: DesignKey, bytes: ByteArray)
}

/** This card as [type]: its config's `type:` and its [CardConfig.type] both. */
internal fun CardConfig.ofType(type: String): CardConfig =
  CardConfig(
    type = type,
    raw =
      kotlinx.serialization.json.JsonObject(
        raw + ("type" to kotlinx.serialization.json.JsonPrimitive(type)),
      ),
  )
