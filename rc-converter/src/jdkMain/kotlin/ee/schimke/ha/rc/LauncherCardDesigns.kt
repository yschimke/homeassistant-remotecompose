@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rcplayer.edit.RcApproximation
import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.edit.RcProfileViolation
import ee.schimke.composeai.rcplayer.edit.RcTargetProfile
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.adaptTo
import ee.schimke.composeai.rcplayer.edit.collapseConstantStateLayouts
import ee.schimke.composeai.rcplayer.edit.graphicsLayersAsImages
import ee.schimke.composeai.rcplayer.edit.hardcodeDensity
import ee.schimke.composeai.rcplayer.edit.hardcodeLayoutSizes
import ee.schimke.composeai.rcplayer.edit.hardcodeUnboundNamedValues
import ee.schimke.composeai.rcplayer.edit.optimize
import ee.schimke.composeai.rcplayer.edit.withEllipsesWritten
import ee.schimke.composeai.rcplayer.edit.withoutExpressionAnimations
import ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier
import ee.schimke.composeai.rcplayer.protocol.RcBoxLayout
import ee.schimke.composeai.rcplayer.protocol.RcColumnLayout
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcHeightModifier
import ee.schimke.composeai.rcplayer.protocol.RcHostMetadataAction
import ee.schimke.composeai.rcplayer.protocol.RcHostNamedAction
import ee.schimke.composeai.rcplayer.protocol.RcHostNamedActionValue
import ee.schimke.composeai.rcplayer.protocol.RcLayoutContent
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcNoArg
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcOperation
import ee.schimke.composeai.rcplayer.protocol.RcPaddingModifier
import ee.schimke.composeai.rcplayer.protocol.RcRootLayout
import ee.schimke.composeai.rcplayer.protocol.RcRowLayout
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcTextLayout
import ee.schimke.composeai.rcplayer.protocol.RcTouchExpression
import ee.schimke.composeai.rcplayer.protocol.RcWidthModifier
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HA_ACTION_NAME
import ee.schimke.ha.rc.components.HA_ENTITY_ACTION_NAME
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaCellSize
import kotlin.math.min
import kotlinx.coroutines.runBlocking

/**
 * A launcher widget drawn from a card's **named design** (`design_id:`, or a design the card was
 * switched to on the phone): the same design bytes the dashboard plays, made into a document the
 * launcher's platform player can draw. The dashboard pushes the design's named values to its
 * player; a launcher can't receive them, so the widget is baked, as every launcher design is
 * ([LauncherDesigns]): its values written in from the snapshot, so the first frame shows current
 * data and each update is a fresh bake.
 *
 * What [render] does to the design, in order:
 * 1. **Values**: [LauncherDesigns.bakeValues] — the card's bindings, its slot pictures fetched and
 *    embedded, constant state layouts collapsed.
 * 2. **Controls**: a design with a drag control (a touch expression) is refused. A launcher widget
 *    with a slider starts locked behind "Slide to unlock" (slider-controls.md), which a launcher
 *    document must be captured with; a design made for the dashboard has no lock to start in, so
 *    its card draws its built-in widget instead, which locks. A design of taps alone plays unlocked
 *    (`HaControlLockMode.Off`), as a launcher widget of taps does.
 * 3. **Taps**: each `ha` and `ha.entity_action` host action becomes a numeric host action carrying
 *    its payload as metadata, the only kind the platform bridges to a `PendingIntent`. Its action
 *    is resolved here from the card's own config ([CardTemplatePlayback.resolveTap],
 *    [CardTemplatePlayback.resolveEntityAction]), never taken from the design, and handed back in
 *    [Baked.actions] for the host's `resolved_action` `PendingIntent`. A tap whose action resolves
 *    to nothing is dropped; one whose payload isn't a constant can't be resolved here, and the
 *    design is refused.
 * 4. **Size**: a design that lays itself out for its cell ([fillsItsCell], [HaCellSize]) gets the
 *    cell's size written in and is drawn at it, unscaled: its photo fills the cell and its buttons
 *    keep their touch size. Any other design is laid out between [render]'s `layoutWidthDp` (the
 *    width the dashboard draws the card at, or the cell's when that is wider) and the narrowest a
 *    dashboard draws one ([layoutWidths]), wherever it can be drawn largest, never narrower than
 *    its fixed-width parts need side by side, and scaled to fit the cell whole — a 456 dp design in
 *    a two-cell widget is drawn small rather than cropped or squeezed. The scale is folded into the
 *    display density, which every dp and sp of a host-density design reads. The card's surface then
 *    fills the cell's height with the card in its middle ([withSurfaceFillingCell]).
 * 5. **Layers**: each graphics layer (a door tilting open, a tint fading in) is captured as a still
 *    image ([graphicsLayersAsImages]), since the launcher's player leaves out a component that has
 *    one. The design is written with the layer it should have; one that can't be captured is
 *    refused.
 * 6. **Fonts**: a Google font the design names becomes the device face behind it
 *    ([withDeviceFonts]), since the launcher's player can't download one.
 * 7. **Profile**: the widget's header (canvas, density, wire version), and the document adapted to
 *    the launcher's operations ([adaptTo]); a design that can't be made playable there is refused.
 *
 * A refusal says why ([Outcome.Refused]); the host logs it and draws the card's built-in widget.
 */
