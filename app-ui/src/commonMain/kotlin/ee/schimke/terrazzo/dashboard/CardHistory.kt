package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.CardDetails
import ee.schimke.ha.rc.CardSeries
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.components.haLegible
import ee.schimke.ha.rc.formatState
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The entities a card shows and their history: [EntityState]s from Home Assistant's recorder. */
typealias LoadHistory =
  suspend (entityIds: List<String>, hours: Int) -> Map<String, List<HistoryPoint>>

/**
 * Everything a card shows, over time and together: a chart for each unit with a line per series, a
 * bar for each series that is a state, all on the same time axis ([combineHistory]), then the
 * series by name with their value now. [onEntity] opens one of them.
 *
 * It starts on the card's own stretch of time. [initialHistory] seeds that stretch, so a screenshot
 * shows the settled charts; [nowMs] is where the time ends, a frozen clock in previews. [panel] is
 * the surface the charts sit on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardHistory(
  details: CardDetails,
  snapshot: HaSnapshot,
  loadHistory: LoadHistory,
  onEntity: ((String) -> Unit)?,
  modifier: Modifier = Modifier,
  initialHistory: Map<String, List<HistoryPoint>>? = null,
  nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
  panel: @Composable (content: @Composable () -> Unit) -> Unit = { ChartPanel(it) },
) {
  val ownHours = (details.hours ?: DEFAULT_HOURS).coerceAtMost(MAX_HOURS)
  var hours by rememberSaveable(details.entityIds) { mutableIntStateOf(ownHours) }
  val look = currentHistoryChartLook()
  // Null while a range loads.
  val loaded by
    produceState(
      initialHistory?.takeIf { hours == ownHours }?.let { Result.success(it) },
      details.entityIds,
      hours,
    ) {
      if (hours == ownHours && initialHistory != null) {
        value = Result.success(initialHistory)
        return@produceState
      }
      value = null
      value = loadCatching { loadHistory(details.entityIds, hours) }
    }
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      (RANGES + ownHours).distinct().sorted().forEach { range ->
        FilterChip(
          selected = hours == range,
          onClick = { hours = range },
          label = { Text(look.caption(rangeChip(range))) },
        )
      }
    }
    // Each pushed state is kept as it arrives, so a change that has since been undone still shows.
    val fetched = loaded?.getOrNull()
    var history by remember(fetched) { mutableStateOf(fetched?.withLiveTails(snapshot)) }
    LaunchedEffect(snapshot) { history = history?.withLiveTails(snapshot) }
    val combined =
      remember(details, snapshot, history) {
        history?.let { combineHistory(details.series, snapshot, it, hours, nowMs()) }
      }
    val colors = details.series.indices.map { haLegible(HaStateColor.seriesColor(it)) }
    panel {
      when {
        loaded == null -> PanelMessage { CircularProgressIndicator() }
        combined == null -> PanelMessage { PanelText("Couldn't load the history.") }
        combined.charts.isEmpty() && combined.bars.isEmpty() ->
          PanelMessage { PanelText("No history in the last ${historyRangeLabel(hours)}") }
        else -> CombinedCharts(combined, details, snapshot, hours, colors)
      }
    }
    Column(Modifier.fillMaxWidth()) {
      details.series.forEachIndexed { i, series ->
        val row = combined?.rows?.get(i)
        SeriesListRow(
          name = series.name,
          entity = snapshot.states[series.entityId],
          snapshot = snapshot,
          kind = row?.kind ?: SeriesKind.None,
          detail =
            when {
              row == null -> null
              row.kind == SeriesKind.None -> "Nothing recorded"
              else -> row.range
            },
          color = colors[i],
          onClick = onEntity?.let { open -> { open(series.entityId) } },
        )
      }
    }
  }
}

/**
 * What [load] gives, or how it failed. One given up on, because another range was picked, ends here
 * instead: as a failure it would replace what the new range shows.
 */
suspend fun <T> loadCatching(load: suspend () -> T): Result<T> = runCatching {
  load()
}
  .onFailure { currentCoroutineContext().ensureActive() }

private fun Map<String, List<HistoryPoint>>.withLiveTails(snapshot: HaSnapshot) =
  mapValues { (id, points) ->
    withLiveTail(points, snapshot.states[id])
  }

@Composable
private fun ChartPanel(content: @Composable () -> Unit) {
  Surface(
    color = currentHistoryChartLook().panel,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth(),
    content = content,
  )
}

