package ee.schimke.terrazzo.desktop.preview

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asSkiaBitmap
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rcplayer.compose.composeSupportReport
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcInput
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.design.cardDevice
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeActions
import ee.schimke.ha.model.remoteComposeBindings
import ee.schimke.ha.model.remoteComposeCardStyle
import ee.schimke.ha.model.remoteComposeDesignId
import ee.schimke.ha.model.remoteComposeDeviceId
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.model.remoteComposeTemplateUrl
import ee.schimke.ha.model.statisticsFor
import ee.schimke.ha.model.statisticsRequest
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.LocalHaClock
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.StablePictures
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.ha.rc.captureRemoteDocument
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cardFontFamilies
import ee.schimke.ha.rc.cardSnapshotBindings
import ee.schimke.ha.rc.cards.UnsupportedCardConverter
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import ee.schimke.ha.rc.sectionFlowItems
import ee.schimke.terrazzo.shared.DEFAULT_CARD_DESIGN_SERVER
import ee.schimke.terrazzo.shared.LibraryDesignKey
import ee.schimke.terrazzo.shared.LibraryDesignMisses
import ee.schimke.terrazzo.shared.anonymousTemplateCard
import ee.schimke.terrazzo.shared.exactTemplatePlayback
import ee.schimke.terrazzo.shared.isUserDesignId
import ee.schimke.terrazzo.shared.loadLibraryDesign
import ee.schimke.terrazzo.shared.selectedDesignKey
import ee.schimke.terrazzo.shared.semanticDeviceBindings
import ee.schimke.terrazzo.shared.withCardHistoryWindow
import java.io.File
import java.util.concurrent.CancellationException
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** How a card is drawn: the look the phone's settings and screen give it. */
internal data class PreviewLook(
  val cardStyle: HaUberTheme = HaUberTheme.Classic,
  val dark: Boolean = false,
  val density: Float = 2f,
  val fontScale: Float = 1f,
  /** Where a card that names a design gets it; null draws every card with the app's own code. */
  val designServer: String? = DEFAULT_CARD_DESIGN_SERVER,
  /** Compiled designs by the id a card names, used before [designServer] is asked. */
  val designs: Map<String, File> = emptyMap(),
)

/** What drew a card. */
internal enum class DrawnBy {
  /** The app's converter for its type. */
  App,

  /** The card design it names. */
  Design,

  /** The app has no drawing for its type: a generic list of its entities, or a placeholder. */
  Placeholder,

  /** Nothing now: a conditional card whose conditions these states don't meet. */
  Hidden,

  /** Nothing: it couldn't be captured. */
  Failed,
}

/** One card, captured and ready to play, with what a reader of the preview should know of it. */
internal class PreviewCard(
  val config: CardConfig,
  val bytes: ByteArray,
  val document: RcDocument?,
  val values: Map<String, RcNamedValue>,
  val drawnBy: DrawnBy,
  val notes: List<String>,
)

/**
 * Captures [card] with the phone's profile and palette and binds [snapshot]'s values, as the phone
 * app's card slot does. A failure is the card's own: it is reported, and the rest still draw.
 */