object LauncherCardDesigns {

  /** What [render] made: the widget's document, or why it couldn't. */
  sealed interface Outcome {
    /** The launcher document and each numeric action id's card-local action. */
    class Baked(val bytes: ByteArray, val actions: Map<Int, HaAction>, val scale: Float) : Outcome

    class Refused(val reason: String) : Outcome
  }

  /**
   * What a widget gives up to be drawn whole on its launcher: text styling and the system palette
   * Android 16 doesn't have, and its player's running every click under the finger, so that a tap
   * on a card's switch doesn't also open the app.
   */
  private val WIDGET_APPROXIMATIONS =
    setOf(RcApproximation.TEXT, RcApproximation.THEME_COLORS, RcApproximation.INNERMOST_CLICK)

  /** The launcher profile a capture profile is played by. */
  fun targetFor(systemTheme: Boolean): RcTargetProfile =
    if (systemTheme) RcTargetProfiles.WIDGETS_V7 else RcTargetProfiles.WIDGETS_V6

  /**
   * [bytes], a widget the app captured itself for a [widthPx] × [heightPx] cell, as [target] can
   * play it: generic steps, none of them about one card, that a person's design goes through too.
   *
   * No launcher can bind a named value or play the widget at another size than its cell's, so both
   * are written in first: a colour or a size worked out from them is then the constant Android 16's
   * player needs. It shows a warning sign for a size in dp, and nothing for a colour it would have
   * to look up. A widget changes by being given another document, so a change of value has nothing
   * to animate from. [adaptTo] then rewrites what is left.
   */
  internal fun playableBy(
    context: CaptureHost,
    target: RcTargetProfile,
    bytes: ByteArray,
    widthPx: Int,
    heightPx: Int,
    densityDpi: Int,
    fontScale: Float,
  ): ByteArray = runCatching {
    val document = RcDocumentCodec.decode(bytes, RcWireLimits())
    val adapted =
      document
        .hardcodeUnboundNamedValues()
        .hardcodeLayoutSizes(widthPx.toFloat(), heightPx.toFloat())
        .collapseConstantStateLayouts()
        .withoutExpressionAnimations()
        .optimize()
        .adaptTo(target, WIDGET_APPROXIMATIONS, RcDisplay(densityDpi / 160f, fontScale))
        .document
        .copy(header = document.header)
        .withLongLinesShortened(context, widthPx, heightPx)
    RcDocumentCodec.encode(adapted)
  }
    .getOrDefault(bytes)

  /**
   * This document with the ellipsis of each one-line text that needs one written into it, since the
   * launcher's player cuts such a line off mid-letter ([withEllipsesWritten]): shortened to the
   * width it is laid out in at [widthPx] × [heightPx].
   */
  private fun RcDocument.withLongLinesShortened(
    context: CaptureHost,
    widthPx: Int,
    heightPx: Int,
  ): RcDocument {
    if (operations.none { it is RcTextLayout }) return this
    val textWidth = platformTextWidth() ?: return this
    val sizes = componentSizesPx(context, RcDocumentCodec.encode(this), widthPx, heightPx)
    return withEllipsesWritten(sizes.mapValues { it.value.width }, textWidth)
  }

