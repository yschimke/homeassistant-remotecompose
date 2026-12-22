package ee.schimke.ha.rc

import ee.schimke.composeai.rcplayer.protocol.RcCanvasLayout
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcColorExpression
import ee.schimke.composeai.rcplayer.protocol.RcComponentValue
import ee.schimke.composeai.rcplayer.protocol.RcDimensionType
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDraw3
import ee.schimke.composeai.rcplayer.protocol.RcDraw4
import ee.schimke.composeai.rcplayer.protocol.RcFloatConstant
import ee.schimke.composeai.rcplayer.protocol.RcFloatExpression
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerAttribute
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
import ee.schimke.composeai.rcplayer.protocol.RcHeightModifier
import ee.schimke.composeai.rcplayer.protocol.RcIntegerConstant
import ee.schimke.composeai.rcplayer.protocol.RcIntegerExpression
import ee.schimke.composeai.rcplayer.protocol.RcLayoutContent
import ee.schimke.composeai.rcplayer.protocol.RcNoArg
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcOperation
import ee.schimke.composeai.rcplayer.protocol.RcPaddingModifier
import ee.schimke.composeai.rcplayer.protocol.RcPaintData
import ee.schimke.composeai.rcplayer.protocol.RcSystemVariables
import ee.schimke.composeai.rcplayer.protocol.RcTouchExpression
import ee.schimke.composeai.rcplayer.protocol.RcTransform2
import ee.schimke.composeai.rcplayer.protocol.RcValueFloatChangeAction
import ee.schimke.composeai.rcplayer.protocol.RcValueFloatExpressionChangeAction
import ee.schimke.composeai.rcplayer.protocol.RcValueIntegerChangeAction
import ee.schimke.composeai.rcplayer.protocol.RcValueIntegerExpressionChangeAction
import ee.schimke.composeai.rcplayer.protocol.RcWidthModifier
import ee.schimke.composeai.rcplayer.runtime.RcFloatExpressionEvaluator
import kotlin.math.PI
import kotlin.math.cos

/**
 * This document with each padding, exact size and graphics layer attribute that reads a value which
 * can't change any more given that value as a literal. A launcher widget's values are written in
 * before it is sent, so what a design works out from them (where a button goes, how far a door
 * tilts) is known here; Android 16's launcher takes only literals for a padding, and
 * [withLayersDrawnInCanvas] needs a layer's numbers. [density] is the display's, once the document
 * is made for one (a padding of 1 dp reads it alone).
 */
internal fun RcDocument.withConstantsWrittenIn(density: Float? = null): RcDocument {
  val display = density?.let { mapOf(RcSystemVariables.DENSITY to it) }.orEmpty()
  val constants = constantFloats(operations, display)
  fun written(word: RcFloatWord): RcFloatWord =
    word.referencedId?.let { constants[it] }?.let { RcFloatWord.literal(it) } ?: word
  return copy(
    operations =
      operations.map { op ->
        when (op) {
          is RcPaddingModifier ->
            RcPaddingModifier(
              written(op.left),
              written(op.top),
              written(op.right),
              written(op.bottom),
            )
          is RcWidthModifier -> RcWidthModifier(op.type, written(op.value))
          is RcHeightModifier -> RcHeightModifier(op.type, written(op.value))
          is RcGraphicsLayerModifier ->
            RcGraphicsLayerModifier(
              op.attributes.map {
                if (it is RcGraphicsLayerAttribute.FloatValue) it.copy(value = written(it.value))
                else it
              },
            )
          else -> op
        }
      },
  )
}

/**
 * This document with the graphics layers of its scene drawn by the scene's own canvases instead:
 * the launcher's player leaves out a component that has a layer, so a garage door drawn in one
 * vanished and the open doorway behind it showed, whatever the door did.
 *
 * Only a layer over canvases that fill the [widthPx] × [heightPx] cell, as a design that lays
 * itself out for its cell draws them, and only one whose numbers are all literals
 * ([withConstantsWrittenIn]). Its scale, turn and move become canvas transforms about its pivot,
 * and its alpha the alpha of each paint. A tilt (`rotationX`, `rotationY`) foreshortens the drawing
 * without its perspective. Any other layer is left as it is.
 */
