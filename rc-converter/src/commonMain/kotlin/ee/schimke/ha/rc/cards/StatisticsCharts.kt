package ee.schimke.ha.rc.cards

import androidx.compose.ui.graphics.Color
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.StatisticPoint
import ee.schimke.ha.model.axisLabel
import ee.schimke.ha.model.statisticsFor
import ee.schimke.ha.model.statisticsRangeLabel
import ee.schimke.ha.model.statisticsRequest
import ee.schimke.ha.rc.HaNamedColor
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.components.HaStatisticsChartData
import ee.schimke.ha.rc.components.HaStatisticsSeries
import ee.schimke.ha.rc.components.stackedSeries
import ee.schimke.ha.rc.components.statisticsAxis
import ee.schimke.ha.rc.formatFixed
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/*
 * The `statistics-graph` card's chart from its config and the recorder's answer, as Home Assistant's
 * own card reads them: which statistic each entity shows, in which unit, on which axis.
 */

/** Everything a statistics card draws from [snapshot]: its entities, and its own answer. */
internal fun statisticsSignature(card: CardConfig, snapshot: HaSnapshot): String {
  val answer = statisticsRequest(card.raw)?.let(snapshot::statisticsFor)
  return "${cardDataSignature(cardEntityIds(card), snapshot)}|${answer.hashCode()}"
}

/** Home Assistant's own graph colours, for a chart with several series. */
private val SERIES_COLORS =
  listOf(
    Color(0xFF4269D0),
    Color(0xFFF4BD4A),
    Color(0xFFFF725C),
    Color(0xFF6CC5B0),
    Color(0xFFA463F2),
    Color(0xFFFF8AB7),
    Color(0xFF9C6B4E),
    Color(0xFF97BBF5),
  )

/** The colour of a statistic with no entity behind it, such as a supplier's imported meter. */
internal val EXTERNAL_STATISTIC_COLOR = SERIES_COLORS.first()

private class GraphRow(val id: String, val name: String?, val color: Color?)

private fun graphRows(card: CardConfig): List<GraphRow> =
  (card.raw["entities"] as? JsonArray).orEmpty().mapNotNull { row ->
    when (row) {
      is JsonPrimitive -> row.contentOrNull?.let { GraphRow(it, null, null) }
      is JsonObject ->
        row.string("entity")?.let {
          GraphRow(it, row.string("name"), HaNamedColor.resolve(row.string("color")))
        }
      else -> null
    }
  }

