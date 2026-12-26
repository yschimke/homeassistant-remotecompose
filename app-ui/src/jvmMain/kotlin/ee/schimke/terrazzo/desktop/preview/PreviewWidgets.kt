@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.desktop.preview

import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeCardStyle
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.CaptureProfile
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.ContainerTint
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.LauncherCardDesigns
import ee.schimke.ha.rc.LauncherDesigns
import ee.schimke.ha.rc.LauncherLook
import ee.schimke.ha.rc.PlayerCaptureHost
import ee.schimke.ha.rc.captureLauncherWidgetDocument
import ee.schimke.ha.rc.captureSingleRemoteDocument
import ee.schimke.ha.rc.cardHasDragControls
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.terrazzoColorScheme
import ee.schimke.ha.rc.converterFor
import ee.schimke.ha.rc.wear.CardDesignWearTemplate
import ee.schimke.ha.rc.wear.ForWearWidgetRenderer
import ee.schimke.ha.rc.wear.SMALL_WEAR_WIDGET_ONLY_CARD_TYPES
import ee.schimke.ha.rc.wear.WearCardContent
import ee.schimke.ha.rc.wear.WearContainerTemplate
import ee.schimke.ha.rc.wear.WearWidgetFrame
import ee.schimke.ha.rc.wear.wearDesignProperties
import ee.schimke.ha.rc.wear.wearDesignTemplate
import ee.schimke.ha.rc.wear.wearHaTheme
import ee.schimke.ha.rc.wear.wearLevel
import ee.schimke.ha.rc.wearWidgets
import ee.schimke.ha.rc.widgetsProfile
import java.util.concurrent.CancellationException

/** Where a card can be shown outside the app's dashboard, and the room it has there. */
internal sealed interface PreviewPlace {
  /** What a reader calls it: "2x1", "watch small". */
  val name: String
  val widthDp: Int
  val heightDp: Int

  /** A launcher widget [columns] × [rows] cells. */
  data class Launcher(val columns: Int, val rows: Int) : PreviewPlace {
    override val name = "${columns}x$rows"
    override val widthDp = columns * CELL_WIDTH_DP
    override val heightDp = rows * CELL_HEIGHT_DP
  }

  /** A Wear widget in one of Glance Wear's two containers. */
  data class Watch(val frame: WearWidgetFrame) : PreviewPlace {
    val large: Boolean
      get() = frame == WearWidgetFrame.DEFAULT_LARGE

    override val name = if (large) "watch large" else "watch small"
    override val widthDp = frame.widthDp.toInt()
    override val heightDp = frame.heightDp.toInt()
  }

  companion object {
    /** A cell on a Pixel's five-column home screen, where a 2x2 widget is given 178 × 202 dp. */
    private const val CELL_WIDTH_DP = 89
    private const val CELL_HEIGHT_DP = 101

    /** The sizes people place most, smallest first: one of each shape. */
    val DEFAULT_LAUNCHER =
      listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2, 4 to 3).map { (c, r) ->
        Launcher(c, r)
      }

    /** Every size a Terrazzo widget can be resized to. */
    val ALL_LAUNCHER = (1..3).flatMap { rows -> (1..4).map { Launcher(it, rows) } }

    val WATCH = listOf(Watch(WearWidgetFrame.DEFAULT_SMALL), Watch(WearWidgetFrame.DEFAULT_LARGE))
  }
}

/** A widget's document, or none with the reason, and what drew it. */
internal class WidgetDocument(
  val bytes: ByteArray?,
  val drawnBy: DrawnBy,
  /** How much a design drawn for the dashboard was shrunk to fit; 1 when it wasn't. */
  val scale: Float = 1f,
  /** Why the design the card names isn't what is drawn, or why nothing is. */
  val refusal: String? = null,
  /** Whether a lock badge is drawn over the card's top end corner ([cardHasDragControls]). */
  val lockBadge: Boolean = false,
)

/** The design a card names, compiled; and why it can't be drawn, when it names one that can't. */
internal class NamedDesign(val name: String, val bytes: ByteArray?, val reason: String?)

