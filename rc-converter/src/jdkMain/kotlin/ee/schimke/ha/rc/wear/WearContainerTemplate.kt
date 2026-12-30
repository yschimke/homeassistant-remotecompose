@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.wear

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.RemoteDensity
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteDp
import ee.schimke.composeai.rccreation.compose.state.RemoteValue
import ee.schimke.composeai.rcplayer.edit.RcApproximation
import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.edit.RcHardcodedValue
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.adaptTo
import ee.schimke.composeai.rcplayer.edit.hardcodeDensity
import ee.schimke.composeai.rcplayer.edit.hardcodeNamedValues
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcBoxLayout
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcColorExpression
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatConstant
import ee.schimke.composeai.rcplayer.protocol.RcFloatExpression
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcIntegerConstant
import ee.schimke.composeai.rcplayer.protocol.RcIntegerExpression
import ee.schimke.composeai.rcplayer.protocol.RcLayoutContent
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcOperation
import ee.schimke.composeai.rcplayer.protocol.RcRootLayout
import ee.schimke.composeai.rcplayer.protocol.RcRoundedClipRectModifier
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.rc.CaptureHost
import ee.schimke.ha.rc.CaptureProfile
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.ha.rc.captureSingleRemoteDocument
import ee.schimke.ha.rc.components.CLASSIC_WEAR_SURFACE
import ee.schimke.ha.rc.components.HaCellSize
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.HaWearLevel
import ee.schimke.ha.rc.components.ProvideExpressionNames
import ee.schimke.ha.rc.components.RemoteWearContainer
import ee.schimke.ha.rc.components.wearBackground
import ee.schimke.ha.rc.components.wearLevelLook
import ee.schimke.ha.rc.withDeviceFonts

/**
 * A Wear widget template that fits any Glance Wear container: the widget's content inside Glance
 * Wear's container (as androidx's `WearWidgetContainer` draws it), with the container's padding and
 * corner radius left as named values ([HORIZONTAL_PADDING], [VERTICAL_PADDING], [CORNER_RADIUS], in
 * dp) rather than one widget's numbers. It is captured once, with the app's Remote Compose profile
 * (so its text may be `CORE_TEXT`) at host density, and [instantiate]d per widget on the watch.
 *
 * Instantiating follows `WearWidgetDocument.captureRawContent`: its named values become the
 * widget's [WearWidgetFrame] (the same `horizontalPaddingDp.rdp` / `verticalPaddingDp.rdp` /
 * `cornerRadiusDp.rdp` it hands `WearWidgetContainer`), the document takes the header Glance Wear
 * writes for that frame (its canvas, `(int)(dp × density)` pixels, and profile), the watch's
 * density and font scale are folded in, and anything the Wear widget profile can't play is
 * rewritten into what it can ([adaptTo]: `CORE_TEXT` as text layout).
 *
 * The Wear app makes its widgets from it (`WearWidgetTemplate`), and the desktop app's `preview`
 * draws them from it, so a preview's widget is the watch's document.
 */
object WearContainerTemplate {
  const val HORIZONTAL_PADDING = "wear.container.horizontal_padding"
  const val VERTICAL_PADDING = "wear.container.vertical_padding"
  const val CORNER_RADIUS = "wear.container.corner_radius"

  /**
   * Clip a captured Glance frame, including an exported design, to this host's rounded shape. A
   * frame that already clips its container is returned as it is; null for any other structure.
   */
  fun clipFrame(bytes: ByteArray, cornerRadiusPx: Float): ByteArray? = runCatching {
    val document = RcDocumentCodec.decode(bytes, RcWireLimits())
    // The full container is the root's first box. Do not apply a host clip to a different
    // document structure: it could clip a card inside a multi-card composition. Values may be
    // declared ahead of the root and of the box (rc-players' writer declares a named value and
    // a constant before the root, and an expression where it is made).
    val operations = document.operations
    val root = operations.indexOfFirst { !it.declaresAValue() }
    require(operations.getOrNull(root) is RcRootLayout)
    val box = (root + 1..operations.lastIndex).first { !operations[it].declaresAValue() }
    require(operations[box] is RcBoxLayout)
    // A container this app captured ([capture]) clips itself to the same radius; a second clip
    // would only antialias its edge twice.
    val ownModifiers = operations.drop(box + 1).takeWhile { it !is RcLayoutContent }
    if (ownModifiers.any { it is RcRoundedClipRectModifier }) return@runCatching bytes
    val radius = RcFloatWord.literal(cornerRadiusPx)
    val clip = RcRoundedClipRectModifier(radius, radius, radius, radius)
    RcDocumentCodec.encode(
      document.copy(operations = operations.take(box + 1) + clip + operations.drop(box + 1)),
    )
  }
    .getOrNull()