  /**
   * [template] (a host-density dashboard design) as a launcher widget [widthDp] × [heightDp] on
   * this display ([densityDpi], [fontScale]). [playback] binds it for the card
   * ([CardDesignTemplates. playback] over [template]); [measureHeightPx] measures a folded
   * document's height at a width in pixels, or null when it can't (the design is then scaled by
   * width alone).
   */
  fun render(
    context: CaptureHost,
    template: ByteArray,
    playback: CardTemplatePlayback,
    snapshot: HaSnapshot,
    widthDp: Int,
    heightDp: Int,
    densityDpi: Int,
    fontScale: Float,
    layoutWidthDp: Int,
    captureProfile: CaptureProfile,
    target: RcTargetProfile,
    fetchImage: (url: String) -> ByteArray? = { null },
    measureHeightPx: (bytes: ByteArray, widthPx: Int) -> Int? = { bytes, widthPx ->
      measureDocumentHeightPx(context, bytes, widthPx)
    },
    measureMinWidthPx: (bytes: ByteArray) -> Int? = { bytes ->
      measureDocumentMinWidthPx(context, bytes)
    },
    clock: HaClock = SystemHaClock,
  ): Outcome {
    // A design that lays itself out for its cell reads the cell's size: written in, it fills the
    // cell at its own scale instead of being laid out at the dashboard's width and shrunk.
    val fillsCell = fillsItsCell(template)
    val cell =
      if (fillsCell)
        mapOf(HaCellSize.WIDTH_DP to widthDp.toFloat(), HaCellSize.HEIGHT_DP to heightDp.toFloat())
      else emptyMap()
    val baked =
      LauncherDesigns.bakeValues(template, playback, snapshot, fetchImage, clock, floats = cell)
        ?: return Outcome.Refused("its values or pictures couldn't be written in")
    val document =
      runCatching { RcDocumentCodec.decode(baked, RcWireLimits()).withDeviceFonts() }.getOrNull()
        ?: return Outcome.Refused("it isn't a document this app can read")
    if (document.operations.any { it is RcTouchExpression }) {
      return Outcome.Refused(
        "it has a drag control, and a launcher widget with one starts locked, which a dashboard " +
          "design can't",
      )
    }
    if (document.isPixelDesign()) {
      return Outcome.Refused(
        "it is drawn at fixed pixel sizes (an exported design), which a launcher widget can't scale " +
          "into its cell yet",
      )
    }
    val (tapped, actions) =
      when (val taps = launcherTaps(document, playback, snapshot)) {
        is Taps.Rewritten -> taps.document to taps.actions
        is Taps.Refused -> return Outcome.Refused(taps.reason)
      }

    // Lay the design out where the dashboard would, then scale it into the cell, whole.
    // A design whose fixed-width parts need more than the dashboard's card (316 dp and 140 dp
    // columns on a 387 dp phone) is laid out as wide as they need, so none is squeezed. What fills,
    // wraps or is end-aligned needs nothing more and leaves the dashboard's width alone.
    val density = densityDpi / 160f
    val atOne =
      if (fillsCell) null
      else
        runCatching {
          RcDocumentCodec.encode(
            tapped
              .withoutGraphicsLayers()
              .hardcodeDensity(density, fontScale)
              .dpSizesAsPixels(density)
              .optimize(),
          )
        }
          .getOrNull()
    val measureHeightDp = { width: Float ->
      atOne
        ?.let { runCatching { measureHeightPx(it, (width * density).toInt()) }.getOrNull() }
        ?.takeIf { it > 0 }
        ?.let { it / density }
    }
    val dashboardWidth = maxOf(widthDp, layoutWidthDp).toFloat()
    val minWidth =
      atOne?.let { runCatching { measureMinWidthPx(it) }.getOrNull() }?.let { it / density }
    val (naturalHeight, scale) =
      if (fillsCell) null to 1f
      else
        layoutWidths(widthDp, dashboardWidth, minWidth)
          .map { width ->
            val height = measureHeightDp(width)
            height to fitScale(widthDp, heightDp, width, height)
          }
          .maxBy { (_, scale) -> scale }

    val header =
      runCatching { widgetHeader(context, widthDp, heightDp, densityDpi, captureProfile) }
        .getOrNull() ?: return Outcome.Refused("the widget's header couldn't be made")
    val display = RcDisplay(density * scale, fontScale)
    val fitted = runCatching {
      tapped
        .hardcodeDensity(display.density, display.fontScale)
        .dpSizesAsPixels(display.density)
        .withoutIdentityDrawContent()
        .let { card ->
          card.withSurfaceFillingCell()
            ?: card.centredVertically(
              naturalHeight?.let { (heightDp - it * scale) / 2f * density } ?: 0f,
            )
        }
        .copy(header = header)
        .withLayersCaptured(
          context,
          widthPx = (widthDp * density).toInt(),
          heightPx = (heightDp * density).toInt(),
          display,
        )
    }
      .getOrElse {
        return Outcome.Refused("its graphics layers couldn't be drawn: ${it.message}")
      }
    if (fitted.operations.any { it is RcGraphicsLayerModifier }) {
      return Outcome.Refused(
        "it has a graphics layer that can't be captured as an image (it changes as it plays, has " +
          "a shadow or blur, or holds a button), and the launcher's player leaves those out",
      )
    }
    val adapted = runCatching {
      fitted.optimize().copy(header = header).adaptTo(target, WIDGET_APPROXIMATIONS, display)
    }
      .getOrElse {
        return Outcome.Refused("it couldn't be adapted to the launcher's player: ${it.message}")
      }
    val blocking = adapted.violations.filter { it.kind !in TOLERATED }
    if (blocking.isNotEmpty()) {
      return Outcome.Refused(
        "the launcher's player can't draw it: " +
          blocking.map { it.message }.distinct().take(3).joinToString("; "),
      )
    }
    val bytes = runCatching {
      RcDocumentCodec.encode(
        adapted.document
          .copy(header = header)
          .withLongLinesShortened(context, header.width, header.height),
      )
    }
      .getOrElse {
        return Outcome.Refused("it couldn't be written for the launcher: ${it.message}")
      }
    if (!fitsAWidgetUpdate(bytes)) {
      return Outcome.Refused(
        "it is ${bytes.size / 1024} KB, more than the ${MAX_DOCUMENT_BYTES / 1024} KB a launcher " +
          "widget's update can carry",
      )
    }
    return Outcome.Baked(bytes, actions, scale)
  }

