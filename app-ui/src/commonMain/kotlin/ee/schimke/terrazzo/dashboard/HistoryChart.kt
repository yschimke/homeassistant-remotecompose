package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.historyAttributesOf
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * How a history chart draws: a smooth or [stepped] trace, with or without an area [fill], a [glow]
 * under the line (Nixie's filament), a dot at the latest value, dashed gridlines; and a state
 * timeline as one bar or as lit [cells] (a segment LCD, an LED strip), with [segmentGap] between
 * runs and corners of [cornerFraction] of the bar height.
 */
@Immutable
data class HistoryChartStyle(
  val stepped: Boolean = false,
  val fill: Boolean = true,
  val lineWidth: Dp = 2.dp,
  val glow: Boolean = false,
  val endDot: Boolean = true,
  val dashedGrid: Boolean = false,
  val cells: Boolean = false,
  val segmentGap: Dp = 0.dp,
  val cornerFraction: Float = 0.25f,
) {
  companion object {
    val Default = HistoryChartStyle()
  }
}

/**
 * How the charts on a screen draw: their [style], the [panel] they sit on (it rings a line's last
 * dot), and a [caption] as the card style sets one.
 */
@Immutable
data class HistoryChartLook(
  val style: HistoryChartStyle,
  val panel: Color,
  val caption: (String) -> String = { it },
)

/** The look of a screen skinned in a card style; null draws in the app theme's. */
val LocalHistoryChartLook = staticCompositionLocalOf<HistoryChartLook?> { null }

@Composable
fun currentHistoryChartLook(): HistoryChartLook =
  LocalHistoryChartLook.current
    ?: HistoryChartLook(
      HistoryChartStyle.Default,
      MaterialTheme.colorScheme.surfaceContainerHigh,
    )

/** One line of a [HistoryLinesChart]; a null value breaks it. */
data class ChartLine(
  val points: List<Pair<Long, Float?>>,
  val color: Color,
  /** Holds each value until the next, whatever the skin: a target, a brightness. */
  val stepped: Boolean = false,
  /** Drawn dashed and bare, behind the lines that measure something. */
  val setPoint: Boolean = false,
)

/** A stretch of time shaded behind a chart's lines (the hours a boiler ran). */
data class ChartBand(val startMs: Long, val endMs: Long, val color: Color)

/**
 * [NumericHistoryChart] for several [lines] on one pair of axes, over shaded [bands]. The value
 * axis fits the data, or runs from 0 to 100 for a [percentage]. The lines need a value between
 * them.
 */
@Composable
fun HistoryLinesChart(
  lines: List<ChartLine>,
  unit: String?,
  hours: Int,
  modifier: Modifier = Modifier,
  bands: List<ChartBand> = emptyList(),
  percentage: Boolean = false,
  height: Dp = 180.dp,
  style: HistoryChartStyle = currentHistoryChartLook().style,
  /** The time the axis runs over, in epoch milliseconds; null fits it to the lines. */
  window: LongRange? = null,
  /** Width left of the plot; null fits it to the value labels. */
  gutter: Dp? = null,
) {
  val gridColor = MaterialTheme.colorScheme.outlineVariant
  val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
  val dotRing = currentHistoryChartLook().panel
  val measurer = rememberTextMeasurer()
  val labelStyle = axisLabelStyle()

  val axis = remember(lines, percentage) { valueAxis(lines, percentage) }
  val tMin = window?.first ?: lines.minOf { it.points.first().first }
  val tMax = window?.last ?: lines.maxOf { it.points.last().first }
  val tSpan = (tMax - tMin).takeIf { it > 0L } ?: 1L

  Canvas(modifier = modifier.fillMaxWidth().height(height).padding(top = 4.dp, bottom = 4.dp)) {
    val labelGap = AxisLabelGap.toPx()
    val tickLabels = axis.ticks.map { measurer.measure(axisLabel(it), labelStyle, maxLines = 1) }
    val labelHeight = tickLabels.first().size.height.toFloat()
    // Widest y label decides how much room the axis gutter needs.
    val left = gutter?.toPx() ?: (tickLabels.maxOf { it.size.width } + labelGap)
    // Room for the end dot, so it isn't clipped at the right edge.
    val right = size.width - 4.dp.toPx()
    // Top gutter clears the unit caption and the top tick's label; bottom gutter the time row.
    val top = labelHeight * 1.5f + labelGap
    val bottom = size.height - labelHeight - labelGap
    val plotH = (bottom - top).coerceAtLeast(1f)
    val plotW = (right - left).coerceAtLeast(1f)
    val axisSpan = (axis.max - axis.min).takeIf { it > 0f } ?: 1f

    fun yOf(v: Float) = bottom - ((v - axis.min) / axisSpan) * plotH
    fun xOf(t: Long) = left + ((t - tMin).toFloat() / tSpan) * plotW

    bands.forEach { band ->
      val x0 = xOf(band.startMs.coerceIn(tMin, tMax))
      val x1 = xOf(band.endMs.coerceIn(tMin, tMax))
      drawRect(
        color = band.color,
        topLeft = Offset(x0, top),
        size = Size((x1 - x0).coerceAtLeast(1f), plotH),
      )
    }

    // Horizontal value gridlines + right-aligned labels in the left gutter.
    val gridDash =
      if (style.dashedGrid) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))
      else null
    axis.ticks.forEachIndexed { i, tick ->
      val y = yOf(tick)
      drawLine(
        color = gridColor,
        start = Offset(left, y),
        end = Offset(right, y),
        strokeWidth = 1.dp.toPx(),
        pathEffect = gridDash,
      )
      val label = tickLabels[i]
      drawText(label, topLeft = Offset(left - labelGap - label.size.width, y - labelHeight / 2))
    }

    // Time axis: a handful of evenly spaced labels, the first and last kept inside the canvas.
    // Fewer where they would run into each other: the first starts at the edge, so it reaches
    // furthest.
    val timeLabels =
      listOf(4, 2, 1)
        .map { ticks ->
          (0..ticks).map { i ->
            measurer.measure(timeLabel(tMin + tSpan * i / ticks, hours), labelStyle, maxLines = 1)
          }
        }
        .let { choices ->
          choices.firstOrNull { labels ->
            val room = (right - left) / (labels.size - 1)
            labels.maxOf { it.size.width } * 1.5f + labelGap <= room
          } ?: choices.last()
        }
    timeLabels.forEachIndexed { i, label ->
      val x =
        when (i) {
          0 -> left
          timeLabels.lastIndex -> right - label.size.width
          else -> left + (right - left) * i / timeLabels.lastIndex - label.size.width / 2f
        }
      drawText(label, topLeft = Offset(x, size.height - labelHeight))
    }

    // Unit caption at the top-left, above the value gutter.
    if (unit != null) drawText(measurer.measure(unit, labelStyle, maxLines = 1))

    val lineWidth = style.lineWidth.toPx()
    // Set points first, so a measured line stays on top of its target.
    lines
      .sortedByDescending { it.setPoint }
      .forEach { chartLine ->
        val stepped = chartLine.stepped || style.stepped
        val lineColor = chartLine.color
        val join = if (stepped) StrokeJoin.Miter else StrokeJoin.Round
        val cap = if (stepped) StrokeCap.Square else StrokeCap.Round
        for (run in chartLine.points.unbrokenRuns()) {
          val line = Path()
          var lastY = 0f
          run.forEachIndexed { i, (t, v) ->
            val x = xOf(t)
            val y = yOf(v)
            when {
              i == 0 -> line.moveTo(x, y)
              // A stepped trace holds each value until the next sample, as a meter reads.
              stepped -> {
                line.lineTo(x, lastY)
                line.lineTo(x, y)
              }
              else -> line.lineTo(x, y)
            }
            lastY = y
          }
          if (chartLine.setPoint) {
            drawPath(
              path = line,
              color = lineColor,
              style =
                Stroke(
                  width = 1.5.dp.toPx(),
                  pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                ),
            )
            continue
          }
          if (style.fill) {
            val area =
              Path().apply {
                addPath(line)
                lineTo(xOf(run.last().first), bottom)
                lineTo(xOf(run.first().first), bottom)
                close()
              }
            drawPath(
              path = area,
              brush =
                Brush.verticalGradient(
                  listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0f)),
                  startY = top,
                  endY = bottom,
                ),
            )
          }
          if (style.glow) {
            drawPath(
              path = line,
              color = lineColor.copy(alpha = 0.22f),
              style =
                Stroke(width = lineWidth * 4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
          }
          drawPath(
            path = line,
            color = lineColor,
            style = Stroke(width = lineWidth, cap = cap, join = join),
          )
        }
        val latest = chartLine.points.last()
        val latestValue = latest.second
        if (style.endDot && !chartLine.setPoint && latestValue != null) {
          val end = Offset(xOf(latest.first), yOf(latestValue))
          drawCircle(color = dotRing, radius = lineWidth + 3.dp.toPx(), center = end)
          drawCircle(color = lineColor, radius = lineWidth + 1.5.dp.toPx(), center = end)
        }
      }
  }
}

