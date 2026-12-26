@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import ee.schimke.composeai.rccreation.compose.capture.toRemoteImageVector
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteDrawScope
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.border
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxHeight
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.path.RemotePath
import ee.schimke.composeai.rccreation.compose.shapes.RemoteCircleShape
import ee.schimke.composeai.rccreation.compose.shapes.RemoteRoundedCornerShape
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteStrokeCap
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.selectIfLt
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.compose.text.RemoteTextOverflow
import ee.schimke.composeai.rccreation.foundation.icon.RemoteBasicIcon
import kotlin.math.hypot

/**
 * A drawing with live things placed on it, such as a floor plan: [shapes] on a canvas [width] by
 * [height] units, scaled to the card's live width.
 */
data class HaSceneData(
  val title: String?,
  val width: Float,
  val height: Float,
  val shapes: List<HaSceneShape>,
)

data class HaScenePoint(val x: Float, val y: Float)

sealed interface HaSceneShape {
  data class Polygon(
    val points: List<HaScenePoint>,
    val fill: HaSceneColor?,
    val stroke: HaSceneColor?,
    val strokeWidth: Float,
  ) : HaSceneShape

  /** A line cut square at its ends, or [extended] past them by half its width. */
  data class Line(
    val from: HaScenePoint,
    val to: HaScenePoint,
    val width: Float,
    val extended: Boolean,
    val color: HaSceneColor,
  ) : HaSceneShape

  /** A bar as full as [entityId]'s reading is between [min] and [max], over its [track]. */
  data class Bar(
    val from: HaScenePoint,
    val to: HaScenePoint,
    val width: Float,
    val entityId: String,
    val min: Float,
    val max: Float,
    val color: HaSceneColor,
    val track: HaSceneColor?,
  ) : HaSceneShape

  /** [text] at [at], over the live state of each of [entityIds]. */
  data class Label(
    val at: HaScenePoint,
    val maxWidth: Float,
    val text: String?,
    val entityIds: List<String>,
    val color: HaSceneColor,
    val align: HaSceneAlign = HaSceneAlign.Center,
    val large: Boolean = false,
  ) : HaSceneShape {
    /** The middle of the room it has. */
    internal val middle: HaScenePoint
      get() =
        when (align) {
          HaSceneAlign.Start -> at.copy(x = at.x + maxWidth / 2)
          HaSceneAlign.Center -> at
          HaSceneAlign.End -> at.copy(x = at.x - maxWidth / 2)
        }
  }

  /** An entity's or a plain thing's place: its [icon], or its state as text if [showsState]. */
  data class Marker(
    val at: HaScenePoint,
    val icon: ImageVector,
    val name: String?,
    val entityId: String?,
    val showsState: Boolean,
    val on: HaSceneColor,
    val off: HaSceneColor,
    val tapAction: HaAction,
  ) : HaSceneShape
}

sealed interface HaSceneColor {
  data class Role(val role: HaSceneRole, val alpha: Float = 1f) : HaSceneColor

  data class Fixed(val color: Color) : HaSceneColor

  data class ByState(val entityId: String, val on: HaSceneColor, val off: HaSceneColor) :
    HaSceneColor

  /** [below] while [entityId]'s reading is under [limit], else [otherwise]. */
  data class ByReading(
    val entityId: String,
    val limit: Float,
    val below: HaSceneColor,
    val otherwise: HaSceneColor,
  ) : HaSceneColor
}

/** Which part of a label is at its point, across. */
enum class HaSceneAlign(internal val horizontal: RemoteAlignment.Horizontal) {
  Start(RemoteAlignment.Start),
  Center(RemoteAlignment.CenterHorizontally),
  End(RemoteAlignment.End),
}

enum class HaSceneRole {
  Surface,
  Text,
  Muted,
  Line,
  Accent,
  Active,
  Alert,
}

/**
 * [data] as a card, its shapes painted in order. Outlines and lines are a canvas in the scene's own
 * units under a scale to the live width, so their coordinates stay plain numbers. Labels and
 * markers are laid out over it ([Placed]) at a fixed dp size, so they are as readable on a narrow
 * card as on a wide one, and each is there for a screen reader and for a tap.
 */
