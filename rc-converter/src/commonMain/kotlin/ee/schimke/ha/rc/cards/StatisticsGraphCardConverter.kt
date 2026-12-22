package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.StatisticInfo
import ee.schimke.ha.model.StatisticPoint
import ee.schimke.ha.model.StatisticsPeriod
import ee.schimke.ha.model.statisticsFor
import ee.schimke.ha.model.statisticsRequest
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.components.CARD_BINDING_PREFIX
import ee.schimke.ha.rc.components.HaHistoryGraphData
import ee.schimke.ha.rc.components.HaHistoryGraphRow
import ee.schimke.ha.rc.components.HaStatisticsChartData
import ee.schimke.ha.rc.components.HaStatisticsSeries
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.placeholderTitle
import ee.schimke.ha.rc.components.statisticsChartBindings
import ee.schimke.ha.rc.components.statisticsPlotHeightDp
import ee.schimke.ha.rc.design.DesignedCardConverter
import kotlin.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `statistics-graph` card: what Home Assistant's recorder kept of each entity over `days_to_show`,
 * as a chart with a value scale and dates ([statisticsChart]).
 *
 * Reads its own answer in `HaSnapshot.cardStatistics`, which the host loads for
 * [statisticsRequest], falling back to the per-entity `HaSnapshot.statistics`.
 */
class StatisticsGraphCardConverter : DesignedCardConverter() {
  override val cardType: String = CardTypes.STATISTICS_GRAPH

  // Baked, non-bindable content (see CardConverter.dataSignature): which buckets have values is
  // the document's structure, so new statistics re-encode it.
  override fun dataSignature(card: CardConfig, snapshot: HaSnapshot): String =
    statisticsSignature(card, snapshot)

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int {
    val data = statisticsChart(card, snapshot)
    val title = if (data.title != null) 28 else 0
    val legend = if (data.showLegend) 22 * data.series.size.coerceAtLeast(1) else 0
    val plots = data.axes.size.coerceAtLeast(1)
    return 20 + title + 16 + legend + plots * (statisticsPlotHeightDp(plots) + 6) + 20
  }

  /**
   * The chart renders from a card design where its entities do ([EntityDesign]). Structure is what
   * the plot is made of: the chart's kind, how many buckets there are, and for each entity which
   * plot it is on, whether it is a meter, whether it has a range, and which buckets have values.
   * The values, scales, dates, names and summaries are bindings.
   *
   * A statistic with no entity behind it, a row with its own colour, and several statistics of one
   * entity beyond its mean and range keep the converter.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? {
    if (!TEMPLATE_CONFIG_KEYS.containsAll(card.raw.keys)) return null
    val ids = entityIds(card)
    if (ids.isEmpty() || ids.size != (card.raw["entities"] as? JsonArray)?.size) return null
    if (ids.distinct().size != ids.size) return null
    // The template is drawn in the default colours.
    if ((card.raw["entities"] as JsonArray).any { (it as? JsonObject)?.string("color") != null })
      return null
    val data = statisticsChart(card, snapshot)
    if (data.series.size != ids.size) return null
    val types = configuredTypes(card)
    var ok = true
    val properties = DesignProperties.build {
      enum(HAS_TITLE, if (data.title != null) 1 else 0)
      enum(EntityDesign.COUNT, ids.size)
      card.raw.string("chart_type")?.takeIf { it != "line" }?.let { string(CHART, it) }
      if (data.stacked) enum(STACKED, 1)
      if (!data.showLegend) enum(HIDE_LEGEND, 1)
      if (types.isNotEmpty()) string(STAT_TYPES, types.joinToString("+"))
      enum(TIMES, data.timeLabels.size)
      ids.forEachIndexed { i, id ->
        with(EntityDesign) { if (!entity("e$i.", id, null, snapshot)) ok = false }
        val series = data.series[i]
        enum("e$i.$AXIS", series.axis)
        if (isMeter(card, snapshot, id)) enum("e$i.$METER", 1)
        if (series.low != null && !data.stacked) enum("e$i.$RANGE", 1)
        // A value below zero keeps a lone series off the style's own bars.
        if (data.bars && series.values.any { it != null && it < 0f }) enum("e$i.$SIGNED", 1)
        string("e$i.$PRESENT", presence(series.values))
      }
    }
    return properties.takeIf { ok }
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? {
    val count = properties[EntityDesign.COUNT]?.toIntOrNull() ?: return null
    val entities =
      (0 until count).map { i -> EntityDesign.templateEntity(properties, "e$i.", i) ?: return null }
    val types = properties[STAT_TYPES]?.split('+').orEmpty()
    val card =
      CardConfig(
        type = cardType,
        raw =
          buildJsonObject {
            put("type", cardType)
            if (properties[HAS_TITLE] == "1") put("title", placeholderTitle(0))
            putJsonArray("entities") { entities.forEach { add(it.entityId) } }
            properties[CHART]?.let { put("chart_type", it) }
            if (properties[STACKED] == "1") put("stack", true)
            if (properties[HIDE_LEGEND] == "1") put("hide_legend", true)
            if (types.isNotEmpty()) putJsonArray("stat_types") { types.forEach { add(it) } }
          },
      )
    val present = List(count) { i -> parsePresence(properties["e$i.$PRESENT"].orEmpty()) }
    val buckets = present.maxOf { it.size }
    val answer =
      CardStatistics(
        period = StatisticsPeriod.Hour,
        // No buckets, no dates; an empty graph of a known length still has them.
        starts =
          List(buckets.coerceAtLeast(properties[TIMES]?.toIntOrNull() ?: 0)) {
            Instant.fromEpochMilliseconds(it * 3_600_000L)
          },
        buckets =
          entities.withIndex().associate { (i, e) ->
            // A lone `min` or `max` is a value of its own; only all three draw a range.
            val range =
              properties["e$i.$RANGE"] == "1" ||
                types.any { it != "mean" } && !types.containsAll(listOf("mean", "min", "max"))
            val signed = properties["e$i.$SIGNED"] == "1"
            e.entityId to
              present[i].mapIndexed { k, has ->
                if (!has) null
                else {
                  val v = if (signed) -(k + 1.0) else k + 1.0
                  placeholderPoint(k, v, range)
                }
              }
          },
        info =
          entities.withIndex().associate { (i, e) ->
            e.entityId to
              StatisticInfo(
                unit = "u${properties["e$i.$AXIS"]}",
                counts = properties["e$i.$METER"] == "1",
              )
          },
      )
    val request = statisticsRequest(card.raw) ?: return null
    return DesignTemplateInput(
      card,
      HaSnapshot(
        states = entities.associateBy { it.entityId },
        cardStatistics = mapOf(request.key to answer),
      ),
    )
  }

  override fun designBindings(card: CardConfig, snapshot: HaSnapshot): CardSnapshotBindings {
    val data = statisticsChart(card, snapshot)
    val chart = statisticsChartBindings(data)
    val ids = entityIds(card)
    val slots = ids.mapIndexed { i, id -> CardDesignSlots.slotId(CardDesignSlots.domainOf(id), i) }
    // A narrow launcher widget draws a trend instead of the chart: its line, name and summary.
    val strings = buildMap {
      chart.strings.forEach { (name, value) -> put("$CARD_BINDING_PREFIX.$name", value) }
      slots.zip(data.series).forEach { (slot, series) ->
        put("$slot.name", series.name)
        put("$slot.summary", series.headline)
      }
    }
    val floats = buildMap {
      chart.floats.forEach { (name, value) -> put("$CARD_BINDING_PREFIX.$name", value) }
      slots.zip(data.series).forEach { (slot, series) ->
        putAll(SeriesDesign.bindings(slot, series.values.filterNotNull()))
      }
    }
    return CardSnapshotBindings(strings, emptyMap(), emptyMap(), floats)
  }

  /** What [card] shows. */
  internal fun chart(card: CardConfig, snapshot: HaSnapshot): HaStatisticsChartData =
    statisticsChart(card, snapshot)