/** The stretches between gaps, each held up to the gap's start. */
fun List<Pair<Long, Float?>>.unbrokenRuns(): List<List<Pair<Long, Float>>> = buildList {
  var run = mutableListOf<Pair<Long, Float>>()
  for ((t, v) in this@unbrokenRuns) {
    if (v != null) {
      run += t to v
    } else if (run.isNotEmpty()) {
      run += t to run.last().second
      add(run)
      run = mutableListOf()
    }
  }
  if (run.isNotEmpty()) add(run)
}

/** The HVAC mode whose colour an `hvac_action` takes; null for any other device's action. */
fun actionMode(action: String): String? =
  when (action) {
    "heating",
    "preheating" -> "heat"
    "cooling",
    "defrosting" -> "cool"
    "drying" -> "dry"
    "fan" -> "fan_only"
    else -> null
  }

/**
 * On/off-style timeline for non-numeric entities: each state run is a coloured segment sized by its
 * share of the window, the last running on to [endMs]. "Active" states (`on`, `open`, `home`,
 * `playing`, …) read in [activeColor]; `unavailable` and `unknown` in a faint outline tone;
 * everything else in a muted surface tone. The skin's [style] draws it as one bar, as runs with
 * gaps between them, or as a strip of lit cells (a segment LCD, an LED meter). With [hours] set,
 * the window's start, middle and end times are labelled underneath.
 */