  /**
   * This document, laid out in a [widthPx] × [heightPx] cell, with its graphics layers as images
   * the AndroidX player draws.
   */
  private fun RcDocument.withLayersCaptured(
    context: CaptureHost,
    widthPx: Int,
    heightPx: Int,
    display: RcDisplay,
  ): RcDocument {
    if (operations.none { it is RcGraphicsLayerModifier }) return this
    // Its layers move nothing they don't draw, and the player can't draw one inside another.
    val laidOut = RcDocumentCodec.encode(withoutGraphicsLayers())
    val sizes = componentSizesPx(context, laidOut, widthPx, heightPx)
    return graphicsLayersAsImages({ layerImage(context, it) }, display) { sizes[it] }.document
  }

  private fun RcDocument.withoutGraphicsLayers(): RcDocument =
    copy(operations = operations.filterNot { it is RcGraphicsLayerModifier })

  /**
   * The scale that fits a design laid out [layoutWidthDp] wide (and [naturalHeightDp] tall, when
   * measured) into a [widthDp] × [heightDp] cell, whole: never larger than it was drawn.
   */
  internal fun fitScale(
    widthDp: Int,
    heightDp: Int,
    layoutWidthDp: Float,
    naturalHeightDp: Float?,
  ): Float {
    val byWidth = widthDp / layoutWidthDp
    val byHeight = naturalHeightDp?.let { heightDp / it } ?: byWidth
    return min(1f, min(byWidth, byHeight)).coerceAtLeast(MIN_SCALE)
  }