internal fun RcDocument.withLayersDrawnInCanvas(widthPx: Float, heightPx: Float): RcDocument {
  if (operations.none { it is RcGraphicsLayerModifier }) return this
  val opaque = opaqueColors(operations)
  val out = ArrayList<RcOperation>(operations.size)
  var i = 0
  while (i < operations.size) {
    val end = if (operations[i].isComponentStart()) containerEnd(operations, i) else null
    val drawn = end?.let { drawnInCanvas(operations.subList(i, it + 1), widthPx, heightPx, opaque) }
    if (drawn != null) {
      out += drawn
      i = end + 1
    } else {
      out += operations[i++]
    }
  }
  return copy(operations = out)
}

/** [component] (its start to its end) with its layer in its canvases, or null when it can't be. */
private fun drawnInCanvas(
  component: List<RcOperation>,
  widthPx: Float,
  heightPx: Float,
  opaque: Set<Int>,
): List<RcOperation>? {
  val content = component.indexOfFirst { it is RcLayoutContent }
  if (content < 0) return null
  val modifiers = component.subList(1, content)
  val layer =
    modifiers.filterIsInstance<RcGraphicsLayerModifier>().singleOrNull()?.let(::literalLayer)
      ?: return null
  // Anything else on the box (a background, a tap, a clip) would need the layer's turn too.
  if (!modifiers.all { it is RcGraphicsLayerModifier || it.fillsOrMeasures() }) return null

  val out = ArrayList<RcOperation>(component.size + 6)
  out += component.first()
  out += modifiers.filterNot { it is RcGraphicsLayerModifier }
  out += component[content]
  val contentEnd = containerEnd(component, content) ?: return null
  var i = content + 1
  while (i < contentEnd) {
    val op = component[i]
    if (op !is RcCanvasLayout) {
      if (!op.isValue()) return null
      out += op
      i++
      continue
    }
    val end = containerEnd(component, i) ?: return null
    val body = (i + 1 until end).firstOrNull { component[it] is RcLayoutContent } ?: return null
    if (!component.subList(i + 1, body).all { it.fillsOrMeasures() }) return null
    val bodyEnd = containerEnd(component, body) ?: return null
    val draws =
      component.subList(body + 1, bodyEnd).map {
        if (it is RcPaintData) it.faded(layer.alpha, opaque) ?: return null else it
      }
    out += component.subList(i, body + 1)
    out += RcNoArg(RcOpcodes.MATRIX_SAVE)
    out += layer.transforms(widthPx, heightPx)
    out += draws
    out += RcNoArg(RcOpcodes.MATRIX_RESTORE)
    out += component.subList(bodyEnd, end + 1)
    i = end + 1
  }
  out += component.subList(contentEnd, component.size)
  return out
}

private class LiteralLayer(
  val scaleX: Float,
  val scaleY: Float,
  val rotationZ: Float,
  val translationX: Float,
  val translationY: Float,
  val pivotX: Float,
  val pivotY: Float,
  val alpha: Float,
) {
  /** Moved, then turned, then scaled about the pivot, as a graphics layer draws. */
  fun transforms(widthPx: Float, heightPx: Float): List<RcOperation> = buildList {
    val x = RcFloatWord.literal(pivotX * widthPx)
    val y = RcFloatWord.literal(pivotY * heightPx)
    if (translationX != 0f || translationY != 0f) {
      add(
        RcTransform2(
          RcOpcodes.MATRIX_TRANSLATE,
          RcFloatWord.literal(translationX),
          RcFloatWord.literal(translationY),
        ),
      )
    }
    if (rotationZ != 0f) {
      add(RcDraw3(RcOpcodes.MATRIX_ROTATE, RcFloatWord.literal(rotationZ), x, y))
    }
    add(
      RcDraw4(
        RcOpcodes.MATRIX_SCALE,
        RcFloatWord.literal(scaleX),
        RcFloatWord.literal(scaleY),
        x,
        y,
      ),
    )
  }
}