@Composable
fun StateTimeline(
  points: List<HistoryPoint>,
  modifier: Modifier = Modifier,
  endMs: Long = points.last().ts.toEpochMilliseconds(),
  activeColor: Color = MaterialTheme.colorScheme.primary,
  hours: Int? = null,
  barHeight: Dp = 20.dp,
  style: HistoryChartStyle = currentHistoryChartLook().style,
) {
  val idleColor = timelineColor("off", activeColor)
  val missingColor = timelineColor("unavailable", activeColor)
  val tsStart = points.first().ts.toEpochMilliseconds()
  val tsEnd = maxOf(endMs, points.last().ts.toEpochMilliseconds())
  val span = (tsEnd - tsStart).takeIf { it > 0 } ?: 1L
  Column(modifier.fillMaxWidth()) {
    // One continuous bar is rounded at its two ends; runs with gaps and cells round their own.
    val clip =
      if (style.cells || style.segmentGap > 0.dp) Modifier
      else Modifier.clip(RoundedCornerShape(barHeight * style.cornerFraction))
    Canvas(
      modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(barHeight).then(clip),
    ) {
      fun colorOf(state: String) =
        when {
          state.isActiveState() -> activeColor
          state.isMissingState() -> missingColor
          else -> idleColor
        }
      val radius = CornerRadius(size.height * style.cornerFraction)
      if (style.cells) {
        // Fixed cells, each lit in the state at its middle.
        val gap = 2.dp.toPx()
        val count = ((size.width + gap) / (6.dp.toPx() + gap)).toInt().coerceAtLeast(1)
        val cellW = (size.width - gap * (count - 1)) / count
        var run = 0
        for (c in 0 until count) {
          val t = tsStart + ((c + 0.5f) / count * span).toLong()
          while (run + 1 < points.size && points[run + 1].ts.toEpochMilliseconds() <= t) run++
          drawRoundRect(
            color = colorOf(points[run].state),
            topLeft = Offset(c * (cellW + gap), 0f),
            size = Size(cellW, size.height),
            cornerRadius = CornerRadius(minOf(radius.x, cellW / 2)),
          )
        }
        return@Canvas
      }
      val gap = style.segmentGap.toPx()
      // Join consecutive samples of one state into a single run.
      val runs = buildList {
        points.forEachIndexed { i, point ->
          if (i > 0 && points[i - 1].state == point.state) return@forEachIndexed
          add(point)
        }
      }
      runs.forEachIndexed { i, point ->
        val segStart = point.ts.toEpochMilliseconds()
        val segEnd = runs.getOrNull(i + 1)?.ts?.toEpochMilliseconds() ?: tsEnd
        val x0 = ((segStart - tsStart).toFloat() / span) * size.width + if (i > 0) gap / 2 else 0f
        val x1 =
          ((segEnd - tsStart).toFloat() / span) * size.width -
            if (i < runs.lastIndex) gap / 2 else 0f
        val w = (x1 - x0).coerceAtLeast(1f)
        if (gap > 0f) {
          drawRoundRect(
            color = colorOf(point.state),
            topLeft = Offset(x0, 0f),
            size = Size(w, size.height),
            cornerRadius = CornerRadius(minOf(radius.x, w / 2)),
          )
        } else {
          drawRect(
            color = colorOf(point.state),
            topLeft = Offset(x0, 0f),
            size = Size(w, size.height),
          )
        }
      }
    }
    if (hours != null) {
      Row(Modifier.fillMaxWidth()) {
        listOf(tsStart, tsStart + span / 2, tsEnd).forEachIndexed { i, t ->
          Box(Modifier.weight(1f)) {
            Text(
              timeLabel(t, hours),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier =
                Modifier.align(
                  when (i) {
                    0 -> Alignment.CenterStart
                    1 -> Alignment.Center
                    else -> Alignment.CenterEnd
                  },
                ),
            )
          }
        }
      }
    }
  }
}