@Composable
@RemoteComposable
fun RemoteHaScene(data: HaSceneData, modifier: RemoteModifier = RemoteModifier) {
  val theme = haTheme()
  val markers = data.shapes.filterIsInstance<HaSceneShape.Marker>()
  val targets = markerTargets(markers.map { it.at }, data.width)
  val markerDp = markerSize(targets)
  val palette = ScenePalette(theme)
  RemoteColumn(
    modifier =
      modifier
        .fillMaxWidth()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(HaSpace.M.rdp),
  ) {
    if (data.title != null) {
      RemoteText(
        text = cardTitle(data.title),
        color = theme.primaryText,
        fontSize = HaType.Title,
        fontWeight = RemoteFontWeight.Medium,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
        modifier = RemoteModifier.padding(bottom = HaSpace.S.rdp),
      )
    }
    RemoteAspectRatioBox(data.width / data.height) {
      RemoteBox(modifier = RemoteModifier.fillMaxSize()) {
        var markersBefore = 0
        sceneRuns(data.shapes).forEach { run ->
          when (run.first()) {
            is HaSceneShape.Polygon,
            is HaSceneShape.Bar,
            is HaSceneShape.Line -> SceneCanvas(data, run, palette)
            is HaSceneShape.Marker -> {
              val first = markersBefore
              markersBefore += run.size
              Quadrants(data, run.indices.map { markers[first + it].at }) { i, box ->
                Placed(data, markers[first + i].at, box) {
                  SceneMarker(markers[first + i], palette, markerDp, targets[first + i])
                }
              }
            }
            is HaSceneShape.Label -> {
              val labels = run.filterIsInstance<HaSceneShape.Label>()
              Quadrants(data, labels.map { it.middle }) { i, box ->
                Placed(data, labels[i].middle, box) { shareOfBox ->
                  SceneLabel(labels[i], palette, shareOfBox)
                }
              }
            }
          }
        }
      }
    }
  }
}

/**
 * [shapes] in their order, split wherever the kind of thing that draws them changes: outlines and
 * lines share a canvas, so a scene that draws them all first needs only one.
 */
private fun sceneRuns(shapes: List<HaSceneShape>): List<List<HaSceneShape>> {
  fun kind(shape: HaSceneShape) =
    when (shape) {
      is HaSceneShape.Polygon,
      is HaSceneShape.Bar,
      is HaSceneShape.Line -> 0
      is HaSceneShape.Marker -> 1
      is HaSceneShape.Label -> 2
    }
  val runs = ArrayList<MutableList<HaSceneShape>>()
  for (shape in shapes) {
    val run = runs.lastOrNull()
    if (run != null && kind(run.first()) == kind(shape)) run += shape
    else runs += mutableListOf(shape)
  }
  return runs
}

@Composable
@RemoteComposable
private fun SceneCanvas(data: HaSceneData, shapes: List<HaSceneShape>, palette: ScenePalette) {
  val inks = shapes.map { palette.inks(it) }
  RemoteCanvas(modifier = RemoteModifier.fillMaxSize()) {
    val origin = RemoteOffset(0f.rf, 0f.rf)
    scale(width / data.width.rf, origin) {
      shapes.forEachIndexed { i, shape -> drawShape(shape, inks[i]) }
    }
  }
}

/**
 * A shape's fill or line colour, its outline's or track's, and how full a bar is: read while
 * composing, drawn with after.
 */
private class SceneInks(
  val main: RemoteColor?,
  val stroke: RemoteColor?,
  val filled: RemoteFloat? = null,
)

private class ScenePalette(private val theme: RemoteHaTheme) {
  @Composable
  fun inks(shape: HaSceneShape): SceneInks =
    when (shape) {
      is HaSceneShape.Polygon ->
        SceneInks(shape.fill?.let { color(it) }, shape.stroke?.let { color(it) })
      is HaSceneShape.Line -> SceneInks(color(shape.color), null)
      is HaSceneShape.Bar ->
        SceneInks(
          color(shape.color),
          shape.track?.let { color(it) },
          animateRemoteFloat(
            normalizedFraction(reading(shape.entityId, shape.min), shape.min.rf, shape.max.rf),
            haMotion().spatial,
          ),
        )
      is HaSceneShape.Label -> SceneInks(color(shape.color), null)
      is HaSceneShape.Marker -> SceneInks(color(shape.on), color(shape.off))
    }

  @Composable
  fun color(color: HaSceneColor): RemoteColor =
    when (color) {
      is HaSceneColor.Fixed -> color.color.rc
      is HaSceneColor.Role ->
        role(color.role).let {
          if (color.alpha == 1f) it else it.copy(alpha = it.alpha * color.alpha.rf)
        }
      is HaSceneColor.ByState -> {
        val on = color(color.on)
        val off = color(color.off)
        LiveValues.isOn(color.entityId, false)?.select(on, off) ?: off
      }
      is HaSceneColor.ByReading -> {
        val limit = color.limit.rf
        val under = selectIfLt(reading(color.entityId, color.limit), limit, 1f.rf, 0f.rf)
        under.isEqualTo(1f.rf).select(color(color.below), color(color.otherwise))
      }
    }