  /** Whether this only gives an id a value: no layout, modifier or drawing. */
  private fun RcOperation.declaresAValue(): Boolean =
    this is RcNamedVariable ||
      this is RcTextData ||
      this is RcFloatConstant ||
      this is RcFloatExpression ||
      this is RcIntegerConstant ||
      this is RcIntegerExpression ||
      this is RcColorConstant ||
      this is RcColorExpression

  /** The container's fill, which the watch writes from the card's state ([ContainerTint]). */
  const val CONTAINER_COLOR = "wear.container.color"

  /** The capture canvas, at mdpi: [instantiate] replaces it with the widget's. */
  private val CANVAS = RemoteCreationDisplayInfo(200, 112, 160)

  /** A Large container's values, which only a host that sets none of them would see. */
  private const val DEFAULT_PADDING_DP = 8f
  private const val DEFAULT_CORNER_DP = 26f

  /**
   * [content] in the widget's container, as a template: see above. Androidx's [WearWidgetContainer]
   * is internal, so this draws what it draws for the default (empty) `WearWidgetBrush`: a round
   * rect in [SURFACE_CONTAINER_LOW] with the corner radius, under the content padded by the
   * horizontal and vertical padding.
   *
   * A [cardStyle] with a Wear background of its own ([wearBackground]) draws it instead: its base
   * as the named fill's default, its layers and edge over it, all clipped to the named corner
   * radius, so the host's own radius shapes the style's surface. A [level] fills the container with
   * its reading, in the style's [wearLevelLook] ([RemoteWearContainer]).
   *
   * [profile] names the operations the content's components may use: the app's own player's for a
   * template, the Wear widget renderer's for a card captured for one widget.
   */
  suspend fun capture(
    context: CaptureHost,
    cardStyle: HaUberTheme = HaUberTheme.Classic,
    level: HaWearLevel? = null,
    profile: CaptureProfile = androidXExperimentalWrap,
    content: @Composable () -> Unit,
  ): ByteArray =
    captureSingleRemoteDocument(
        context = context,
        creationDisplayInfo = CANVAS,
        remoteDensity = RemoteDensity.Host,
        profile = profile,
      ) {
        // Expressions named in composition order, so a card drawn by its converter or by a card
        // design wrapping it names them alike.
        ProvideExpressionNames { NamedContainer(cardStyle, level, content) }
      }
      .bytes

  /** The container colour androidx's `WearWidgetContainer` fills for an empty brush. */
  private val SURFACE_CONTAINER_LOW = CLASSIC_WEAR_SURFACE

  @Composable
  private fun NamedContainer(
    cardStyle: HaUberTheme,
    level: HaWearLevel?,
    content: @Composable () -> Unit,
  ) {
    val horizontal = named(HORIZONTAL_PADDING, DEFAULT_PADDING_DP)
    val vertical = named(VERTICAL_PADDING, DEFAULT_PADDING_DP)
    val corner = named(CORNER_RADIUS, DEFAULT_CORNER_DP)
    val background = cardStyle.wearBackground()
    val fill =
      RemoteColor.createNamedRemoteColor(
        CONTAINER_COLOR,
        (background?.base ?: SURFACE_CONTAINER_LOW).toArgb(),
        RemoteValue.Domain.User,
      )
    RemoteWearContainer(background, fill, corner, level, cardStyle.wearLevelLook()) {
      RemoteBox(modifier = RemoteModifier.fillMaxSize().padding(horizontal, vertical)) { content() }
    }
  }