/**
 * The colour [StateTimeline] draws [state] in: [activeColor] for an active state, a faint outline
 * tone for `unavailable` / `unknown`, a muted one for anything else.
 */
@Composable
fun timelineColor(state: String, activeColor: Color): Color =
  when {
    state.isActiveState() -> activeColor
    state.isMissingState() -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
  }

private val ACTIVE_STATES =
  setOf(
    "on",
    "open",
    "opening",
    "closing",
    "home",
    "playing",
    "active",
    "unlocked",
    "detected",
    "cleaning",
    "heat",
    "cool",
    "heat_cool",
    "dry",
    "fan_only",
  )

fun String.isActiveState(): Boolean = lowercase() in ACTIVE_STATES

fun String.isMissingState(): Boolean = this == "unavailable" || this == "unknown"

private val PERCENT_AXIS by lazy { ValueAxis(0f, 100f, listOf(0f, 25f, 50f, 75f, 100f)) }

private val AxisLabelGap = 4.dp

@Composable
private fun axisLabelStyle(): TextStyle =
  MaterialTheme.typography.labelSmall.copy(
    fontSize = 11.sp,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )

/** The gutter that fits the value labels of every one of [charts], so their plots line up. */
@Composable
internal fun sharedGutter(charts: List<List<ChartLine>>, percentages: List<Boolean>): Dp {
  val measurer = rememberTextMeasurer()
  val style = axisLabelStyle()
  val density = LocalDensity.current
  return remember(charts, percentages, style, density) {
    val widest =
      charts
        .flatMapIndexed { i, lines -> valueAxis(lines, percentages[i]).ticks }
        .maxOfOrNull { measurer.measure(axisLabel(it), style, maxLines = 1).size.width } ?: 0
    with(density) { widest.toDp() } + AxisLabelGap
  }
}

