@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteDrawScope
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.shapes.RemoteRoundedCornerShape
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.min
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.compose.text.RemoteTextOverflow

/**
 * The plain `statistics-graph` model ([HaStatisticsGraphData]: rows of points, no time or value
 * axis) in the card's design: [RemoteHaStatisticsChart] on a scale made from the points.
 */
@Composable
@RemoteComposable
fun RemoteHaStatisticsGraph(
  data: HaStatisticsGraphData,
  modifier: RemoteModifier = RemoteModifier,
) {
  val bars = data.chartType == "bar"
  val stacked = bars && data.stacked
  val buckets = data.rows.maxOfOrNull { it.points.size } ?: 0
  val plain =
    data.rows.map { row ->
      HaStatisticsSeries(
        name = row.name,
        summary = row.summary.constantValueOrNull.orEmpty(),
        color = row.accent,
        values = List(buckets) { row.points.getOrNull(it) },
      )
    }
  val series = if (stacked) stackedSeries(plain) else plain
  val values = series.flatMap { it.values + it.low.orEmpty() + it.high.orEmpty() }.filterNotNull()
  RemoteHaStatisticsChart(
    HaStatisticsChartData(
      title = data.title,
      rangeLabel = data.rangeLabel,
      series = series,
      axes = listOf(statisticsAxis(values, fromZero = bars)),
      bars = bars,
      stacked = stacked,
    ),
    modifier,
  )
}

/**
 * HA `statistics-graph` card: every series of one unit on one plot, with a value scale, the dates
 * it covers and a legend line per series saying what it came to.
 *
 * ```
 *   ┌─────────────────────────────────────────────┐
 *   │  Solar and grid                             │
 *   │  Last 30 days · by day                      │
 *   │  ─────────────────────────────────────  40  │
 *   │  ───────────────▂─────────────▂▂──────  30  │
 *   │  ▂▂▂▂▂▂▂▂▂▂▂▂▂▂▂█▂▂▂▂▂▂▂▂▂▂▂▂▂██▂▂▂▂▂▂  20  │
 *   │  ██████████████████████████████████████ 10  │
 *   │  ██████████████████████████████████████  0  │
 *   │  22 Nov            7 Dec           22 Dec   │
 *   │  ■ Grid                          856 kWh    │
 *   │  ■ Solar                          51 kWh    │
 *   └─────────────────────────────────────────────┘
 * ```
 *
 * A measurement is its mean as a line, over a capsule from each bucket's lowest to highest value; a
 * meter is what it counted in each bucket. A bucket nothing was recorded in is left out, never
 * drawn as a value. Series in another unit get a plot of their own ([HaStatisticsChartData.axes])
 * under the first, on the same dates.
 *
 * A single plain series is drawn by the card style's own chart ([chartRenderer]); several series, a
 * range or a gap share the plain plot, in the style's colours.
 *
 * How many series, buckets and plots there are is structure; every value, label and scale is a
 * `card.*` binding ([statisticsChartBindings]), so the next hour's statistics play in the same
 * document.
 */