/** [modifier]'s numbers, or null when one isn't a literal or it does what a canvas can't. */
private fun literalLayer(modifier: RcGraphicsLayerModifier): LiteralLayer? {
  val values = HashMap<Int, Float>()
  for (attribute in modifier.attributes) {
    when (attribute) {
      is RcGraphicsLayerAttribute.FloatValue -> {
        if (attribute.value.isNaNEncoded) return null
        values[attribute.index] = attribute.value.value
      }
      is RcGraphicsLayerAttribute.IntValue ->
        // Rectangle, automatic compositing: 0 is each one's default.
        if (attribute.value != 0 && attribute.index in SHAPING) return null
    }
  }
  if (SHAPING.any { (values[it] ?: 0f) != 0f }) return null
  fun of(index: Int, default: Float) = values[index] ?: default
  fun foreshortened(degrees: Float) = cos(degrees * PI / 180.0).toFloat().coerceAtLeast(0f)
  return LiteralLayer(
    scaleX =
      of(RcGraphicsLayerModifier.SCALE_X, 1f) *
        foreshortened(of(RcGraphicsLayerModifier.ROTATION_Y, 0f)),
    scaleY =
      of(RcGraphicsLayerModifier.SCALE_Y, 1f) *
        foreshortened(of(RcGraphicsLayerModifier.ROTATION_X, 0f)),
    rotationZ = of(RcGraphicsLayerModifier.ROTATION_Z, 0f),
    translationX = of(RcGraphicsLayerModifier.TRANSLATION_X, 0f),
    translationY = of(RcGraphicsLayerModifier.TRANSLATION_Y, 0f),
    pivotX = of(RcGraphicsLayerModifier.TRANSFORM_ORIGIN_X, 0.5f),
    pivotY = of(RcGraphicsLayerModifier.TRANSFORM_ORIGIN_Y, 0.5f),
    alpha = of(RcGraphicsLayerModifier.ALPHA, 1f).coerceIn(0f, 1f),
  )
}

/** Layer attributes a canvas transform and a paint's alpha can't stand in for. */
private val SHAPING =
  setOf(
    RcGraphicsLayerModifier.SHADOW_ELEVATION,
    RcGraphicsLayerModifier.COMPOSITING_STRATEGY,
    RcGraphicsLayerModifier.HAS_BLUR,
    RcGraphicsLayerModifier.BLUR_RADIUS_X,
    RcGraphicsLayerModifier.BLUR_RADIUS_Y,
    RcGraphicsLayerModifier.SHAPE,
    RcGraphicsLayerModifier.SHAPE_RADIUS,
  )

/**
 * This paint at [alpha] of its own, or null when its colour's alpha isn't known here. A paint's
 * alpha replaces its colour's, so it is written after the colour, theirs multiplied.
 */
private fun RcPaintData.faded(alpha: Float, opaque: Set<Int>): RcPaintData? {
  if (alpha >= 1f) return this
  var own = 1f
  var i = 0
  while (i < words.size) {
    val command = words[i++]
    when (command and 0xffff) {
      PAINT_COLOR -> own = (words.getOrNull(i++) ?: return null).ushr(24) / 255f
      PAINT_COLOR_ID -> {
        if ((words.getOrNull(i++) ?: return null) !in opaque) return null
        own = 1f
      }
      PAINT_ALPHA -> {
        val word = RcFloatWord(words.getOrNull(i++) ?: return null)
        if (word.isNaNEncoded) return null
        own = word.value
      }
      PAINT_TEXT_SIZE,
      PAINT_STROKE_WIDTH,
      PAINT_STROKE_MITER,
      PAINT_SHADER,
      PAINT_TYPEFACE -> i++
      PAINT_FONT_AXIS -> i += (command ushr 16) * 2
      PAINT_STROKE_CAP,
      PAINT_STYLE,
      PAINT_FILTER_QUALITY,
      PAINT_ANTI_ALIAS,
      PAINT_STROKE_JOIN,
      PAINT_FILTER_BITMAP,
      PAINT_BLEND_MODE,
      PAINT_CLEAR_COLOR_FILTER -> Unit
      // A gradient, a texture, a colour filter: not a scene's.
      else -> return null
    }
  }
  return RcPaintData(words + PAINT_ALPHA + RcFloatWord.literal(own * alpha).bits)
}

/** Colour ids that are always opaque: a constant, or a blend of two opaque colours. */
private fun opaqueColors(operations: List<RcOperation>): Set<Int> {
  fun Int.isOpaque() = this ushr 24 == 0xff
  val opaque = HashSet<Int>()
  val not = HashSet<Int>()
  for (op in operations) {
    when (op) {
      is RcColorConstant -> (if (op.argb.isOpaque()) opaque else not) += op.id
      is RcColorExpression -> {
        val blends = op.mode == RcColorExpression.COLOR_COLOR_INTERPOLATE
        (if (blends && op.first.isOpaque() && op.second.isOpaque()) opaque else not) += op.outId
      }
      else -> Unit
    }
  }
  return opaque - not
}

/**
 * What each float id is, for those nothing can change once the document is sent: written once, as a
 * constant or by an expression over others here, with no animation, clock or random number in it.
 */