  /** [entityId]'s reading, or [missing] while it has none. */
  private fun reading(entityId: String, missing: Float): RemoteFloat =
    LiveValues.numericState(entityId, missing).let {
      LiveValues.isAvailable(entityId, true)?.select(it, missing.rf) ?: it
    }

  @Composable
  private fun role(role: HaSceneRole): RemoteColor =
    when (role) {
      HaSceneRole.Surface -> theme.cardBackground
      HaSceneRole.Text -> theme.primaryText
      HaSceneRole.Muted -> theme.secondaryText
      HaSceneRole.Line -> theme.divider
      HaSceneRole.Accent -> theme.placeholderAccent
      HaSceneRole.Active -> haInk(ActiveColor.rc)
      HaSceneRole.Alert -> haInk(AlertColor)
    }
}

private fun RemoteDrawScope.drawShape(shape: HaSceneShape, inks: SceneInks) {
  when (shape) {
    is HaSceneShape.Polygon -> {
      val path =
        RemotePath().apply {
          shape.points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
          close()
        }
      inks.main?.let { drawPath(path, fillPaint(it)) }
      inks.stroke?.let { drawPath(path, strokePaint(shape.strokeWidth, it)) }
    }
    is HaSceneShape.Line ->
      drawLine(
        strokePaint(shape.width, inks.main!!, round = false).apply {
          if (shape.extended) strokeCap = RemoteStrokeCap.Square
        },
        RemoteOffset(shape.from.x.rf, shape.from.y.rf),
        RemoteOffset(shape.to.x.rf, shape.to.y.rf),
      )
    is HaSceneShape.Bar -> {
      val (from, to) = shape
      val start = RemoteOffset(from.x.rf, from.y.rf)
      inks.stroke?.let {
        drawLine(
          strokePaint(shape.width, it, round = false),
          start,
          RemoteOffset(to.x.rf, to.y.rf),
        )
      }
      val filled = inks.filled!!
      drawLine(
        strokePaint(shape.width, inks.main!!, round = false),
        start,
        RemoteOffset(
          from.x.rf + filled * (to.x - from.x).rf,
          from.y.rf + filled * (to.y - from.y).rf,
        ),
      )
    }
    is HaSceneShape.Label,
    is HaSceneShape.Marker -> Unit
  }
}

/**
 * The corner of the scene a point is nearest to. RemoteCompose has no offset by a share of the
 * parent, but it has sizes that are one: a box from a corner to twice a point's distance from it
 * has that point as its centre, at any width.
 */
private enum class SceneCorner(
  val alignment: RemoteAlignment,
  val end: Boolean,
  val bottom: Boolean,
) {
  TopStart(RemoteAlignment.TopStart, false, false),
  TopEnd(RemoteAlignment.TopEnd, true, false),
  BottomStart(RemoteAlignment.BottomStart, false, true),
  BottomEnd(RemoteAlignment.BottomEnd, true, true),
}

/** Composes each of [points] in a box that aligns it to its [SceneCorner]. */
@Composable
@RemoteComposable
private fun Quadrants(
  data: HaSceneData,
  points: List<HaScenePoint>,
  content: @Composable @RemoteComposable (index: Int, corner: SceneCorner) -> Unit,
) {
  val byCorner =
    points.indices.groupBy { i ->
      val end = points[i].x > data.width / 2
      val bottom = points[i].y > data.height / 2
      SceneCorner.entries.first { it.end == end && it.bottom == bottom }
    }
  byCorner.forEach { (corner, indices) ->
    RemoteBox(modifier = RemoteModifier.fillMaxSize(), contentAlignment = corner.alignment) {
      indices.forEach { content(it, corner) }
    }
  }
}

/** Centres [content] on [at]; it is given how much of the scene's width it has to itself. */
@Composable
@RemoteComposable
private fun Placed(
  data: HaSceneData,
  at: HaScenePoint,
  corner: SceneCorner,
  content: @Composable @RemoteComposable (share: Float) -> Unit,
) {
  val x = (at.x / data.width).let { if (corner.end) 1f - it else it }.coerceIn(MinShare, 0.5f)
  val y = (at.y / data.height).let { if (corner.bottom) 1f - it else it }.coerceIn(MinShare, 0.5f)
  RemoteBox(
    modifier = RemoteModifier.fillMaxWidth(2 * x).fillMaxHeight(2 * y),
    contentAlignment = RemoteAlignment.Center,
  ) {
    content(2 * x * data.width)
  }
}