  /**
   * The widths, in dp, to try laying a design out at for a cell [widthDp] wide: the dashboard's
   * first, then narrower ones down to [MIN_LAYOUT_WIDTH_DP], since a card laid out narrower is
   * scaled down less where the cell has height to spare. Never narrower than the cell or than
   * [minWidthDp], what its fixed-width parts need; just the one width when that couldn't be
   * measured.
   */
  internal fun layoutWidths(
    widthDp: Int,
    dashboardWidthDp: Float,
    minWidthDp: Float?,
  ): List<Float> {
    val widest = maxOf(dashboardWidthDp, minWidthDp ?: 0f)
    val narrowest = maxOf(MIN_LAYOUT_WIDTH_DP, widthDp.toFloat(), minWidthDp ?: widest)
    if (narrowest >= widest) return listOf(widest)
    return List(LAYOUT_WIDTHS) { widest + (narrowest - widest) * it / (LAYOUT_WIDTHS - 1) }
  }

  /** As narrow as a dashboard column draws a card; a card's text is cut short below it. */
  private const val MIN_LAYOUT_WIDTH_DP = 240f

  /** How many widths are measured: a launcher re-makes its widgets often. */
  private const val LAYOUT_WIDTHS = 4

  /**
   * Whether [template] lays itself out for the cell it is drawn in: it reads the cell's height
   * ([HaCellSize.HEIGHT_DP]), which only such a design does (the UI Builder compiler's photo with
   * controls, the round thermostat card).
   */
  internal fun fillsItsCell(template: ByteArray): Boolean =
    runCatching { RcDocumentCodec.decode(template, RcWireLimits()) }
      .getOrNull()
      ?.operations
      ?.filterIsInstance<RcNamedVariable>()
      ?.any { it.name.substringAfter(':') == HaCellSize.HEIGHT_DP } == true

  /** Below this a design is unreadable; it is drawn at this and clipped rather than vanish. */
  private const val MIN_SCALE = 0.2f

  /**
   * The most a design's launcher document may weigh. `RemoteViews` cross Binder, whose transaction
   * buffer is about 1 MB shared by everything in flight; the provider keeps a card's pictures under
   * 512 KB for the same reason.
   */
  internal const val MAX_DOCUMENT_BYTES = 512 * 1024

  /** Whether a launcher document of [bytes] is small enough to send in a widget update. */
  internal fun fitsAWidgetUpdate(bytes: ByteArray): Boolean = bytes.size <= MAX_DOCUMENT_BYTES

  /**
   * Whether this design is drawn at fixed pixel sizes (an export at the builder's own density)
   * rather than in dp the display scales: it sizes things in pixels and nothing in dp. Folding a
   * scale into the density moves none of its sizes, offsets or drawings, so it would be drawn at
   * the builder's size and cropped, its far side (a garage door's buttons) lost.
   */
  internal fun RcDocument.isPixelDesign(): Boolean {
    val sizes = operations.mapNotNull {
      when (it) {
        is RcWidthModifier -> it.type
        is RcHeightModifier -> it.type
        else -> null
      }
    }
    return EXACT in sizes && EXACT_DP !in sizes
  }

  /** The header a launcher capture writes for this cell: its canvas, density and wire version. */
  private fun widgetHeader(
    context: CaptureHost,
    widthDp: Int,
    heightDp: Int,
    densityDpi: Int,
    profile: CaptureProfile,
  ): RcHeader {
    val bytes = runBlocking {
      captureSingleRemoteDocument(
          context = context,
          creationDisplayInfo =
            RemoteCreationDisplayInfo(
              (widthDp * densityDpi / 160f).toInt(),
              (heightDp * densityDpi / 160f).toInt(),
              densityDpi,
            ),
          profile = profile,
        ) {}
        .bytes
    }
    return RcDocumentCodec.decode(bytes, RcWireLimits()).header
  }