internal suspend fun preparePreviewCard(
  card: CardConfig,
  snapshot: HaSnapshot,
  clock: HaClock,
  registry: CardRegistry,
  look: PreviewLook,
): PreviewCard {
  val notes = mutableListOf<String>()
  val leaf = remoteComposeInnerCard(card) ?: card
  val style = remoteComposeCardStyle(card)?.let(HaUberTheme::byId) ?: look.cardStyle
  val windowed = withCardHistoryWindow(leaf, snapshot, clock.now())
  val hidden = sectionFlowItems(listOf(card), snapshot, registry).single().hidden
  if (hidden) notes += "hidden: its conditions aren't met by these states"
  else notes += dataNotes(leaf, windowed)

  val design = namedDesign(card, leaf, windowed, style, look)
  design?.reason?.let {
    notes += "drawn with the app's own card instead of the design `${design.name}`: $it"
  }
  look.designs[design?.name]?.let { file ->
    notes += "the design `${design?.name}` is the file ${file.name}, not the published one"
  }
  design?.bytes?.let { bytes ->
    val bindings = exactTemplatePlayback(leaf, windowed, bytes).bindings(windowed, clock)
    val base = bindings.namedValues()
    val semantic =
      semanticDeviceBindings(
        leaf,
        windowed,
        bytes,
        remoteComposeBindings(card),
        remoteComposeDeviceId(card),
        base,
        remoteComposeActions(card),
      )
    return played(card, bytes, base + semantic, DrawnBy.Design, notes).withFonts(look)
  }

  val unsupported = registry.get(leaf.type).let { it == null || it is UnsupportedCardConverter }
  if (unsupported) notes += "the app has no drawing for `${leaf.type}`"
  val palette = style.cardPalette(ThemeStyle.entries.first(), look.dark)
  val bytes =
    try {
      captureRemoteDocument(
        RemoteCreationDisplayInfo(
          width = (PHONE_WIDTH_DP * look.density).toInt(),
          height = (PHONE_HEIGHT_DP * look.density).toInt(),
          densityDpi = (160 * look.density).toInt(),
          fontScale = look.fontScale,
        ),
        androidXExperimentalWrap,
        encodePng = { bitmap ->
          Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes
        },
      ) {
        CompositionLocalProvider(LocalHaClock provides clock) {
          ProvideCardRegistry(registry) {
            ProvideCardStyle(style, palette, look.dark) {
              RenderChild(
                card,
                StablePictures.snapshot(card, windowed),
                RemoteModifier.fillMaxWidth(),
              )
            }
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      notes += "couldn't be drawn: ${e.message ?: e::class.simpleName}"
      return PreviewCard(card, ByteArray(0), null, emptyMap(), DrawnBy.Failed, notes)
    }
  // A card that bakes its data (a graph, a forecast) takes no bindings: see CardConverter.
  val values =
    if (registry.cardDataSignature(card, windowed) != null) emptyMap()
    else cardSnapshotBindings(cardEntityIds(card), windowed, clock.zone()).namedValues()
  val drawnBy =
    when {
      hidden -> DrawnBy.Hidden
      unsupported -> DrawnBy.Placeholder
      else -> DrawnBy.App
    }
  return played(card, bytes, values, drawnBy, notes).withFonts(look)
}

/** This card once the Google fonts it names are here, unless [look] says to fetch nothing. */
private suspend fun PreviewCard.withFonts(look: PreviewLook): PreviewCard {
  if (look.designServer != null) document?.let { PreviewTypefaces.load(it) }
  return this
}

/**
 * The design [card] names, compiled, or why it can't be had and the card is drawn with the app's
 * own code; null for a card that names none.
 */
internal suspend fun namedDesign(
  card: CardConfig,
  leaf: CardConfig,
  snapshot: HaSnapshot,
  style: HaUberTheme,
  look: PreviewLook,
): NamedDesign? {
  val id = remoteComposeDesignId(card)
  val url = remoteComposeTemplateUrl(card)
  val name = id ?: url ?: return null
  fun without(reason: String) = NamedDesign(name, null, reason)
  look.designs[name]?.let {
    return NamedDesign(name, it.readBytes(), null)
  }
  if (look.designServer == null) return without("designs are off")
  if (id != null && isUserDesignId(id))
    return without(
      "a private design needs its owner's sign-in, or --design, so its height differs here",
    )
  val key =
    LibraryDesignKey(
      anonymousTemplateCard(leaf),
      style.id,
      look.dark,
      exact = if (url == null) selectedDesignKey(leaf, snapshot, style.id, look.dark) else null,
      designId = id,
      device = cardDevice(leaf, snapshot),
      templateUrl = url,
    )
  return try {
    loadLibraryDesign(key, look.designServer)?.let { NamedDesign(name, it, null) }
      ?: without(
        id?.let { LibraryDesignMisses.reasons.value[it] }
          ?: "the design server has none for this card",
      )
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    without(e.message ?: "it couldn't be fetched")
  }
}

private fun played(
  card: CardConfig,
  bytes: ByteArray,
  values: Map<String, RcNamedValue>,
  drawnBy: DrawnBy,
  notes: MutableList<String>,
): PreviewCard {
  val document =
    try {
      RcDocumentCodec.decode(bytes)
    } catch (e: Exception) {
      notes += "couldn't be played: ${e.message}"
      return PreviewCard(card, bytes, null, emptyMap(), DrawnBy.Failed, notes)
    }
  val report =
    document.composeSupportReport(
      allowExternalImagePlaceholders = true,
      availableCustomComponents = RcInput.configs,
      availableFontFamilies = document.cardFontFamilies(),
    )
  if (!report.fullyRenderable)
    notes += "the player can't draw all of it: ${report.issues.joinToString { it.detail }}"
  val pictures =
    document.operations.filterIsInstance<RcBitmapData>().count {
      it.encoding == RcBitmapData.ENCODING_URL || it.encoding == RcBitmapData.ENCODING_FILE
    }
  if (pictures > 0) notes += "$pictures picture(s) not loaded: the preview fetches none"
  val declared =
    document.operations.filterIsInstance<RcNamedVariable>().associate { it.name to it.type }
  return PreviewCard(
    card,
    bytes,
    document,
    values.filter { (name, value) -> declared.accepts(name, value) },
    drawnBy,
    notes,
  )
}

/** The player refuses a value the document doesn't declare, or declares as another type. */
private fun Map<String, Int>.accepts(name: String, value: RcNamedValue): Boolean {
  val type = this[name] ?: this["USER:$name"] ?: return false
  return when (value) {
    is RcNamedValue.Text -> type == RcNamedVariable.STRING_TYPE
    is RcNamedValue.Integer -> type == RcNamedVariable.INT_TYPE
    is RcNamedValue.FloatValue -> type == RcNamedVariable.FLOAT_TYPE
    else -> true
  }
}

private fun CardSnapshotBindings.namedValues(): Map<String, RcNamedValue> = buildMap {
  strings.forEach { (k, v) -> put(k, RcNamedValue.Text(v)) }
  booleans.forEach { (k, v) -> put(k, RcNamedValue.Integer(if (v) 1 else 0)) }
  ints.forEach { (k, v) -> put(k, RcNamedValue.Integer(v)) }
  floats.forEach { (k, v) -> put(k, RcNamedValue.FloatValue(v)) }
}

/** What [card] asks for that [snapshot] lacks: the usual reason a card reads empty. */
private fun dataNotes(card: CardConfig, snapshot: HaSnapshot): List<String> = buildList {
  val ids = cardEntityIds(card)
  val missing = ids.filter { it !in snapshot.states }
  if (missing.isNotEmpty()) add("no state for ${missing.joinToString()}")
  val unavailable = ids.filter { snapshot.states[it]?.state in setOf("unavailable", "unknown") }
  if (unavailable.isNotEmpty())
    add("unavailable now: ${unavailable.joinToString { "$it (${snapshot.states[it]?.state})" }}")
  if (card.type == CardTypes.HISTORY_GRAPH) {
    val empty = ids.filter { snapshot.history[it].isNullOrEmpty() }
    if (empty.isNotEmpty()) add("no history given for ${empty.joinToString()}")
  }
  statisticsRequest(card.raw)?.let { request ->
    val given = snapshot.statisticsFor(request)?.buckets.orEmpty()
    val empty = request.ids.filter { id -> given[id].orEmpty().all { it == null } }
    if (empty.isNotEmpty()) add("no statistics given for ${empty.joinToString()}")
  }
  if (card.type == CardTypes.WEATHER_FORECAST && ids.none { it in snapshot.forecasts })
    add("no forecast given for ${ids.joinToString()}")
}

/** The phone a capture is made for; its cards lay out again at the width they get. */
internal const val PHONE_WIDTH_DP = 412
internal const val PHONE_HEIGHT_DP = 915