@Composable
@RemoteComposable
private fun SceneLabel(label: HaSceneShape.Label, palette: ScenePalette, available: Float) {
  val color = palette.color(label.color)
  RemoteColumn(
    modifier = RemoteModifier.fillMaxWidth((label.maxWidth / available).coerceIn(MinShare, 1f)),
    horizontalAlignment = label.align.horizontal,
  ) {
    // Over whatever the text crosses: a wall, a marker.
    val backing = palette.color(HaSceneColor.Role(HaSceneRole.Surface, LabelBackingAlpha))
    val lines =
      listOfNotNull(label.text?.rs) + label.entityIds.map { LiveValues.state(it, NoReading) }
    lines.forEachIndexed { i, line ->
      RemoteText(
        text = line,
        color = color,
        fontSize = if (label.large) HaType.Body else HaType.Micro,
        fontWeight =
          if (i == 0 && label.text != null) RemoteFontWeight.Medium else RemoteFontWeight.Normal,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
        modifier = RemoteModifier.background(backing).padding(horizontal = 2.rdp),
      )
    }
  }
}

@Composable
@RemoteComposable
private fun SceneMarker(
  marker: HaSceneShape.Marker,
  palette: ScenePalette,
  sizeDp: Int,
  targetDp: Int,
) {
  val theme = haTheme()
  val isOn = LiveValues.isOn(marker.entityId, false)
  val off = palette.color(marker.off)
  val on = palette.color(marker.on)
  val label = marker.name ?: UnnamedMarker
  val tap =
    marker.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it, label.rs) }
      ?: RemoteModifier
  // Unavailable things fade, as they do on every other card.
  val available = LiveValues.isAvailable(marker.entityId, true)
  fun live(color: RemoteColor): RemoteColor =
    available?.select(
      color,
      color.copy(alpha = color.alpha * UnavailableContentAlpha.rf),
    ) ?: color
  if (marker.showsState) {
    RemoteBox(
      modifier =
        tap
          .clip(RemoteRoundedCornerShape((sizeDp / 2).rdp))
          .background(theme.cardBackground)
          .border(1.rdp, theme.divider, RemoteRoundedCornerShape((sizeDp / 2).rdp))
          .padding(horizontal = 5.rdp, vertical = 1.rdp),
      contentAlignment = RemoteAlignment.Center,
    ) {
      RemoteText(
        text = LiveValues.state(marker.entityId, NoReading),
        color = live(theme.primaryText),
        fontSize = HaType.Micro,
        style = haTextStyle(),
        maxLines = 1,
      )
    }
    return
  }
  RemoteBox(
    modifier = tap.size(targetDp.rdp),
    contentAlignment = RemoteAlignment.Center,
  ) {
    RemoteBox(
      modifier =
        RemoteModifier.size(sizeDp.rdp)
          .clip(RemoteCircleShape)
          .background(isOn?.select(on, theme.cardBackground) ?: theme.cardBackground)
          .border(1.rdp, live(isOn?.select(on, off) ?: off), RemoteCircleShape),
      contentAlignment = RemoteAlignment.Center,
    ) {
      RemoteBasicIcon(
        imageVector = marker.icon.toRemoteImageVector(),
        contentDescription = label.rs.takeIf { tap === RemoteModifier },
        modifier = RemoteModifier.size((sizeDp * 2 / 3).rdp),
        tint = live(isOn?.select(OnActive.rc, off) ?: off),
      )
    }
  }
}

/**
 * How large each marker's tap target can be, in dp, on a phone-wide card without covering its
 * nearest neighbour's: a plan's devices sit closer together than [MinTouchTargetDp] allows.
 */
private fun markerTargets(at: List<HaScenePoint>, width: Float): List<Int> = at.mapIndexed { i, a ->
  val nearest =
    at.filterIndexed { j, _ -> j != i }.minOfOrNull { b -> hypot(a.x - b.x, a.y - b.y) } ?: width
  (nearest / width * PhoneCardDp).toInt().coerceIn(MarkerMinDp, MinTouchTargetDp)
}

/** One size for every marker, so that most of them clear their neighbours. */
private fun markerSize(targets: List<Int>): Int =
  if (targets.isEmpty()) MarkerMaxDp
  else targets.sorted()[targets.size / 4].coerceIn(MarkerMinDp, MarkerMaxDp)

private const val PhoneCardDp = 344f
private const val MarkerMinDp = 16
private const val MarkerMaxDp = 26
private const val LabelBackingAlpha = 0.6f
private const val MinShare = 0.01f
private const val NoReading = "—"
private const val UnnamedMarker = "Device"
private val ActiveColor = Color(0xFFFFBE3E)
private val AlertColor = Color(0xFFE53935)
private val OnActive = Color(0xFF1C1B1F)