  /**
   * This document with each width and height given in dp (`EXACT_DP`, which the player multiplies
   * by its own density) given in pixels at [density] instead, so a design's fixed sizes scale with
   * the rest of it ([hardcodeDensity] folds the sizes written as expressions over the density).
   */
  internal fun RcDocument.dpSizesAsPixels(density: Float): RcDocument =
    copy(
      operations =
        operations.map { op ->
          when {
            op is RcWidthModifier && op.type == EXACT_DP && !op.value.isNaNEncoded ->
              RcWidthModifier(EXACT, RcFloatWord.literal(op.value.value * density))
            op is RcHeightModifier && op.type == EXACT_DP && !op.value.isNaNEncoded ->
              RcHeightModifier(EXACT, RcFloatWord.literal(op.value.value * density))
            else -> op
          }
        },
    )

  /**
   * This document with its card's surface as tall as the cell and what is on it in the middle, so
   * the card has no bare band above or below it (adaptive-card-layouts.md, "No dead space"). The
   * surface is the outermost component with a background; it and the boxes around it are given the
   * cell's height, which a player works out itself, so the surface also fills a cell taller than
   * the launcher said it was.
   *
   * Null when it has no such surface to stretch: one drawn on a canvas, of a set height, or beside
   * others.
   */
  internal fun RcDocument.withSurfaceFillingCell(): RcDocument? {
    var parent = operations.indexOfFirst { it is RcRootLayout }
    if (parent < 0) return null
    val filled = HashSet<Int>()
    while (true) {
      val card = componentsIn(parent).singleOrNull() ?: return null
      val modifiers = operations.drop(card + 1).takeWhile { it !is RcLayoutContent }
      if (modifiers.any { it is RcHeightModifier }) return null
      val op = operations[card]
      if (op !is RcBoxLayout && op !is RcColumnLayout && op !is RcRowLayout) return null
      filled += card
      if (modifiers.none { it is RcBackgroundModifier }) {
        parent = card
        continue
      }
      val centred =
        when (op) {
          is RcBoxLayout -> op.copy(verticalPositioning = CENTER)
          is RcRowLayout -> op.copy(verticalPositioning = CENTER)
          is RcColumnLayout ->
            if (op.verticalPositioning == TOP) op.copy(verticalPositioning = CENTER) else op
          else -> op
        }
      return copy(
        operations =
          operations.flatMapIndexed { i, it ->
            if (i !in filled) listOf(it)
            else
              listOf(
                if (i == card) centred else it,
                RcHeightModifier(FILL, RcFloatWord.literal(1f)),
              )
          },
      )
    }
  }

  /** The layout components directly inside the one at [parent], by index. */
  private fun RcDocument.componentsIn(parent: Int): List<Int> {
    val found = ArrayList<Int>()
    var depth = 0
    for (i in parent + 1 until operations.size) {
      val op = operations[i]
      if (op.opcode == RcOpcodes.CONTAINER_END) {
        if (--depth < 0) break
      } else if (op.opcode in RcOpcodes.CONTAINER_STARTS) {
        // A component's children sit in its content, whose end is then the end of the search.
        if (depth == 0 && op is RcLayoutContent) continue
        if (depth == 0 && op.javaClass.simpleName.endsWith("Layout")) found += i
        depth++
      }
    }
    return found
  }

  /**
   * This document with its card moved [topPx] down, so a card scaled by width sits in the middle of
   * a taller cell rather than against its top edge (adaptive-card-layouts.md, "No dead space"): a
   * top padding ahead of the card's own modifiers, which is outside its size and background.
   */
  internal fun RcDocument.centredVertically(topPx: Float): RcDocument {
    if (topPx < 1f) return this
    val root = operations.indexOfFirst { it is RcRootLayout }
    if (root < 0) return this
    val card =
      (root + 1 until operations.size).firstOrNull { i ->
        val name = operations[i].javaClass.simpleName
        name.startsWith("Rc") && name.endsWith("Layout") && operations[i] !is RcRootLayout
      } ?: return this
    val zero = RcFloatWord.literal(0f)
    val padding = RcPaddingModifier(zero, RcFloatWord.literal(topPx), zero, zero)
    return copy(
      operations = operations.take(card + 1) + padding + operations.drop(card + 1),
    )
  }