  /**
   * Whether [document] leaves its container frame to the watch: it declares one of these named
   * values, as a template [capture]s and a design exported with the widget container's `hostFrame:
   * device` (compose-ai-tools' `HostFramedWearWidgetDocument`) do. False for one that can't be
   * read.
   */
  fun namesFrame(document: ByteArray): Boolean = runCatching {
    RcDocumentCodec.decode(document, RcWireLimits()).namedVariables.any {
      it.name.removePrefix(USER_PREFIX) in FRAME_NAMES
    }
  }
    .getOrDefault(false)

  private const val USER_PREFIX = "USER:"
  private val FRAME_NAMES = setOf(HORIZONTAL_PADDING, VERTICAL_PADDING, CORNER_RADIUS)

  private fun named(name: String, defaultDp: Float) =
    RemoteDp.createNamedRemoteDp(name, defaultDp, RemoteValue.Domain.User)

  /**
   * [template] in [frame], for the Wear app's own player: the container values [instantiate] fills
   * for a widget, without the widget header or the Wear widget profile's rewrites, so the app's
   * card is the widget's layout. Its bindings stay, for the app to push live values. Null when it
   * can't be read.
   */
  fun forApp(template: ByteArray, frame: WearWidgetFrame, containerArgb: Int? = null): ByteArray? =
    runCatching {
      RcDocumentCodec.encode(
        RcDocumentCodec.decode(template, RcWireLimits())
          .hardcodeNamedValues(frameValues(frame, containerArgb)),
      )
    }
    .getOrNull()

  /**
   * [template] as the document for a widget with [frame] on [display], under [header] (Glance
   * Wear's own, for that frame), or null when it can't be made playable as a Wear widget.
   * [containerArgb] fills the container, the card's state tint ([ee.schimke.ha.rc.ContainerTint]);
   * null keeps the default surface. [onRefused] hears why it can't be played.
   */
  fun instantiate(
    template: ByteArray,
    frame: WearWidgetFrame,
    header: RcHeader,
    display: RcDisplay,
    containerArgb: Int? = null,
    onRefused: (reason: String) -> Unit = {},
  ): ByteArray? = runCatching {
    val adapted =
      RcDocumentCodec.decode(template, RcWireLimits())
        .withDeviceFonts()
        .hardcodeNamedValues(frameValues(frame, containerArgb))
        .hardcodeDensity(display.density, display.fontScale)
        .adaptTo(
          RcTargetProfiles.WEAR_WIDGETS,
          setOf(RcApproximation.TEXT, RcApproximation.THEME_COLORS),
          display,
        )
    if (!adapted.isPlayable) {
      onRefused(adapted.violations.map { it.message }.distinct().take(3).joinToString("; "))
      null
    } else RcDocumentCodec.encode(adapted.document.copy(header = header))
  }
    .getOrNull()

  /** What [frame] and [containerArgb] write into a template's named values. */
  private fun frameValues(frame: WearWidgetFrame, containerArgb: Int?) =
    mapOf(
      HORIZONTAL_PADDING to RcHardcodedValue.FloatValue(frame.horizontalPaddingDp),
      VERTICAL_PADDING to RcHardcodedValue.FloatValue(frame.verticalPaddingDp),
      CORNER_RADIUS to RcHardcodedValue.FloatValue(frame.cornerRadiusDp),
      CONTAINER_COLOR to RcHardcodedValue.Color(containerArgb ?: SURFACE_CONTAINER_LOW.toArgb()),
      // A design that lays itself out for its cell gets the room inside the container.
      HaCellSize.WIDTH_DP to
        RcHardcodedValue.FloatValue(frame.widthDp - 2 * frame.horizontalPaddingDp),
      HaCellSize.HEIGHT_DP to
        RcHardcodedValue.FloatValue(frame.heightDp - 2 * frame.verticalPaddingDp),
    )
}