private fun constantFloats(
  operations: List<RcOperation>,
  known: Map<Int, Float>,
): Map<Int, Float> {
  val writes = HashMap<Int, Int>()
  fun wrote(id: Int, times: Int = 1) {
    writes[id] = (writes[id] ?: 0) + times
  }
  for (op in operations) {
    when (op) {
      is RcFloatConstant -> wrote(op.id)
      is RcFloatExpression -> wrote(op.id)
      is RcIntegerConstant -> wrote(op.id)
      is RcIntegerExpression -> wrote(op.outId)
      is RcComponentValue -> wrote(op.valueId)
      // Changed as it plays, by a finger or a tap: never constant.
      is RcTouchExpression -> wrote(op.id, 2)
      is RcValueIntegerChangeAction -> wrote(op.targetValueId, 2)
      is RcValueFloatChangeAction -> wrote(op.targetValueId, 2)
      is RcValueIntegerExpressionChangeAction -> wrote(op.targetValueId.toInt(), 2)
      is RcValueFloatExpressionChangeAction -> wrote(op.targetValueId, 2)
      else -> Unit
    }
  }
  val constants = HashMap(known)
  val evaluator = RcFloatExpressionEvaluator()
  for (op in operations) {
    when (op) {
      is RcFloatConstant ->
        if (writes[op.id] == 1 && !op.value.isNaNEncoded) constants[op.id] = op.value.value
      is RcIntegerConstant -> if (writes[op.id] == 1) constants[op.id] = op.value.toFloat()
      is RcFloatExpression -> {
        if (writes[op.id] != 1 || op.animation != null) continue
        if (!op.expression.all { it.isConstantIn(constants) }) continue
        val value = runCatching {
          evaluator.evaluate(op.expression) { word ->
            word.referencedId?.let { constants[it] } ?: word.value
          }
        }
          .getOrNull()
        if (value != null && value.isFinite()) constants[op.id] = value
      }
      else -> Unit
    }
  }
  return constants
}

/** Whether a word of an expression is a literal, a repeatable operator or one of [constants]. */
private fun RcFloatWord.isConstantIn(constants: Map<Int, Float>): Boolean {
  if (!isNaNEncoded) return true
  val operator = (bits and 0x7fffff) - OPERATORS
  if (operator in 1..LAST_OPERATOR) return operator !in CHANGING_OPERATORS
  return referencedId in constants
}

private fun containerEnd(operations: List<RcOperation>, start: Int): Int? {
  var depth = 0
  for (i in start until operations.size) {
    val op = operations[i]
    if (op.opcode in RcOpcodes.CONTAINER_STARTS) depth++
    else if (op is RcNoArg && op.opcode == RcOpcodes.CONTAINER_END && --depth == 0) return i
  }
  return null
}

private fun RcOperation.isComponentStart(): Boolean =
  opcode in RcOpcodes.CONTAINER_STARTS && this !is RcLayoutContent && this !is RcNoArg

private fun RcOperation.fillsOrMeasures(): Boolean =
  when (this) {
    is RcWidthModifier -> type == RcDimensionType.FILL
    is RcHeightModifier -> type == RcDimensionType.FILL
    else -> isValue()
  }

/** Operations that only work a value out. */
private fun RcOperation.isValue(): Boolean =
  this is RcFloatConstant ||
    this is RcFloatExpression ||
    this is RcIntegerConstant ||
    this is RcIntegerExpression ||
    this is RcColorConstant ||
    this is RcColorExpression ||
    this is RcComponentValue

/** `Rc.FloatExpression`: operators are NaN payloads from here. */
private const val OPERATORS = 0x310_000
private const val LAST_OPERATOR = 79

/** Random numbers (39, 40, 42), and registers, commands and loop variables (56 to 72). */
private val CHANGING_OPERATORS = setOf(39, 40, 42) + (56..72)

/** `PaintBundle`'s command tags. */
private const val PAINT_TEXT_SIZE = 1
private const val PAINT_COLOR = 4
private const val PAINT_STROKE_WIDTH = 5
private const val PAINT_STROKE_MITER = 6
private const val PAINT_STROKE_CAP = 7
private const val PAINT_STYLE = 8
private const val PAINT_SHADER = 9
private const val PAINT_FILTER_QUALITY = 10
private const val PAINT_ALPHA = 12
private const val PAINT_ANTI_ALIAS = 14
private const val PAINT_STROKE_JOIN = 15
private const val PAINT_TYPEFACE = 16
private const val PAINT_FILTER_BITMAP = 17
private const val PAINT_BLEND_MODE = 18
private const val PAINT_COLOR_ID = 19
private const val PAINT_CLEAR_COLOR_FILTER = 21
private const val PAINT_FONT_AXIS = 23