private fun valueAxis(lines: List<ChartLine>, percentage: Boolean): ValueAxis {
  if (percentage) return PERCENT_AXIS
  val values = lines.flatMap { line -> line.points.mapNotNull { it.second } }
  return niceAxis(values.min(), values.max())
}

/** Value axis: a "nice"-rounded min/max plus the gridline ticks in between. */
private data class ValueAxis(val min: Float, val max: Float, val ticks: List<Float>)

/**
 * Compute a human-friendly value axis (round min/max and ~5 evenly spaced ticks at 1/2/5·10ⁿ
 * intervals) for the data range, the way a charting library would, so the gridlines land on values
 * like 12, 14, 16 rather than the raw data extremes.
 */
private fun niceAxis(dataMin: Float, dataMax: Float, targetTicks: Int = 5): ValueAxis {
  if (!dataMin.isFinite() || !dataMax.isFinite() || dataMax <= dataMin) {
    val v = if (dataMin.isFinite()) dataMin else 0f
    return ValueAxis(v - 1f, v + 1f, listOf(v - 1f, v, v + 1f))
  }
  val step = niceNum((dataMax - dataMin) / (targetTicks - 1), round = true)
  val niceMin = floor(dataMin / step) * step
  val niceMax = ceil(dataMax / step) * step
  val ticks = buildList {
    var t = niceMin
    // Guard against fp drift overshooting the loop bound.
    while (t <= niceMax + step / 2f) {
      add(t)
      t += step
    }
  }
  return ValueAxis(niceMin, niceMax, ticks)
}

/** Round a span to the nearest "nice" number (1, 2, 5 × 10ⁿ). */
private fun niceNum(range: Float, round: Boolean): Float {
  if (range <= 0f) return 1f
  val exponent = floor(log10(range.toDouble()))
  val fraction = range / 10.0.pow(exponent)
  val niceFraction =
    if (round) {
      when {
        fraction < 1.5 -> 1.0
        fraction < 3.0 -> 2.0
        fraction < 7.0 -> 5.0
        else -> 10.0
      }
    } else {
      when {
        fraction <= 1.0 -> 1.0
        fraction <= 2.0 -> 2.0
        fraction <= 5.0 -> 5.0
        else -> 10.0
      }
    }
  return (niceFraction * 10.0.pow(exponent)).toFloat()
}

private fun oneDecimal(v: Float): String {
  val tenths = (v * 10.0).roundToLong()
  return "${if (tenths < 0) "-" else ""}${abs(tenths) / 10}.${abs(tenths) % 10}"
}

private fun axisLabel(v: Float): String =
  if (v == v.toLong().toFloat()) v.toLong().toString() else oneDecimal(v)

/**
 * The numeric samples of [points], paired with their epoch-millisecond time. A value that never
 * changed is one sample, which is held to [endMs] so it still draws, as a level line.
 */
fun numericSeries(points: List<HistoryPoint>, endMs: Long): List<Pair<Long, Float>> {
  val samples = points.mapNotNull { p ->
    p.state.toFloatOrNull()?.let { p.ts.toEpochMilliseconds() to it }
  }
  val only = samples.singleOrNull() ?: return samples
  return if (points.size == 1 && only.first < endMs) samples + (endMs to only.second) else samples
}

