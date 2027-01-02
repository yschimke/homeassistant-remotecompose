package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.AttributeHistory
import ee.schimke.ha.model.attributeHistory
import ee.schimke.ha.rc.HaStateColor

/**
 * Line chart with axes, mirroring Home Assistant's own more-info history graph: the unit sits at
 * the top-left, "nice"-rounded value gridlines run across with right-aligned labels, and the time
 * axis is labelled along the bottom. Points are plotted against their real timestamps, so a sparse
 * window reads as sparse rather than being stretched evenly across the width. The line is drawn in
 * [lineColor] the way the skin's [style] says: smooth or stepped, over a fade of the same colour or
 * bare, with a glow beneath, ending in a dot at the latest value.
 */
@Composable
internal fun NumericHistoryChart(
  series: List<Pair<Long, Float>>,
  unit: String?,
  hours: Int,
  modifier: Modifier = Modifier,
  lineColor: Color = MaterialTheme.colorScheme.primary,
  height: Dp = 180.dp,
  style: HistoryChartStyle = currentScreenSkin().chart,
) =
  HistoryLinesChart(
    lines = remember(series, lineColor) { listOf(ChartLine(series, lineColor)) },
    unit = unit,
    hours = hours,
    modifier = modifier,
    height = height,
    style = style,
  )

/**
 * The chart of an entity whose readings are in its attributes ([attributeHistory]): a thermostat's
 * room temperature against its dashed target, shaded while it heated or cooled; a light's
 * brightness; a cover's position. Lines and shades with a name are keyed underneath, each with its
 * latest value or how long it lasted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AttributeHistoryChart(history: AttributeHistory, hours: Int, accent: Color) {
  val setPointColor = MaterialTheme.colorScheme.onSurfaceVariant
  val activityColors =
    history.activities.map { activity ->
      actionMode(activity.action)
        ?.let { HaStateColor.climateModeColor(it) }
        ?.let { skinnedAccent(it) } ?: accent
    }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    HistoryLinesChart(
      lines =
        history.lines.map { line ->
          ChartLine(
            points = line.points.map { it.ts.toEpochMilliseconds() to it.value },
            color = if (line.setPoint) setPointColor else accent,
            stepped = line.setPoint || history.percentage,
            setPoint = line.setPoint,
          )
        },
      unit = history.unit,
      hours = hours,
      bands =
        history.activities.flatMapIndexed { i, activity ->
          activity.spans.map {
            ChartBand(
              it.start.toEpochMilliseconds(),
              it.end.toEpochMilliseconds(),
              activityColors[i].copy(alpha = 0.16f),
            )
          }
        },
      percentage = history.percentage,
    )
    val named = history.lines.filter { it.label != null }
    if (named.isEmpty() && history.activities.isEmpty()) return@Column
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      named.forEach { line ->
        val latest = line.points.last().value?.let { " ${formatValue(it)} ${history.unit}" }
        LegendEntry(line.label + latest.orEmpty()) {
          Canvas(Modifier.size(width = 16.dp, height = 8.dp)) {
            drawLine(
              color = if (line.setPoint) setPointColor else accent,
              start = Offset(0f, size.height / 2),
              end = Offset(size.width, size.height / 2),
              strokeWidth = 2.dp.toPx(),
              pathEffect =
                if (line.setPoint) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.dp.toPx()))
                else null,
            )
          }
        }
      }
      history.activities.forEachIndexed { i, activity ->
        LegendEntry("${displayState(activity.action)} ${durationLabel(activity.totalMs)}") {
          Box(Modifier.size(12.dp).background(activityColors[i].copy(alpha = 0.32f)))
        }
      }
    }
  }
}

@Composable
private fun LegendEntry(text: String, key: @Composable () -> Unit) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    key()
    Text(
      currentScreenSkin().label(text),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