/** The places [card] can be put: the watch offers no Large widget for some card types. */
internal fun placesFor(card: CardConfig, places: List<PreviewPlace>): List<PreviewPlace> {
  val type = (remoteComposeInnerCard(card) ?: card).type
  return places.filterNot {
    it is PreviewPlace.Watch && it.large && type in SMALL_WEAR_WIDGET_ONLY_CARD_TYPES
  }
}

/**
 * [card] as the document the phone's launcher or the watch would be given for [place], by the same
 * code: a design the card names is made into a widget as `TerrazzoWidgetProvider` and the watch's
 * `CardWidget` do, and one that can't be falls back, with the reason, to the app's own card.
 */
internal suspend fun widgetDocument(
  card: CardConfig,
  place: PreviewPlace,
  snapshot: HaSnapshot,
  clock: HaClock,
  registry: CardRegistry,
  look: PreviewLook,
  design: NamedDesign?,
): WidgetDocument =
  try {
    val style = remoteComposeCardStyle(card)?.let(HaUberTheme::byId) ?: look.cardStyle
    when (place) {
      is PreviewPlace.Launcher ->
        launcherDocument(card, place, snapshot, clock, registry, look, style, design)
      is PreviewPlace.Watch ->
        watchDocument(card, place.frame, snapshot, clock, registry, look, style, design)
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    WidgetDocument(null, DrawnBy.Failed, refusal = e.message ?: e::class.simpleName)
  }

private fun host(profile: CaptureProfile, look: PreviewLook) =
  PlayerCaptureHost(
    supportedOperations = profile.supportedOperations,
    typefaces = PreviewTypefaces,
    density = look.density,
    fontScale = look.fontScale,
  )

private val PreviewLook.densityDpi: Int
  get() = (160 * density).toInt()

/** As the phone's `TerrazzoWidgetProvider.renderPreview` on Android 16, the stricter launcher. */
private fun launcherDocument(
  card: CardConfig,
  place: PreviewPlace.Launcher,
  snapshot: HaSnapshot,
  clock: HaClock,
  registry: CardRegistry,
  look: PreviewLook,
  style: HaUberTheme,
  design: NamedDesign?,
): WidgetDocument {
  val host = host(widgetsProfile, look)
  val leaf = remoteComposeInnerCard(card) ?: card
  var refusal = design?.reason
  if (design?.bytes != null) {
    val playback =
      CardDesignTemplates.playback(
        CardDesignTemplates.designCard(leaf, snapshot, registry),
        design.bytes,
        registry,
      )
    val outcome =
      LauncherCardDesigns.render(
        context = host,
        template = design.bytes,
        playback = playback,
        snapshot = snapshot,
        widthDp = place.widthDp,
        heightDp = place.heightDp,
        densityDpi = look.densityDpi,
        fontScale = look.fontScale,
        layoutWidthDp = PHONE_WIDTH_DP - DASHBOARD_MARGINS_DP,
        captureProfile = widgetsProfile,
        target = LauncherCardDesigns.targetFor(systemTheme = false),
        clock = clock,
      )
    when (outcome) {
      is LauncherCardDesigns.Outcome.Baked ->
        return WidgetDocument(outcome.bytes, DrawnBy.Design, outcome.scale)
      is LauncherCardDesigns.Outcome.Refused -> refusal = outcome.reason
    }
  }
  val launcherLook = LauncherLook(cardStyle = style)
  val bytes =
    LauncherDesigns.render(
        context = host,
        card = leaf,
        snapshot = snapshot,
        widthDp = place.widthDp,
        heightDp = place.heightDp,
        densityDpi = look.densityDpi,
        dark = look.dark,
        systemTheme = false,
        registry = registry,
        look = launcherLook,
        clock = clock,
      )
      ?.bytes
      ?: captureLauncherWidgetDocument(
          context = host,
          card = leaf,
          snapshot = snapshot,
          registry = registry,
          widthPx = (place.widthDp * look.density).toInt(),
          heightPx = (place.heightDp * look.density).toInt(),
          densityDpi = look.densityDpi,
          captureProfile = widgetsProfile,
          dark = look.dark,
          look = launcherLook,
          clock = clock,
        ) {
          null
        }
        .bytes
  return WidgetDocument(
    bytes,
    DrawnBy.App,
    refusal = refusal,
    lockBadge = cardHasDragControls(leaf, snapshot),
  )
}

/** As the watch's `slotWidgetData`, for a card it has been sent. */
private suspend fun watchDocument(
  card: CardConfig,
  frame: WearWidgetFrame,
  snapshot: HaSnapshot,
  clock: HaClock,
  registry: CardRegistry,
  look: PreviewLook,
  style: HaUberTheme,
  design: NamedDesign?,
): WidgetDocument {
  val host = host(wearWidgets, look)
  val leaf = remoteComposeInnerCard(card) ?: card
  val header = wearHeader(host, frame, look)
  val display = RcDisplay(look.density, look.fontScale)
  val tint = ContainerTint.argbFor(leaf, snapshot, style)
  val designCard = CardDesignTemplates.designCard(leaf, snapshot, registry)

  var why = "a picture in it isn't here"
  fun widget(template: ByteArray): ByteArray? {
    val document =
      WearContainerTemplate.instantiate(template, frame, header, display, tint) {
        why = "the watch's player can't draw it: $it"
      } ?: return null
    val playback = CardDesignTemplates.playback(designCard, document, registry)
    val baked = LauncherDesigns.bakeValues(document, playback, snapshot, clock = clock)
    return baked?.let {
      WearContainerTemplate.clipFrame(it, frame.cornerRadiusDp * look.density) ?: it
    }
  }

  var refusal = design?.reason
  if (design?.bytes != null) {
    val neutral =
      if (WearContainerTemplate.namesFrame(design.bytes)) design.bytes
      else CardDesignWearTemplate.template(design.bytes)
    if (neutral == null)
      refusal = "it has no single card surface for the watch to use as the widget's container"
    else
      widget(neutral)?.let {
        return WidgetDocument(it, DrawnBy.Design)
      } ?: run { refusal = why }
  }

  // The watch is always dark, whatever the phone is.
  val scheme = terrazzoColorScheme(ThemeStyle.entries.first(), darkTheme = true)
  val theme =
    wearHaTheme(
      surfaceContainerHigh = scheme.surfaceContainerHigh,
      surfaceContainer = scheme.surfaceContainer,
      background = scheme.background,
      onSurface = scheme.onSurface,
      onSurfaceVariant = scheme.onSurfaceVariant,
      primary = scheme.primary,
      primaryContainer = scheme.primaryContainer,
      outlineVariant = scheme.outlineVariant,
    )
  val converter = registry.converterFor(designCard.type)
  val input =
    converter?.wearDesignProperties(designCard, snapshot)?.let { converter.wearDesignTemplate(it) }
  val own =
    input?.let {
      widget(
        WearContainerTemplate.capture(host, style, wearLevel(it.card, it.snapshot)) {
          ForWearWidgetRenderer {
            WearCardContent(registry, theme, it.card, it.snapshot, template = true, style)
          }
        },
      )
    }
      ?: widget(
        WearContainerTemplate.capture(host, style, profile = wearWidgets) {
          ForWearWidgetRenderer {
            WearCardContent(registry, theme, leaf, snapshot, template = false, style)
          }
        },
      )
      ?: return WidgetDocument(null, DrawnBy.Failed, refusal = why)
  return WidgetDocument(own, DrawnBy.App, refusal = refusal)
}

/** The header Glance Wear writes for a widget in [frame]: its canvas, and its player's profile. */
private suspend fun wearHeader(
  host: PlayerCaptureHost,
  frame: WearWidgetFrame,
  look: PreviewLook,
): RcHeader =
  RcDocumentCodec.decode(
      captureSingleRemoteDocument(
          context = host,
          creationDisplayInfo =
            RemoteCreationDisplayInfo(
              (frame.widthDp * look.density).toInt(),
              (frame.heightDp * look.density).toInt(),
              look.densityDpi,
            ),
          profile = wearWidgets,
        ) {}
        .bytes,
    )
    .header

/** What a full-width card on a phone's dashboard leaves at its sides (`WidgetNamedDesigns`). */
internal const val DASHBOARD_MARGINS_DP = 24
