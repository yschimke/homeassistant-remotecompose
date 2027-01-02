package ee.schimke.terrazzo.dashboard

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.attributeHistory
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.model.temperatureUnitFor
import ee.schimke.ha.rc.CardSeries
import ee.schimke.ha.rc.HaStateColor
import kotlin.time.Instant
import kotlinx.serialization.json.contentOrNull

/**
 * The history of everything a card shows, over one stretch of time: a chart for each unit, with a
 * line for every series measured in it, and a bar for each series that is a state. Everything runs
 * from [startMs] to [endMs], so what happened at once lines up.
 */
internal data class CombinedHistory(
  val startMs: Long,
  val endMs: Long,
  val charts: List<UnitChart>,
  val bars: List<StateBar>,
  /** One per series of the card, in its order. */
  val rows: List<SeriesRow>,
)

/** Every series measured in [unit]. */
internal data class UnitChart(
  val unit: String?,
  val lines: List<SeriesLine>,
  /** Each line is a share of a whole (a brightness, a position), on a 0 to 100 axis. */
  val percentage: Boolean,
)

internal data class SeriesLine(
  /** Which of the card's series it is, for its colour. */
  val series: Int,
  val points: List<Pair<Long, Float?>>,
  val stepped: Boolean,
  val setPoint: Boolean,
)

/** What one entity was, when: its states, or what a thermostat was doing. */
internal data class StateBar(val series: Int, val entityId: String, val runs: List<StateRun>)

internal data class StateRun(val startMs: Long, val endMs: Long, val state: String)

/** A series in the list under the charts. */
internal data class SeriesRow(
  val series: CardSeries,
  val kind: SeriesKind,
  /** Its lowest and highest value over the window, in its unit; null for a state. */
  val range: String?,
)

internal enum class SeriesKind {
  Line,
  Bar,
  /** Home Assistant recorded nothing for it. */
  None,
}

/**
 * [history] of a card's [series] from [hours] ago to [endMs]. A value holds until the next one, the
 * last of them until [endMs].
 */
internal fun combineHistory(
  series: List<CardSeries>,
  snapshot: HaSnapshot,
  history: Map<String, List<HistoryPoint>>,
  hours: Int,
  endMs: Long,
): CombinedHistory {
  val startMs = endMs - hours * 3_600_000L
  val charts = LinkedHashMap<String?, MutableList<Pair<SeriesLine, Boolean>>>()
  val bars = mutableListOf<StateBar>()
  val rows = series.mapIndexed { i, one ->
    val entity = snapshot.states[one.entityId]
    val points = inWindow(withLiveTail(history[one.entityId].orEmpty(), entity), startMs, endMs)
    if (points.isEmpty()) return@mapIndexed SeriesRow(one, SeriesKind.None, null)
    val attributes =
      attributeHistory(
        one.entityId,
        points,
        snapshot.temperatureUnitFor(entity),
        Instant.fromEpochMilliseconds(endMs),
      )
    if (attributes != null) {
      val lines = charts.getOrPut(attributes.unit) { mutableListOf() }
      attributes.lines.forEach { line ->
        lines +=
          SeriesLine(
            i,
            line.points.map { it.ts.toEpochMilliseconds() to it.value },
            stepped = line.setPoint || attributes.percentage,
            setPoint = line.setPoint,
          ) to attributes.percentage
      }
      val doing =
        attributes.activities.flatMap { activity ->
          activity.spans.map {
            StateRun(it.start.toEpochMilliseconds(), it.end.toEpochMilliseconds(), activity.action)
          }
        }
      if (doing.isNotEmpty()) bars += StateBar(i, one.entityId, doing.sortedBy { it.startMs })
      val measured = attributes.lines.firstOrNull { !it.setPoint } ?: attributes.lines.first()
      return@mapIndexed SeriesRow(
        one,
        SeriesKind.Line,
        valueRange(measured.points.mapNotNull { it.value }, attributes.unit),
      )
    }
    if (isNumeric(points, numericSeries(points, endMs))) {
      val unit = entity?.unit
      val values = points.map { it.ts.toEpochMilliseconds() to it.state.toFloatOrNull() }
      val held = values + (endMs to values.last().second)
      charts.getOrPut(unit) { mutableListOf() } +=
        SeriesLine(i, held, stepped = false, setPoint = false) to false
      return@mapIndexed SeriesRow(
        one,
        SeriesKind.Line,
        valueRange(values.mapNotNull { it.second }, unit),
      )
    }
    bars += StateBar(i, one.entityId, stateRuns(points, endMs))
    SeriesRow(one, SeriesKind.Bar, null)
  }
  return CombinedHistory(
    startMs,
    endMs,
    charts.map { (unit, lines) ->
      UnitChart(unit, lines.map { it.first }, percentage = lines.all { it.second })
    },
    bars,
    rows,
  )
}

/** [points] from [startMs] on, led by the value that held as the window opened. */
private fun inWindow(points: List<HistoryPoint>, startMs: Long, endMs: Long): List<HistoryPoint> {
  val (before, inside) =
    points
      .filter { it.ts.toEpochMilliseconds() <= endMs }
      .partition { it.ts.toEpochMilliseconds() <= startMs }
  val held = before.lastOrNull()?.copy(ts = Instant.fromEpochMilliseconds(startMs))
  return listOfNotNull(held) + inside
}

/** [points] with repeats of one state joined, the last running to [endMs]. */
private fun stateRuns(points: List<HistoryPoint>, endMs: Long): List<StateRun> {
  val changes = points.filterIndexed { i, point -> i == 0 || points[i - 1].state != point.state }
  return changes.mapIndexed { i, point ->
    StateRun(
      point.ts.toEpochMilliseconds(),
      changes.getOrNull(i + 1)?.ts?.toEpochMilliseconds() ?: endMs,
      point.state,
    )
  }
}

private fun valueRange(values: List<Float>, unit: String?): String? {
  if (values.isEmpty()) return null
  val low = formatValue(values.min())
  val high = formatValue(values.max())
  val suffix = unit?.let { " $it" }.orEmpty()
  return if (low == high) low + suffix else "$low to $high$suffix"
}

private val EntityState.unit: String?
  get() = attributes["unit_of_measurement"]?.primitiveOrNull?.contentOrNull

/** What colour a [StateBar] of [entity] draws [state] in: Home Assistant's. */
internal fun barColor(entity: EntityState?, state: String) =
  actionMode(state)?.let { HaStateColor.climateModeColor(it) }
    ?: HaStateColor.timelineFor(entity, state)
