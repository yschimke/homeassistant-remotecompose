@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.content.Context
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rcplayer.edit.RcApproximation
import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.edit.RcProfileViolation
import ee.schimke.composeai.rcplayer.edit.RcTargetProfile
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.adaptTo
import ee.schimke.composeai.rcplayer.edit.hardcodeDensity
import ee.schimke.composeai.rcplayer.edit.optimize
import ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier
import ee.schimke.composeai.rcplayer.protocol.RcBorderModifier
import ee.schimke.composeai.rcplayer.protocol.RcCanvasContent
import ee.schimke.composeai.rcplayer.protocol.RcCanvasLayout
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcCoreText
import ee.schimke.composeai.rcplayer.protocol.RcDocLayout
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerAttribute
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcHeightModifier
import ee.schimke.composeai.rcplayer.protocol.RcHostMetadataAction
import ee.schimke.composeai.rcplayer.protocol.RcHostNamedAction
import ee.schimke.composeai.rcplayer.protocol.RcHostNamedActionValue
import ee.schimke.composeai.rcplayer.protocol.RcImageLayout
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcNoArg
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcOperation
import ee.schimke.composeai.rcplayer.protocol.RcPaddingModifier
import ee.schimke.composeai.rcplayer.protocol.RcRootLayout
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
import kotlin.math.abs
import kotlin.math.cos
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
 *    keep their touch size. Any other design is laid out at [render]'s `layoutWidthDp` (the width
 *    the dashboard draws the card at, or the cell's when that is wider), widened to what its
 *    fixed-width parts need side by side, measured, and scaled to fit the cell whole — a 456 dp
 *    design in a two-cell widget is drawn small rather than cropped or reflowed into a width it
 *    wasn't drawn for. The scale is folded into the display density, which every dp and sp of a
 *    host-density design reads.
 * 5. **Profile**: the widget's header (canvas, density, wire version), and the document adapted to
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

  /** The launcher profile a capture profile is played by. */
  fun targetFor(systemTheme: Boolean): RcTargetProfile =
    if (systemTheme) RcTargetProfiles.WIDGETS_V7 else RcTargetProfiles.WIDGETS_V6

  /**
   * [template] (a host-density dashboard design) as a launcher widget [widthDp] × [heightDp] on
   * this display ([densityDpi], [fontScale]). [playback] binds it for the card
   * ([CardDesignTemplates. playback] over [template]); [measureHeightPx] measures a folded
   * document's height at a width in pixels, or null when it can't (the design is then scaled by
   * width alone).
   */
  fun render(
    context: Context,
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
  ): Outcome {
    // A design that lays itself out for its cell reads the cell's size: written in, it fills the
    // cell at its own scale instead of being laid out at the dashboard's width and shrunk.
    val fillsCell = fillsItsCell(template)
    val cell =
      if (fillsCell)
        mapOf(HaCellSize.WIDTH_DP to widthDp.toFloat(), HaCellSize.HEIGHT_DP to heightDp.toFloat())
      else emptyMap()
    val baked =
      LauncherDesigns.bakeValues(template, playback, snapshot, fetchImage, floats = cell)
        ?: return Outcome.Refused("its values or pictures couldn't be written in")
    val document =
      runCatching {
        RcDocumentCodec.decode(baked, RcWireLimits())
          .withoutIdentityGraphicsLayers()
          .flattenGraphicsLayers()
      }
        .getOrNull() ?: return Outcome.Refused("it isn't a document this app can read")
    if (document.nestsGraphicsLayers()) {
      return Outcome.Refused(
        "it draws a graphics layer inside another (a tilting door in a dimmed card), which the " +
          "launcher's player can't",
      )
    }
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
            tapped.hardcodeDensity(density, fontScale).dpSizesAsPixels(density).optimize(),
          )
        }
          .getOrNull()
    val dashboardWidth = maxOf(widthDp, layoutWidthDp).toFloat()
    val minWidth =
      atOne
        ?.let { runCatching { measureMinWidthPx(it) }.getOrNull() }
        ?.takeIf { it > 0 }
        ?.let { it / density }
    val layoutWidth = if (fillsCell) widthDp.toFloat() else maxOf(dashboardWidth, minWidth ?: 0f)
    val naturalHeight =
      atOne
        ?.let { runCatching { measureHeightPx(it, (layoutWidth * density).toInt()) }.getOrNull() }
        ?.takeIf { it > 0 }
        ?.let { it / density }
    val scale = if (fillsCell) 1f else fitScale(widthDp, heightDp, layoutWidth, naturalHeight)

    val header =
      runCatching { widgetHeader(context, widthDp, heightDp, densityDpi, captureProfile) }
        .getOrNull() ?: return Outcome.Refused("the widget's header couldn't be made")
    val display = RcDisplay(density * scale, fontScale)
    val adapted = runCatching {
      tapped
        .hardcodeDensity(display.density, display.fontScale)
        .dpSizesAsPixels(display.density)
        .withoutIdentityDrawContent()
        .centredVertically(
          naturalHeight?.let { (heightDp - it * scale) / 2f * density } ?: 0f,
        )
        .optimize()
        .flattenGraphicsLayers()
        .copy(header = header)
        .adaptTo(target, setOf(RcApproximation.TEXT, RcApproximation.THEME_COLORS), display)
    }
      .getOrElse {
        return Outcome.Refused("it couldn't be adapted to the launcher's player: ${it.message}")
      }
    val blocking = adapted.violations.filter { it.kind !in TOLERATED }
    if (blocking.isNotEmpty()) {
      return Outcome.Refused(
        "the launcher's player can't draw it: " +
          blocking.take(3).joinToString("; ") { it.message },
      )
    }
    val bytes = runCatching {
      RcDocumentCodec.encode(adapted.document.copy(header = header))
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
   * Whether [template] lays itself out for the cell it is drawn in: it reads the cell's height
   * ([HaCellSize.HEIGHT_DP]), which only such a design does (the UI Builder compiler's photo with
   * controls).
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
    context: Context,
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

  /**
   * This document without graphics layers that change nothing: every attribute a literal at its
   * identity (scale 1, no turn or move, alpha 1, no shadow, blur or clip shape). A card's frame
   * wraps a design in an alpha layer for an unavailable entity (`RemoteHaUnavailableFrame`); baked
   * for an available one, it is alpha 1, and it would otherwise hold the design's own layers.
   */
  internal fun RcDocument.withoutIdentityGraphicsLayers(): RcDocument {
    val kept = operations.filterNot { it is RcGraphicsLayerModifier && it.isIdentity() }
    return if (kept.size == operations.size) this else copy(operations = kept)
  }

  /**
   * Flattens static [RcGraphicsLayerModifier]s into plain layout/background operations so Android
   * 16 launcher `RemoteViews` (which drop components carrying `RenderNode`-backed graphics layers)
   * still draw closed, half-open, and night-tinted designs:
   * - Invisible layers (`alpha <= 0.005`, `|rotationX| >= 80°`, or zero scale) drop their whole
   *   component subtree.
   * - Identity layers strip the modifier so the component draws directly.
   * - Translucent layers (`0 < alpha < 1`) fold their alpha into descendant
   *   [RcBackgroundModifier]s.
   * - Tilted layers (`0 < |rotationX| < 80°`) approximate the top-hinged perspective swing by
   *   scaling the component's height by `cos(rotationX)`.
   *
   * Layers with still-dynamic (NaN-encoded) attributes are left untouched.
   */
  fun RcDocument.flattenGraphicsLayers(): RcDocument {
    if (operations.none { it is RcGraphicsLayerModifier }) return this
    val colors = operations.filterIsInstance<RcColorConstant>().associateBy { it.id }
    val out = ArrayList<RcOperation>(operations.size)
    flattenRange(operations, 0, operations.size, parentHeight = null, alphaScale = 1f, colors, out)
    return copy(operations = out)
  }

  private fun flattenRange(
    ops: List<RcOperation>,
    from: Int,
    to: Int,
    parentHeight: RcHeightModifier?,
    alphaScale: Float,
    colors: Map<Int, RcColorConstant>,
    out: MutableList<RcOperation>,
  ) {
    var i = from
    while (i < to) {
      val op = ops[i]
      if (op.opcode in RcOpcodes.CONTAINER_STARTS) {
        val end = findContainerEnd(ops, i, to)
        if (end < 0) {
          out += op
          i++
          continue
        }
        val directLayer = findDirectGraphicsLayer(ops, i + 1, end)
        val parsed = directLayer?.let(::parseStaticLayer)
        if (parsed != null) {
          val effectiveAlpha = alphaScale * parsed.alpha
          if (
            effectiveAlpha <= 0.005f ||
              abs(parsed.rotationX) >= 80f ||
              parsed.scaleX == 0f ||
              parsed.scaleY == 0f
          ) {
            // Component is invisible in this baked state: omit its entire subtree.
            i = end + 1
            continue
          }
          val canFlatten =
            parsed.scaleX == 1f &&
              parsed.scaleY == 1f &&
              (effectiveAlpha >= 0.999f ||
                canFlattenTranslucentSubtree(ops, i, end, directLayer, colors))
          if (canFlatten) {
            val heightFactor =
              if (abs(parsed.rotationX) > 0.5f) {
                cos(Math.toRadians(parsed.rotationX.toDouble())).toFloat().coerceIn(0f, 1f)
              } else 1f
            val ownHeight =
              findDirectLiteralHeight(ops, i + 1, end)?.let { scaleHeight(it, heightFactor) }
                ?: parentHeight
                  ?.takeIf { heightFactor < 0.999f }
                  ?.let { scaleHeight(it, heightFactor) }
                ?: parentHeight
            out += op.withScaledImageAlpha(effectiveAlpha)
            flattenContainerBody(
              ops = ops,
              from = i + 1,
              to = end,
              dropLayer = directLayer,
              heightFactor = heightFactor,
              parentHeight = parentHeight,
              childParentHeight = ownHeight,
              alphaScale = effectiveAlpha,
              colors = colors,
              out = out,
            )
            out += ops[end]
            i = end + 1
            continue
          }
        }
        val nextParentHeight = findDirectLiteralHeight(ops, i + 1, end) ?: parentHeight
        out += op.withScaledImageAlpha(alphaScale)
        flattenRange(ops, i + 1, end, nextParentHeight, alphaScale, colors, out)
        out += ops[end]
        i = end + 1
      } else {
        out +=
          if (alphaScale < 0.999f && op is RcBackgroundModifier) {
            op.withScaledAlpha(alphaScale, colors)
          } else op
        i++
      }
    }
  }

  private fun flattenContainerBody(
    ops: List<RcOperation>,
    from: Int,
    to: Int,
    dropLayer: RcGraphicsLayerModifier,
    heightFactor: Float,
    parentHeight: RcHeightModifier?,
    childParentHeight: RcHeightModifier?,
    alphaScale: Float,
    colors: Map<Int, RcColorConstant>,
    out: MutableList<RcOperation>,
  ) {
    var i = from
    while (i < to) {
      val op = ops[i]
      if (op === dropLayer) {
        i++
        continue
      }
      if (op.opcode in RcOpcodes.CONTAINER_STARTS) {
        val end = findContainerEnd(ops, i, to)
        if (end >= 0) {
          flattenRange(ops, i, end + 1, childParentHeight, alphaScale, colors, out)
          i = end + 1
          continue
        }
      }
      val rewritten =
        when {
          heightFactor < 0.999f && op is RcHeightModifier && isLiteralHeight(op) ->
            scaleHeight(op, heightFactor)
          heightFactor < 0.999f &&
            op is RcHeightModifier &&
            op.type == FILL &&
            parentHeight != null -> scaleHeight(parentHeight, heightFactor)
          alphaScale < 0.999f && op is RcBackgroundModifier ->
            op.withScaledAlpha(alphaScale, colors)
          else -> op
        }
      out += rewritten
      i++
    }
  }

  private data class StaticLayer(
    val alpha: Float,
    val rotationX: Float,
    val scaleX: Float,
    val scaleY: Float,
  )

  private fun parseStaticLayer(modifier: RcGraphicsLayerModifier): StaticLayer? {
    var alpha = 1f
    var rotationX = 0f
    var scaleX = 1f
    var scaleY = 1f
    for (attribute in modifier.attributes) {
      when (attribute) {
        is RcGraphicsLayerAttribute.FloatValue -> {
          val word = attribute.value
          if (word.isNaNEncoded) return null
          when (attribute.index) {
            RcGraphicsLayerModifier.ALPHA -> alpha = word.value
            RcGraphicsLayerModifier.ROTATION_X -> rotationX = word.value
            RcGraphicsLayerModifier.SCALE_X -> scaleX = word.value
            RcGraphicsLayerModifier.SCALE_Y -> scaleY = word.value
            in LAYER_IRRELEVANT -> Unit
            else -> if (word.value != 0f) return null
          }
        }
        is RcGraphicsLayerAttribute.IntValue -> {
          if (
            attribute.index != RcGraphicsLayerModifier.COMPOSITING_STRATEGY ||
              attribute.value != RcGraphicsLayerModifier.COMPOSITING_STRATEGY_AUTO
          ) {
            return null
          }
        }
      }
    }
    return StaticLayer(alpha = alpha, rotationX = rotationX, scaleX = scaleX, scaleY = scaleY)
  }

  private fun findContainerEnd(ops: List<RcOperation>, start: Int, limit: Int): Int {
    var depth = 0
    for (i in start until limit) {
      val op = ops[i]
      if (op.opcode in RcOpcodes.CONTAINER_STARTS) depth++
      else if (op.isNoArg(RcOpcodes.CONTAINER_END)) {
        depth--
        if (depth == 0) return i
      }
    }
    return -1
  }

  private fun findDirectGraphicsLayer(
    ops: List<RcOperation>,
    from: Int,
    to: Int,
  ): RcGraphicsLayerModifier? {
    var depth = 0
    for (i in from until to) {
      val op = ops[i]
      if (depth == 0 && op is RcGraphicsLayerModifier) return op
      if (op.opcode in RcOpcodes.CONTAINER_STARTS) depth++
      else if (op.isNoArg(RcOpcodes.CONTAINER_END)) depth--
    }
    return null
  }

  private fun findDirectLiteralHeight(
    ops: List<RcOperation>,
    from: Int,
    to: Int,
  ): RcHeightModifier? {
    var depth = 0
    var found: RcHeightModifier? = null
    for (i in from until to) {
      val op = ops[i]
      if (depth == 0 && op is RcHeightModifier && isLiteralHeight(op)) found = op
      if (op.opcode in RcOpcodes.CONTAINER_STARTS) depth++
      else if (op.isNoArg(RcOpcodes.CONTAINER_END)) depth--
    }
    return found
  }

  private fun isLiteralHeight(op: RcHeightModifier): Boolean =
    (op.type == EXACT || op.type == EXACT_DP) && !op.value.isNaNEncoded

  private fun scaleHeight(op: RcHeightModifier, factor: Float): RcHeightModifier =
    RcHeightModifier(op.type, RcFloatWord.literal(op.value.value * factor))

  private fun canFlattenTranslucentSubtree(
    ops: List<RcOperation>,
    start: Int,
    end: Int,
    directLayer: RcGraphicsLayerModifier,
    colors: Map<Int, RcColorConstant>,
  ): Boolean {
    var alphaAbsorbingDraws = 0
    for (idx in start..end) {
      val candidate = ops[idx]
      if (candidate === directLayer) continue
      when (candidate) {
        is RcGraphicsLayerModifier -> return false
        is RcBackgroundModifier -> {
          val canAbsorb =
            if (!candidate.usesColorId) !candidate.alpha.isNaNEncoded
            else candidate.colorId in colors
          if (!canAbsorb) return false
          alphaAbsorbingDraws++
        }
        is RcImageLayout -> {
          if (candidate.alpha.isNaNEncoded) return false
          alphaAbsorbingDraws++
        }
        is RcBorderModifier,
        is RcTextLayout,
        is RcCoreText,
        is RcCanvasLayout,
        is RcCanvasContent,
        is RcDocLayout -> return false
        else -> if (candidate.opcode == RcOpcodes.CANVAS_OPERATIONS) return false
      }
      if (alphaAbsorbingDraws > 1) return false
    }
    return true
  }

  private fun RcOperation.withScaledImageAlpha(scale: Float): RcOperation =
    if (scale < 0.999f && this is RcImageLayout && !alpha.isNaNEncoded) {
      copy(alpha = RcFloatWord.literal((alpha.value * scale).coerceIn(0f, 1f)))
    } else this

  private fun RcBackgroundModifier.withScaledAlpha(
    scale: Float,
    colors: Map<Int, RcColorConstant>,
  ): RcBackgroundModifier {
    if (!usesColorId) {
      if (alpha.isNaNEncoded) return this
      return copy(alpha = RcFloatWord.literal((alpha.value * scale).coerceIn(0f, 1f)))
    }
    val argb = colors[colorId]?.argb ?: return this
    val a = (((argb ushr 24) and 0xFF) / 255f * scale).coerceIn(0f, 1f)
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    return copy(
      flags = flags and RcBackgroundModifier.COLOR_REFERENCE_FLAG.inv(),
      colorId = 0,
      red = RcFloatWord.literal(r),
      green = RcFloatWord.literal(g),
      blue = RcFloatWord.literal(b),
      alpha = RcFloatWord.literal(a),
    )
  }

  private fun RcGraphicsLayerModifier.isIdentity(): Boolean = attributes.all { attribute ->
    when (attribute) {
      is RcGraphicsLayerAttribute.FloatValue -> {
        val word = attribute.value
        if (attribute.index in LAYER_IRRELEVANT) true
        else if (word.isNaNEncoded) false
        else
          when (attribute.index) {
            RcGraphicsLayerModifier.SCALE_X,
            RcGraphicsLayerModifier.SCALE_Y,
            RcGraphicsLayerModifier.ALPHA -> word.value == 1f
            else -> word.value == 0f
          }
      }
      is RcGraphicsLayerAttribute.IntValue ->
        attribute.index == RcGraphicsLayerModifier.COMPOSITING_STRATEGY &&
          attribute.value == RcGraphicsLayerModifier.COMPOSITING_STRATEGY_AUTO
    }
  }

  /** What a layer's look doesn't depend on unless something else is set: its pivot and camera. */
  private val LAYER_IRRELEVANT =
    setOf(
      RcGraphicsLayerModifier.TRANSFORM_ORIGIN_X,
      RcGraphicsLayerModifier.TRANSFORM_ORIGIN_Y,
      RcGraphicsLayerModifier.CAMERA_DISTANCE,
    )

  /**
   * Whether a component with a graphics layer holds another that has one. The AndroidX and platform
   * players draw one layer at a time (`AndroidPaintContext` keeps a single render node): the inner
   * layer's end clears it, and the outer's end then fails, so the widget draws an error.
   */
  internal fun RcDocument.nestsGraphicsLayers(): Boolean {
    // Each open container (a component, its content, a modifier with actions), and whether it
    // has a layer: a layer modifier follows its component's start, before the content.
    val open = ArrayDeque<Boolean>()
    for (op in operations) {
      when {
        op is RcGraphicsLayerModifier -> {
          if (open.isEmpty()) continue
          if (open.dropLast(1).any { it }) return true
          open[open.lastIndex] = true
        }
        op.opcode in RcOpcodes.CONTAINER_STARTS -> open.addLast(false)
        op.isNoArg(RcOpcodes.CONTAINER_END) -> open.removeLastOrNull()
      }
    }
    return false
  }

  private fun RcOperation.isNoArg(opcode: Int): Boolean = this is RcNoArg && this.opcode == opcode

  /** `DimensionModifierOperation.Type`: pixels, fill-parent, and dp. */
  private const val EXACT = 0
  private const val FILL = 1
  private const val EXACT_DP = 6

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