@Composable
private fun PanelMessage(content: @Composable () -> Unit) {
  Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun PanelText(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun CombinedCharts(
  combined: CombinedHistory,
  details: CardDetails,
  snapshot: HaSnapshot,
  hours: Int,
  colors: List<Color>,
) {
  val window = combined.startMs..combined.endMs
  val style = currentHistoryChartLook().style
  val charts =
    remember(combined, colors) {
      combined.charts.map { chart ->
        chart.lines.map {
          ChartLine(it.points, colors[it.series], stepped = it.stepped, setPoint = it.setPoint)
        }
      }
    }
  val gutter =
    if (charts.isEmpty()) 0.dp else sharedGutter(charts, combined.charts.map { it.percentage })
  Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    combined.charts.forEachIndexed { i, chart ->
      val names = chart.lines.map { details.series[it.series].name }.distinct()
      HistoryLinesChart(
        lines = charts[i],
        unit = chart.unit,
        hours = hours,
        percentage = chart.percentage,
        // Fades laid over each other are mud: only a line on its own has one.
        style = style.copy(fill = style.fill && charts[i].count { !it.setPoint } == 1),
        window = window,
        gutter = gutter,
        modifier =
          Modifier.semantics { contentDescription = "Chart of ${names.joinToString(", ")}" },
      )
    }
    combined.bars.forEach { bar ->
      Column(Modifier.padding(start = gutter, end = 4.dp)) {
        Text(
          details.series[bar.series].name,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        StateRunsBar(bar, snapshot.states[bar.entityId], window)
      }
    }
    if (charts.isEmpty())
      Row(
        Modifier.fillMaxWidth().padding(end = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        listOf(window.first, (window.first + window.last) / 2, window.last).forEach {
          Text(
            timeLabel(it, hours),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
  }
}

/** A bar of what something was, in Home Assistant's colours, naming each state that has room. */
@Composable
private fun StateRunsBar(bar: StateBar, entity: EntityState?, window: LongRange) {
  val measurer = rememberTextMeasurer()
  val textStyle = MaterialTheme.typography.labelSmall
  val style = currentHistoryChartLook().style
  val surface = currentHistoryChartLook().panel
  val states = bar.runs.map { it.state }.distinct().joinToString(", ") { displayState(it) }
  Canvas(
    Modifier.fillMaxWidth().padding(top = 4.dp).height(BarHeight).semantics {
      contentDescription = "States: $states"
    },
  ) {
    val span = (window.last - window.first).coerceAtLeast(1L).toFloat()
    fun xOf(ms: Long) = ((ms - window.first) / span).coerceIn(0f, 1f) * size.width
    val gap = style.segmentGap.toPx()
    val corner = size.height * style.cornerFraction
    bar.runs.forEach { run ->
      val x = xOf(run.startMs)
      val width = (xOf(run.endMs) - x - gap).coerceAtLeast(1f)
      val color = barColor(entity, run.state)
      drawRoundRect(
        color = color,
        topLeft = Offset(x, 0f),
        size = Size(width, size.height),
        cornerRadius = CornerRadius(minOf(corner, width / 2)),
      )
      val label = measurer.measure(displayState(run.state), textStyle, maxLines = 1)
      if (label.size.width + 12.dp.toPx() <= width) {
        val behind = color.copy(alpha = 1f).let { if (color.alpha < 0.8f) surface else it }
        drawText(
          label,
          color = if (behind.luminance() > 0.35f) Color.Black else Color.White,
          topLeft = Offset(x + 6.dp.toPx(), (size.height - label.size.height) / 2),
        )
      }
    }
  }
}

private val BarHeight: Dp = 24.dp

@Composable
private fun SeriesListRow(
  name: String,
  entity: EntityState?,
  snapshot: HaSnapshot,
  kind: SeriesKind,
  detail: String?,
  color: Color,
  onClick: (() -> Unit)?,
) {
  val click =
    if (onClick == null) Modifier
    else Modifier.clickable(role = Role.Button, onClickLabel = "Show $name", onClick = onClick)
  Row(
    Modifier.fillMaxWidth().then(click).heightIn(min = 48.dp).padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    val bar = entity?.let { barColor(it, it.state) } ?: Color.Transparent
    Canvas(Modifier.size(16.dp)) {
      when (kind) {
        SeriesKind.Line ->
          drawLine(
            color,
            Offset(2.dp.toPx(), center.y),
            Offset(size.width - 2.dp.toPx(), center.y),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round,
          )
        SeriesKind.Bar -> drawRoundRect(bar, cornerRadius = CornerRadius(3.dp.toPx()))
        SeriesKind.None -> Unit
      }
    }
    Column(Modifier.weight(1f)) {
      Text(
        name,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (detail != null)
        Text(
          detail,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
    }
    Text(
      entity?.let { formatState(it, snapshot) } ?: "Unavailable",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/** Keeps an open card's details over a rotation. */
val CardDetailsSaver: Saver<CardDetails?, Any> =
  listSaver(
    save = { details ->
      if (details == null) emptyList()
      else
        listOf(details.title, details.hours?.toString().orEmpty()) +
          details.series.flatMap { listOf(it.entityId, it.name) }
    },
    restore = { saved ->
      if (saved.isEmpty()) null
      else
        CardDetails(
          title = saved[0],
          series = saved.drop(2).chunked(2) { (id, name) -> CardSeries(id, name) },
          hours = saved[1].toIntOrNull(),
        )
    },
  )

private fun rangeChip(hours: Int): String =
  if (hours % 24 == 0 && hours > 24) "${hours / 24} d" else "$hours h"

private const val DEFAULT_HOURS = 24

/** As far back as a dashboard's history is ever asked for. */
private const val MAX_HOURS = 168

private val RANGES = listOf(6, 24, 72, 168)