internal fun JsonObject.string(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.isTrue(key: String): Boolean =
  (this[key] as? JsonPrimitive)?.booleanOrNull == true

/** The unit [id]'s numbers are in: the recorder's, else its entity's. */
internal fun CardStatistics?.unitOf(id: String, snapshot: HaSnapshot): String? =
  if (this != null && id in info) info.getValue(id).unit?.takeIf { it.isNotBlank() }
  else snapshot.states[id]?.attributes?.string("unit_of_measurement")

internal fun CardStatistics?.nameOf(id: String, snapshot: HaSnapshot): String =
  snapshot.states[id]?.attributes?.string("friendly_name") ?: this?.info?.get(id)?.name ?: id

/** Whether [id] is a meter, which is read by how much it counted, not by its level. */
internal fun CardStatistics?.counts(id: String): Boolean {
  this?.info?.get(id)?.let {
    return it.counts
  }
  val points = this?.buckets?.get(id).orEmpty().filterNotNull()
  return points.isNotEmpty() &&
    points.all { it.mean == null } &&
    points.any { it.sum != null || it.change != null }
}

/** The [type] of statistic in each bucket of [points], null where there is none. */
internal fun statisticValues(points: List<StatisticPoint?>, type: String): List<Double?> =
  when (type) {
    "min" -> points.map { it?.min }
    "max" -> points.map { it?.max }
    "state" -> points.map { it?.state }
    // A meter's running total means little by itself; its rise over the window is what shows.
    "sum" -> {
      val first = points.firstNotNullOfOrNull { it?.sum } ?: 0.0
      points.map { p -> p?.sum?.minus(first) }
    }
    "change" ->
      if (points.any { it?.change != null }) points.map { it?.change }
      else {
        var last: Double? = null
        points.map { p -> p?.sum?.let { sum -> (sum - (last ?: sum)).also { last = sum } } }
      }
    else -> points.map { it?.mean }
  }

private fun List<Double?>.floats(): List<Float?> = map { it?.toFloat() }

/** Where each bucket's segment of a stack ends, away from zero. */
private fun HaStatisticsSeries.outerEnds(): List<Float?> =
  low.orEmpty().zip(high.orEmpty()).mapIndexed { i, (from, to) ->
    if ((values.getOrNull(i) ?: 0f) < 0f) from else to
  }

/** What [card] draws from [snapshot]. */
internal fun statisticsChart(card: CardConfig, snapshot: HaSnapshot): HaStatisticsChartData {
  val raw = card.raw
  val request = statisticsRequest(raw)
  val answer = request?.let(snapshot::statisticsFor)
  val type = raw.string("chart_type") ?: "line"
  val bars = type.startsWith("bar")
  val stacked = type.endsWith("-stack") || (bars && raw.isTrue("stack"))
  val rows = graphRows(card)
  val configured = configuredTypes(card)
  val units = mutableListOf<String?>()
  val plain = mutableListOf<HaStatisticsSeries>()
  val shown = rows.map { row ->
    val points = answer?.buckets?.get(row.id).orEmpty()
    row to seriesTypes(points, configured, answer.counts(row.id), bars || stacked)
  }
  val several = shown.sumOf { (_, types) -> types.size } > 1
  for ((row, types) in shown) {
    val points = answer?.buckets?.get(row.id).orEmpty()
    val unit = answer.unitOf(row.id, snapshot)
    val axis = units.indexOf(unit).takeIf { it >= 0 } ?: units.size.also { units += unit }
    val name = row.name ?: answer.nameOf(row.id, snapshot)
    for (statistic in types) {
      val banded = statistic == MEAN_WITH_RANGE
      val values = statisticValues(points, if (banded) "mean" else statistic)
      val low = if (banded) statisticValues(points, "min") else null
      val high = if (banded) statisticValues(points, "max") else null
      val entity = snapshot.states[row.id]
      plain +=
        HaStatisticsSeries(
          name = if (types.size > 1) "$name · $statistic" else name,
          summary = summary(statistic, values, low, high, unit, snapshot.precisionOf(row.id)),
          color =
            row.color
              ?: when {
                several -> SERIES_COLORS[plain.size % SERIES_COLORS.size]
                entity == null -> EXTERNAL_STATISTIC_COLOR
                else -> HaStateColor.activeFor(entity)
              },
          values = values.floats(),
          low = low?.floats(),
          high = high?.floats(),
          axis = axis,
        )
    }
  }
  val series =
    if (!stacked) plain
    else {
      // Each unit stacks by itself. A stacked line runs along the end of its
      // segment away from zero: the top, or the bottom of a negative one.
      val byAxis =
        units.indices.associateWith { a ->
          ArrayDeque(stackedSeries(plain.filter { it.axis == a }))
        }
      plain
        .map { byAxis.getValue(it.axis).removeFirst() }
        .map { if (bars) it else it.copy(values = it.outerEnds(), low = null, high = null) }
    }
  val axes =
    units.indices.map { a ->
      val on = series.filter { it.axis == a }
      val meter =
        rows.zip(shown).any { (row, types) ->
          units[a] == answer.unitOf(row.id, snapshot) && types.second.all { it in METER_TYPES }
        }
      statisticsAxis(
        on
          .flatMap { s ->
            // A stacked bar reaches its segment's ends; any other bar and line its own values.
            (if (stacked && bars) emptyList() else s.values) + s.low.orEmpty() + s.high.orEmpty()
          }
          .filterNotNull(),
        fromZero = bars || meter,
      )
    }
  return HaStatisticsChartData(
    title = raw.string("title"),
    rangeLabel = request?.let { statisticsRangeLabel(it, answer) }.orEmpty(),
    series = series,
    axes = axes,
    bars = bars,
    stacked = stacked && bars,
    timeLabels = answer?.let(::timeLabels).orEmpty(),
    showLegend = !raw.isTrue("hide_legend"),
  )
}

/** The first, middle and last bucket's time; fewer when there are fewer buckets. */
private fun timeLabels(answer: CardStatistics): List<String> {
  val last = answer.starts.lastIndex
  // The middle label stands mid-axis, which is a bucket's own place only when their count is odd.
  return listOf(0, (last + 1) / 2, last).distinct().filter { it >= 0 }.map(answer::axisLabel)
}

private const val MEAN_WITH_RANGE = "mean with range"
private val METER_TYPES = setOf("change", "sum")
private val STATISTIC_TYPES = setOf("mean", "min", "max", "sum", "state", "change")

internal fun configuredTypes(card: CardConfig): List<String> =
  when (val types = card.raw["stat_types"]) {
      is JsonPrimitive -> listOfNotNull(types.contentOrNull)
      is JsonArray -> types.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
      else -> emptyList()
    }
    .filter { it in STATISTIC_TYPES }
    .distinct()

/**
 * The series one statistic draws. Without `stat_types` a meter shows what it counted and a
 * measurement its mean over its range; a mean asked for along with its lowest and highest is drawn
 * so too. Bars and stacks have no place for a range, so there the mean stands for all three.
 */
private fun seriesTypes(
  points: List<StatisticPoint?>,
  configured: List<String>,
  counts: Boolean,
  noRange: Boolean,
): List<String> {
  val asked = configured.ifEmpty { if (counts) listOf("change") else listOf("mean", "min", "max") }
  val has = asked.filter { type -> statisticValues(points, type).any { it != null } }
  if (has.isEmpty()) return asked.take(1)
  if (!has.containsAll(RANGE_TYPES)) return has
  return listOf(if (noRange) "mean" else MEAN_WITH_RANGE) + (has - RANGE_TYPES)
}

private val RANGE_TYPES = setOf("mean", "min", "max")

private fun summary(
  type: String,
  values: List<Double?>,
  low: List<Double?>?,
  high: List<Double?>?,
  unit: String?,
  precision: Int?,
): String {
  val numbers = values.filterNotNull()
  if (numbers.isEmpty()) return "No data"
  val suffix = unitSuffix(unit)
  val from = low.orEmpty().filterNotNull().minOrNull() ?: numbers.min()
  val to = high.orEmpty().filterNotNull().maxOrNull() ?: numbers.max()
  // One precision for all of a line's numbers.
  fun text(value: Double) = statisticNumber(value, precision, listOf(value, from, to))
  return when (type) {
    "change" -> text(numbers.sum()) + suffix
    "sum",
    "state" -> text(numbers.last()) + suffix
    "min" -> "lowest ${text(from)}$suffix"
    "max" -> "highest ${text(to)}$suffix"
    else -> "avg ${text(numbers.average())}$suffix · ${text(from)} – ${text(to)}"
  }
}

private fun unitSuffix(unit: String?): String =
  when (unit) {
    null -> ""
    "%" -> "%"
    else -> " $unit"
  }

/** The decimals Home Assistant shows [id] with, where its owner or integration chose them. */
internal fun HaSnapshot.precisionOf(id: String): Int? = devices[id]?.displayPrecision

/**
 * [value] with the entity's own [precision], else with the decimals the largest of the numbers it
 * is read [among] calls for: 856, 21.5, 0.34.
 */
internal fun statisticNumber(value: Double, precision: Int?, among: List<Double>): String {
  val size = among.maxOfOrNull { abs(it) } ?: abs(value)
  val decimals =
    precision
      ?: when {
        size >= 99.95 -> 0
        size >= 9.995 -> 1
        else -> 2
      }
  val text = formatFixed(value, decimals)
  val short = if ('.' in text) text.trimEnd('0').trimEnd('.') else text
  if (short == "-0") return "0"
  // Thousands are set apart, so a year's energy reads at a glance.
  val whole = short.substringBefore('.').removePrefix("-")
  if (whole.length < 5) return short
  val grouped = whole.reversed().chunked(3).joinToString(",").reversed()
  return short.replaceFirst(whole, grouped)
}