/** A line chart reads [points] when at least two are numbers and most of them are. */
fun isNumeric(points: List<HistoryPoint>, series: List<Pair<Long, Float>>): Boolean =
  series.size >= 2 && series.size * 2 >= points.count { !it.state.isMissingState() }

/** Milliseconds spent in each state over [points] up to [endMs], longest first. */
fun timeInStates(points: List<HistoryPoint>, endMs: Long): List<Pair<String, Long>> {
  val totals = linkedMapOf<String, Long>()
  points.forEachIndexed { i, point ->
    val start = point.ts.toEpochMilliseconds()
    val end = points.getOrNull(i + 1)?.ts?.toEpochMilliseconds() ?: maxOf(endMs, start)
    totals[point.state] = (totals[point.state] ?: 0L) + (end - start)
  }
  return totals.entries.map { it.key to it.value }.sortedByDescending { it.second }
}

/** How many times [points] change state (repeated samples of one state don't count). */
fun changeCount(points: List<HistoryPoint>): Int =
  points.zipWithNext().count { (a, b) -> a.state != b.state }

/** `on` → `On`, `heat_cool` → `Heat cool`; numbers and mixed-case text stay as they are. */
fun displayState(state: String): String =
  if (state.any { it.isUpperCase() } || state.toFloatOrNull() != null) state
  else state.replace('_', ' ').replaceFirstChar { it.uppercase() }

fun formatValue(v: Float): String =
  if (v == v.toLong().toFloat()) v.toLong().toString() else oneDecimal(v)

/** A span as its two largest units: `45 s`, `12 min`, `3 h 5 min`, `2 d 4 h`. */
fun durationLabel(ms: Long): String {
  val minutes = (ms / 60_000L).coerceAtLeast(0L)
  return when {
    ms < 60_000L -> "${(ms / 1000L).coerceAtLeast(0L)} s"
    minutes < 60 -> "$minutes min"
    minutes < 24 * 60 -> "${minutes / 60} h" + (minutes % 60).let { if (it > 0) " $it min" else "" }
    else -> "${minutes / (24 * 60)} d" + ((minutes / 60) % 24).let { if (it > 0) " $it h" else "" }
  }
}

fun historyRangeLabel(hours: Int): String =
  if (hours % 24 == 0 && hours > 24) "${hours / 24} days" else "$hours hours"

/**
 * [points] with [state] appended when it is newer than the last point, so the chart ends on the
 * value the sheet shows; applied to its own result on each pushed state, it keeps every change. An
 * empty history stays empty: the recorder kept nothing in the window (an excluded entity, a failed
 * fetch), and a snapshot last updated long before it would stretch the chart past the chosen range.
 */
fun withLiveTail(points: List<HistoryPoint>, state: EntityState?): List<HistoryPoint> {
  if (state == null || points.isEmpty()) return points
  val at = state.lastUpdated ?: state.lastChanged ?: return points
  val last = points.lastOrNull()
  if (last != null && last.ts >= at) return points
  return points +
    HistoryPoint(
      ts = at,
      state = state.state,
      attributes = historyAttributesOf(state.entityId, state.attributes),
    )
}

/** Time-axis label: clock time in a day, with the weekday in a few of them, dates in a week. */
fun timeLabel(epochMillis: Long, hours: Int): String {
  val at =
    Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.currentSystemDefault())
  val time = "${twoDigits(at.hour)}:${twoDigits(at.minute)}"
  return when {
    hours <= 24 -> time
    hours <= 72 -> "${DAYS[at.dayOfWeek.ordinal]} $time"
    else -> "${at.day} ${MONTHS[at.month.ordinal]}"
  }
}

private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private val MONTHS =
  listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