  /**
   * What [adaptTo] reports that a launcher widget plays anyway, as the app's own launcher captures
   * do: the header's API level (`platformWidgetDocument` writes Android 16's wire version), and a
   * colour or border width read from an id rather than written as a literal.
   */
  private val TOLERATED =
    setOf(
      RcProfileViolation.Kind.HEADER_API_LEVEL,
      RcProfileViolation.Kind.DYNAMIC_VALUE,
      RcProfileViolation.Kind.DENSITY_SCALED,
    )

  /**
   * This document without `drawWithContent { drawContent() }` modifiers that draw nothing of their
   * own: a design declares its binding recipe that way (`CardDesignTemplates.declaringRecipe`), and
   * on Android 16's launcher a draw-content inside canvas operations repaints its component
   * forever.
   */
  internal fun RcDocument.withoutIdentityDrawContent(): RcDocument {
    val ops = operations
    val kept = ArrayList<RcOperation>(ops.size)
    var i = 0
    while (i < ops.size) {
      if (
        i + 2 < ops.size &&
          ops[i].isNoArg(RcOpcodes.CANVAS_OPERATIONS) &&
          ops[i + 1].isNoArg(RcOpcodes.DRAW_CONTENT) &&
          ops[i + 2].isNoArg(RcOpcodes.CONTAINER_END)
      ) {
        i += 3
        continue
      }
      kept += ops[i++]
    }
    return if (kept.size == ops.size) this else copy(operations = kept)
  }

  private fun RcOperation.isNoArg(opcode: Int): Boolean = this is RcNoArg && this.opcode == opcode

  /** `DimensionModifierOperation.Type`: pixels and dp. */
  private const val EXACT = 0
  private const val EXACT_DP = 6
  private const val FILL = 1

  /** A layout's vertical positioning: `CENTER` and `TOP`. */
  private const val CENTER = 2
  private const val TOP = 4

  internal sealed interface Taps {
    class Rewritten(val document: RcDocument, val actions: Map<Int, HaAction>) : Taps

    class Refused(val reason: String) : Taps
  }

  /** [document]'s card taps as numeric host actions: see [LauncherCardDesigns], step 3. */
  internal fun launcherTaps(
    document: RcDocument,
    playback: CardTemplatePlayback,
    snapshot: HaSnapshot,
  ): Taps {
    val texts = document.operations.filterIsInstance<RcTextData>().associateBy { it.id }
    val names =
      texts.values
        .filter { it.text == HA_ACTION_NAME || it.text == HA_ENTITY_ACTION_NAME }
        .associate { it.id to it.text }
    val actions = linkedMapOf<Int, HaAction>()
    val byAction = HashMap<HaAction, Int>()
    val rewritten = ArrayList<RcOperation>(document.operations.size)
    for (op in document.operations) {
      val name = (op as? RcHostNamedAction)?.let { names[it.nameTextId] }
      if (op !is RcHostNamedAction || name == null) {
        rewritten += op
        continue
      }
      val payloadId = (op.value as? RcHostNamedActionValue.TextValue)?.valueId
      val payload =
        payloadId?.let { texts[it]?.text }
          ?: return Taps.Refused("a tap's action changes as it plays, so it can't be checked here")
      val action =
        if (name == HA_ACTION_NAME) playback.resolveTap(decodeHaAction(payload), snapshot)
        else playback.resolveEntityAction(payload, snapshot)
      // A tap the card has no action for does nothing, as on the dashboard.
      if (action == HaAction.None) continue
      val id =
        byAction.getOrPut(action) {
          var candidate =
            (encodeHaAction(action).hashCode() and Int.MAX_VALUE).takeIf { it != 0 } ?: 1
          while (candidate in actions) candidate =
            if (candidate == Int.MAX_VALUE) 1 else candidate + 1
          actions[candidate] = action
          candidate
        }
      rewritten += RcHostMetadataAction(id, payloadId)
    }
    return Taps.Rewritten(document.copy(operations = rewritten), actions)
  }
}