  /** [card]'s series as a history graph's rows, for the trend a narrow cell shows instead. */
  @Composable
  internal fun trend(card: CardConfig, snapshot: HaSnapshot): HaHistoryGraphData {
    val data = statisticsChart(card, snapshot)
    val ids = entityIds(card)
    return HaHistoryGraphData(
      title = data.title,
      rangeLabel = data.rangeLabel,
      rows =
        data.series.mapIndexed { i, series ->
          // Several series of one entity don't line up with the entities; those have no bindings.
          val id = ids.getOrNull(i)?.takeIf { ids.size == data.series.size }
          HaHistoryGraphRow(
            entityId = id,
            name = series.name,
            summary = LiveValues.named(id, "summary", series.headline),
            accent = series.color,
            points = series.values.filterNotNull(),
          )
        },
    )
  }
}

/** The first figure of a series' summary, which a narrow cell has room for: "avg 8.3 °C". */
private val HaStatisticsSeries.headline: String
  get() = summary.substringBefore(" · ")

private fun isMeter(card: CardConfig, snapshot: HaSnapshot, id: String): Boolean =
  statisticsRequest(card.raw)?.let(snapshot::statisticsFor).counts(id)

private fun placeholderPoint(k: Int, v: Double, range: Boolean) =
  StatisticPoint(
    Instant.fromEpochMilliseconds(k * 3_600_000L),
    mean = v,
    min = if (range) v - 0.5 else null,
    max = if (range) v + 0.5 else null,
    sum = v,
    state = v,
    change = v,
  )

/** Which buckets have a value, as runs: "12", or "3.2.7" for 3 with, 2 without and 7 with. */
private fun presence(values: List<Float?>): String {
  val runs = mutableListOf<Int>()
  var has = true
  for (v in values) {
    if (runs.isEmpty()) runs += 0
    if ((v != null) != has) {
      has = !has
      runs += 0
    }
    runs[runs.lastIndex]++
  }
  return runs.joinToString(".")
}

private fun parsePresence(runs: String): List<Boolean> =
  runs.split('.').mapNotNull { it.toIntOrNull() }.flatMapIndexed { i, n -> List(n) { i % 2 == 0 } }

private fun entityIds(card: CardConfig): List<String> =
  (card.raw["entities"] as? JsonArray).orEmpty().mapNotNull {
    (it as? JsonPrimitive)?.content ?: (it as? JsonObject)?.string("entity")
  }

private val TEMPLATE_CONFIG_KEYS =
  setOf(
    "type",
    "title",
    "entities",
    "period",
    "stat_types",
    "chart_type",
    "days_to_show",
    "stack",
    "unit",
    "hide_legend",
    "energy_date_selection",
  )
private const val CHART = "chart"
private const val STACKED = "stacked"
private const val HIDE_LEGEND = "hide_legend"
private const val STAT_TYPES = "stat_types"
private const val TIMES = "times"
private const val AXIS = "axis"
private const val METER = "meter"
private const val RANGE = "range"
private const val SIGNED = "signed"
private const val PRESENT = "present"
private const val HAS_TITLE = "has_title"