@Composable
@RemoteComposable
fun RemoteHaStatisticsChart(
  data: HaStatisticsChartData,
  modifier: RemoteModifier = RemoteModifier,
  plotHeightDp: Int = statisticsPlotHeightDp(data.axes.size),
) {
  val theme = haTheme()
  RemoteBox(
    modifier =
      modifier
        .fillMaxWidth()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 14.rdp, vertical = 10.rdp),
  ) {
    RemoteColumn(verticalArrangement = RemoteArrangement.spacedBy(6.rdp)) {
      if (data.title != null) {
        RemoteText(
          text = cardTitle(data.title),
          color = theme.primaryText,
          fontSize = HaType.Title,
          fontWeight = RemoteFontWeight.Medium,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
      }
      RemoteText(
        text = cardText("range", data.rangeLabel),
        color = theme.secondaryText,
        fontSize = HaType.Caption,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      if (data.series.isEmpty()) {
        StatisticsNote("No entities")
        return@RemoteColumn
      }
      val colors = seriesColors(data.series)
      // One series is read as a headline over its plot; several need their colours explained.
      val single = data.series.size == 1
      if (single && data.showLegend) Legend(0, data.series[0], null)
      if (data.hasValues) Plots(data, colors, plotHeightDp) else StatisticsNote("No statistics yet")
      if (!single && data.showLegend) {
        data.series.forEachIndexed { k, series -> Legend(k, series, colors[k]) }
      }
    }
  }
}

/** Each plot's height: room for its scale, a little less when several units share the card. */
fun statisticsPlotHeightDp(plots: Int): Int = if (plots > 1) 88 else 120

/** Below this a plot labels every other grid line, so the labels don't touch. */
private const val FULL_SCALE_MIN_HEIGHT_DP = 80

/** Half a scale label's height: the outer grid lines sit this far in, level with their labels. */
private const val SCALE_INSET_DP = 7

/** What a style's own chart leaves above and below itself, taken off [SCALE_INSET_DP]. */
private const val STYLED_INSET_DP = 6

@Composable
private fun StatisticsNote(text: String) {
  if (haLayouts().notes == HaNoteStyle.Tape) ConsoleTapeLabel(text.rs, compact = true)
  else
    RemoteText(
      text = text.rs,
      color = haTheme().secondaryText,
      fontSize = HaType.Body,
      style = haTextStyle(),
    )
}

/**
 * Each series' colour as the card style prints it. A monochrome style has one ink, so there the
 * series are told apart by its strength.
 */
@Composable
private fun seriesColors(series: List<HaStatisticsSeries>): List<RemoteColor> {
  val ink = currentHaUberTheme().ink ?: return series.map { it.color.rc }
  return series.indices.map { k ->
    ink.copy(alpha = 1f - 0.6f * k / (series.size - 1).coerceAtLeast(1)).rc
  }
}

/** Every unit's plot over one time axis, with their scales in a column to the right. */
@Composable
private fun Plots(data: HaStatisticsChartData, colors: List<RemoteColor>, heightDp: Int) {
  val theme = haTheme()
  RemoteRow(modifier = RemoteModifier.fillMaxWidth()) {
    RemoteColumn(
      modifier = RemoteModifier.weight(1f.rf),
      verticalArrangement = RemoteArrangement.spacedBy(6.rdp),
    ) {
      data.axes.indices.forEach { axis -> StatisticsPlot(data, axis, colors, heightDp) }
      if (data.timeLabels.isNotEmpty()) {
        RemoteRow(
          modifier = RemoteModifier.fillMaxWidth(),
          horizontalArrangement = RemoteArrangement.SpaceBetween,
        ) {
          data.timeLabels.forEachIndexed { i, label ->
            ScaleLabel(cardText("time$i", label), theme)
          }
        }
      }
    }
    RemoteColumn(
      modifier = RemoteModifier.padding(start = 6.rdp),
      verticalArrangement = RemoteArrangement.spacedBy(6.rdp),
      horizontalAlignment = RemoteAlignment.End,
    ) {
      // Every line is labelled in a tall plot; the lowest, middle and highest in a short one.
      val every = if (heightDp < FULL_SCALE_MIN_HEIGHT_DP) 2 else 1
      data.axes.forEachIndexed { a, axis ->
        RemoteColumn(
          modifier = RemoteModifier.height(heightDp.rdp),
          verticalArrangement = RemoteArrangement.SpaceBetween,
          horizontalAlignment = RemoteAlignment.End,
        ) {
          for (i in STATISTICS_AXIS_STEPS downTo 0 step every) {
            ScaleLabel(cardText("axis$a.l$i", axis.labels.getOrElse(i) { "" }), theme)
          }
        }
      }
    }
  }
}

@Composable
private fun ScaleLabel(text: RemoteString, theme: RemoteHaTheme) {
  RemoteText(
    text = text,
    color = theme.secondaryText,
    fontSize = HaType.Micro,
    style = haTextStyle(),
    maxLines = 1,
  )
}

/** One series' values as the document reads them. */
private class BoundSeries(
  val color: RemoteColor,
  val values: List<RemoteFloat?>,
  val low: List<RemoteFloat?>?,
  val high: List<RemoteFloat?>?,
)

/** One unit's plot: its grid and every series on [axisIndex]. */
@Composable
private fun StatisticsPlot(
  data: HaStatisticsChartData,
  axisIndex: Int,
  colors: List<RemoteColor>,
  heightDp: Int,
) {
  val grid = haTheme().divider
  val axis = data.axes[axisIndex]
  val min = cardFloat("axis$axisIndex.min", axis.min)
  val span = cardFloat("axis$axisIndex.span", axis.span)
  val drawn =
    data.series
      .withIndex()
      .filter { it.value.axis == axisIndex }
      .map { (k, series) ->
        BoundSeries(
          color = colors[k],
          values = bound("s$k.v", series.values),
          low = series.low?.let { bound("s$k.lo", it) },
          high = series.high?.let { bound("s$k.hi", it) },
        )
      }
  if (drawn.isEmpty()) return
  val look = meterLook(drawn.first().color, grid)
  val charts = chartRenderer()
  val grammar = haGrammar()
  val styled = data.drawnByStyle(axisIndex)
  RemoteBox(modifier = RemoteModifier.fillMaxWidth().height(heightDp.rdp)) {
    RemoteCanvas(modifier = RemoteModifier.fillMaxSize()) {
      val area = PlotArea(this, min, span)
      for (i in 0..STATISTICS_AXIS_STEPS) {
        val y = area.top + area.height * (i / STATISTICS_AXIS_STEPS.toFloat()).rf
        drawLine(
          strokePaint(1f, grid, round = false),
          RemoteOffset(0f.rf, y),
          RemoteOffset(width, y),
        )
      }
      if (!styled) {
        when {
          data.stacked -> drawn.forEach { stackSegments(area, it) }
          data.bars -> groupedBars(area, drawn)
          else -> {
            drawn.forEach { ranges(area, it) }
            drawn.forEach { trend(area, it) }
          }
        }
      }
    }
    if (styled) {
      RemoteBox(modifier = RemoteModifier.fillMaxWidth().padding(top = STYLED_INSET_DP.rdp)) {
        RemoteCanvas(
          modifier = RemoteModifier.fillMaxWidth().height((heightDp - 2 * STYLED_INSET_DP).rdp),
        ) {
          val values = drawn.single().values.filterNotNull()
          with(charts) {
            if (data.bars) bars(look, grammar, values, min, span)
            else sparkline(look, grammar, values, min, span)
          }
        }
      }
    }
  }
}

@Composable
private fun bound(field: String, values: List<Float?>): List<RemoteFloat?> =
  values.mapIndexed { i, v ->
    v?.let { cardFloat("$field$i", it) }
  }

/** A plot's geometry: values from [min] to min + [span] between its outer grid lines. */
private class PlotArea(
  scope: RemoteDrawScope,
  private val min: RemoteFloat,
  private val span: RemoteFloat,
) {
  private val width = scope.width
  val top: RemoteFloat = SCALE_INSET_DP.rdp.toPx()
  val height: RemoteFloat = scope.height - top * 2f.rf

  fun y(value: RemoteFloat): RemoteFloat = top + height * (1f.rf - (value - min) / span)

  fun slot(buckets: Int): RemoteFloat = width / buckets.coerceAtLeast(1).toFloat().rf

  fun center(i: Int, buckets: Int): RemoteFloat = width * ((i + 0.5f) / buckets.coerceAtLeast(1)).rf
}

/** Each bucket's lowest to highest value, as a soft capsule behind its mean. */
private fun RemoteDrawScope.ranges(area: PlotArea, series: BoundSeries) {
  val low = series.low ?: return
  val high = series.high ?: return
  val slot = area.slot(low.size)
  val w = min(slot * 0.7f.rf, 10.rdp.toPx())
  val color = series.color.copy(alpha = RANGE_ALPHA.rf)
  for (i in low.indices) {
    val from = low[i] ?: continue
    val to = high.getOrNull(i) ?: continue
    val y = area.y(to)
    // At least as tall as it is wide, so an unchanging hour is a dot and not nothing.
    val h = remoteMax(area.y(from) - y, w)
    fillRound(color, area.center(i, low.size) - w / 2f.rf, y, w, h, w / 2f.rf)
  }
}

/** The values joined up, broken where a bucket has none; a value alone between gaps is a dot. */
private fun RemoteDrawScope.trend(area: PlotArea, series: BoundSeries) {
  val n = series.values.size
  val stroke = 2.rdp.toPx()
  val paint = strokePaint(1f, series.color).apply { strokeWidth = stroke }
  for (i in 0 until n) {
    val value = series.values[i] ?: continue
    val at = RemoteOffset(area.center(i, n), area.y(value))
    val next = series.values.getOrNull(i + 1)
    if (next != null) {
      drawLine(paint, at, RemoteOffset(area.center(i + 1, n), area.y(next)))
    } else if (i == 0 || series.values[i - 1] == null) {
      drawCircle(fillPaint(series.color), stroke, at)
    }
  }
}

/** A bucket's bars side by side, from zero up, or down for a value below it. */
private fun RemoteDrawScope.groupedBars(area: PlotArea, series: List<BoundSeries>) {
  val n = series.maxOf { it.values.size }
  val slot = area.slot(n)
  val bar = slot * BAR_SHARE.rf / series.size.toFloat().rf
  val zero = area.y(0f.rf)
  series.forEachIndexed { k, s ->
    s.values.forEachIndexed { i, value ->
      if (value != null) {
        val x = area.center(i, n) + bar * (k - series.size / 2f).rf
        val y = area.y(value)
        val top = min(y, zero)
        fillRect(s.color, x, top, bar * 0.92f.rf, remoteMax(y, zero) - top)
      }
    }
  }
}

/** One series' segment of every stack. */
private fun RemoteDrawScope.stackSegments(area: PlotArea, series: BoundSeries) {
  val low = series.low ?: return
  val high = series.high ?: return
  val slot = area.slot(low.size)
  val w = slot * BAR_SHARE.rf
  for (i in low.indices) {
    val from = low[i] ?: continue
    val to = high.getOrNull(i) ?: continue
    val y = area.y(to)
    fillRect(series.color, area.center(i, low.size) - w / 2f.rf, y, w, area.y(from) - y)
  }
}

private const val BAR_SHARE = 0.72f
private const val RANGE_ALPHA = 0.22f

/** A series' name and what it came to, after its colour when there are several ([swatch]). */
@Composable
private fun Legend(index: Int, series: HaStatisticsSeries, swatch: RemoteColor?) {
  val theme = haTheme()
  RemoteRow(
    modifier = RemoteModifier.fillMaxWidth(),
    verticalAlignment = RemoteAlignment.CenterVertically,
  ) {
    if (swatch != null) {
      RemoteBox(
        modifier =
          RemoteModifier.size(10.rdp).clip(RemoteRoundedCornerShape(3.rdp)).background(swatch),
      ) {}
    }
    RemoteText(
      text = cardText("s$index.name", series.name),
      color = theme.primaryText,
      fontSize = HaType.Label,
      fontWeight = RemoteFontWeight.Medium,
      style = haTextStyle(),
      maxLines = 1,
      overflow = RemoteTextOverflow.Ellipsis,
      modifier =
        RemoteModifier.weight(1f.rf)
          .padding(start = (if (swatch != null) 8 else 0).rdp, end = 8.rdp),
    )
    RemoteText(
      text = cardText("s$index.summary", series.summary),
      color = theme.secondaryText,
      fontSize = HaType.Caption,
      style = haTextStyle(),
      maxLines = 1,
    )
  }
}
