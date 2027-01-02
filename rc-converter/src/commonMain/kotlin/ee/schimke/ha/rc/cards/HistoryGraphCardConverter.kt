package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.arrayOrNull
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.LocalHaClock
import ee.schimke.ha.rc.SystemHaClock
import ee.schimke.ha.rc.TemplateHaClock
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.components.HISTORY_PLOT_HEIGHT_DP
import ee.schimke.ha.rc.components.HaHistoryGraphData
import ee.schimke.ha.rc.components.HaHistoryGraphRow
import ee.schimke.ha.rc.components.HaStateRun
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.STATE_BAR_HEIGHT_DP
import ee.schimke.ha.rc.components.placeholderTitle
import ee.schimke.ha.rc.design.DesignedCardConverter
import ee.schimke.ha.rc.formatFixed
import ee.schimke.ha.rc.formatState
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `history-graph` card. Renders one sparkline per entity using the snapshot's `history[entityId]`.
 * Per-row summary text is bound to `<entity>.state`; each sample is bound to
 * `<entity>.numeric.<index>` so a host can push the next window of values without re-encoding the
 * document. The y-axis range is fixed at encode time from the captured samples — values that drift
 * well outside the initial range will clip to the canvas, in which case the host should re-encode.
 */
class HistoryGraphCardConverter : DesignedCardConverter() {
  override val cardType: String = CardTypes.HISTORY_GRAPH

  // Baked, non-bindable content (see CardConverter.dataSignature):
  // re-encode when any referenced entity's snapshot data moves.
  override fun dataSignature(card: CardConfig, snapshot: HaSnapshot): String =
    cardDataSignature(cardEntityIds(card), snapshot)

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int {
    val ids = entityIds(card)
    val title = if (card.raw["title"] != null) 24 else 0
    val lines = ids.count { SeriesDesign.hasData(snapshot, it) }
    val bars = ids.count { StateHistory.hasBar(snapshot.history[it].orEmpty()) }
    val graphed = lines + bars
    // No series has a graph: one empty-state message plus a line of names.
    if (ids.isNotEmpty() && graphed == 0) return title + 16 + 44 + 20
    // Per graphed row: ~24 dp of label and spacing over the trace; ~22 dp per empty row (label
    // only), + range label + padding.
    val graphedRow = 24 + HISTORY_PLOT_HEIGHT_DP
    val rows =
      if (graphed == 0) graphedRow else graphedRow * lines + (24 + STATE_BAR_HEIGHT_DP) * bars
    return title + 16 + rows + 22 * (ids.size - graphed) + 20
  }

  /**
   * A history graph renders from a card design: per row, the entity's [EntityDesign] properties
   * (accent) and whether it has a line ([SeriesDesign]) or a bar of states ([StateHistory]); plus
   * the row count and whether there is a title. Whether every row has neither (the card-level empty
   * state) follows from those. Names (`<slot>.name`, a row's `name:` else its friendly name),
   * summaries (`<slot>.summary`), samples, ranges, the title, the range label (`card.range`) and
   * the empty-state message (`card.empty`) are bindings.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? {
    if (!TEMPLATE_CONFIG_KEYS.containsAll(card.raw.keys)) return null
    val ids = entityIds(card)
    if (ids.isEmpty() || ids.size != (card.raw["entities"] as? JsonArray)?.size) return null
    var ok = true
    val properties = DesignProperties.build {
      enum(HAS_TITLE, if (card.raw["title"] != null) 1 else 0)
      enum(EntityDesign.COUNT, ids.size)
      ids.forEachIndexed { i, id ->
        with(EntityDesign) { if (!entity("e$i.", id, null, snapshot)) ok = false }
        enum("e$i.${SeriesDesign.HAS_DATA}", graphKind(snapshot, id))
      }
    }
    return properties.takeIf { ok }
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? {
    val count = properties[EntityDesign.COUNT]?.toIntOrNull() ?: return null
    val entities =
      (0 until count).map { i -> EntityDesign.templateEntity(properties, "e$i.", i) ?: return null }
    val card =
      CardConfig(
        type = cardType,
        raw =
          buildJsonObject {
            put("type", cardType)
            if (properties[HAS_TITLE] == "1") put("title", placeholderTitle(0))
            putJsonArray("entities") { entities.forEach { add(it.entityId) } }
          },
      )
    val history =
      entities.withIndex().associate { (i, e) ->
        e.entityId to
          when (properties["e$i.${SeriesDesign.HAS_DATA}"]) {
            STATE_BAR.toString() -> listOf(HistoryPoint(TemplateHaClock.now(), "state"))
            else ->
              SeriesDesign.placeholderHistory(properties["e$i.${SeriesDesign.HAS_DATA}"] == "1")
          }
      }
    return DesignTemplateInput(
      card,
      HaSnapshot(states = entities.associateBy { it.entityId }, history = history),
    )
  }

  override fun designBindings(card: CardConfig, snapshot: HaSnapshot): CardSnapshotBindings =
    designBindings(card, snapshot, SystemHaClock)

  /** [clock] is where a state bar's window ends, the same one [historyData] reads. */
  override fun designBindings(
    card: CardConfig,
    snapshot: HaSnapshot,
    clock: HaClock,
  ): CardSnapshotBindings {
    val ids = entityIds(card)
    val strings = buildMap {
      put("card.range", historyRangeLabel(card))
      put("card.empty", historyEmptyLabel(card))
      val names = historyRowNames(card, snapshot)
      ids.forEachIndexed { i, id ->
        val slot = CardDesignSlots.slotId(CardDesignSlots.domainOf(id), i)
        put("$slot.summary", summarise(id, snapshot))
        put("$slot.name", names[i])
      }
    }
    return CardSnapshotBindings(
      strings,
      emptyMap(),
      emptyMap(),
      SeriesDesign.slotBindings(ids, snapshot) +
        ids.flatMapIndexed { i, id ->
          val slot = CardDesignSlots.slotId(CardDesignSlots.domainOf(id), i)
          StateHistory.bindings(slot, stateRuns(card, snapshot, id, clock)).toList()
        },
    )
  }

  /** What [card] shows: its title, range and a row per entity with its history. */
  @Composable
  internal fun historyData(card: CardConfig, snapshot: HaSnapshot): HaHistoryGraphData {
    val title = card.raw["title"]?.primitiveOrNull?.content
    val ids = entityIds(card)
    val clock = LocalHaClock.current

    val names = historyRowNames(card, snapshot)
    val rows = ids.mapIndexed { i, id ->
      val entity = snapshot.states[id]
      val name = names[i]
      val history = snapshot.history[id].orEmpty()
      val numeric = history.mapNotNull { it.state.toFloatOrNull() }
      HaHistoryGraphRow(
        entityId = id,
        name = name,
        // Its own binding, not `<id>.state`: the summary describes the history, not the state.
        summary = LiveValues.named(id, "summary", summarise(id, snapshot)),
        accent = HaStateColor.activeFor(entity),
        points = numeric,
        stateRuns = stateRuns(card, snapshot, id, clock),
      )
    }

    return HaHistoryGraphData(
      title = title,
      rangeLabel = historyRangeLabel(card),
      rows = rows,
      emptyLabel = historyEmptyLabel(card),
    )
  }
}

/** What a row draws, as its [SeriesDesign.HAS_DATA]: a line, a bar of states, or nothing. */
private fun graphKind(snapshot: HaSnapshot, id: String): Int =
  when {
    SeriesDesign.hasData(snapshot, id) -> 1
    StateHistory.hasBar(snapshot.history[id].orEmpty()) -> STATE_BAR
    else -> 0
  }

/** [id]'s state bar over the card's window, which ends now. */
private fun stateRuns(
  card: CardConfig,
  snapshot: HaSnapshot,
  id: String,
  clock: HaClock,
): List<HaStateRun> {
  val end = clock.now()
  val start = end - (hoursToShow(card) * 3600).seconds
  return StateHistory.runs(snapshot.history[id].orEmpty(), snapshot.states[id], start, end)
}

/** The row's text at the right: a line's range, or the state a bar ends in. */
private fun summarise(id: String, snapshot: HaSnapshot): String {
  val points = snapshot.history[id].orEmpty()
  if (points.isEmpty()) return "no data"
  val numeric = points.mapNotNull { it.state.toDoubleOrNull() }
  if (numeric.isEmpty()) {
    val last = points.maxBy { it.ts }.state
    return snapshot.states[id]?.let { formatState(it, snapshot) } ?: last
  }
  val min = numeric.min()
  val max = numeric.max()
  val fmt: (Double) -> String = { d -> decimalText(d, 1) }
  return "${fmt(min)} – ${fmt(max)} (${points.size})"
}

private fun entityIds(card: CardConfig): List<String> = entityRows(card).map { it.first }

/** Each `entities:` row as its entity id and its own `name:`, when it sets a plain string one. */
private fun entityRows(card: CardConfig): List<Pair<String, String?>> {
  val arr: JsonArray = card.raw["entities"]?.arrayOrNull ?: return emptyList()
  return arr.mapNotNull { el ->
    when (el) {
      is JsonPrimitive -> el.content to null
      is JsonObject ->
        el["entity"]?.primitiveOrNull?.content?.let { id ->
          id to (el["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
      else -> null
    }
  }
}

/**
 * Each row's display name, in row order. As in Home Assistant's history-graph card, a row's own
 * `name:` wins; otherwise the entity's `friendly_name`, else its id. Nothing is stripped from
 * either.
 */
internal fun historyRowNames(card: CardConfig, snapshot: HaSnapshot): List<String> =
  entityRows(card).map { (id, name) ->
    name
      ?: snapshot.states[id]?.attributes?.get("friendly_name")?.primitiveOrNull?.contentOrNull
      ?: id
  }

/**
 * The keys a card may have and still have a design. Each line is drawn over its own range, so the
 * limits of a shared y-axis (`min_y_axis`, `max_y_axis`, `fit_y_data`) change nothing it draws.
 */
private val TEMPLATE_CONFIG_KEYS =
  setOf(
    "type",
    "title",
    "entities",
    "hours_to_show",
    "min_y_axis",
    "max_y_axis",
    "fit_y_data",
  )
/** [SeriesDesign.HAS_DATA] of a row that draws a bar of states. */
private const val STATE_BAR = 2
private const val HAS_TITLE = "has_title"
private const val DEFAULT_HOURS = 24.0

private fun hoursToShow(card: CardConfig): Double =
  card.raw["hours_to_show"]?.primitiveOrNull?.contentOrNull?.toDoubleOrNull()?.takeIf { it > 0 }
    ?: DEFAULT_HOURS

/**
 * The card's subtitle: "Last 24 hours", "Last 7 days", "Last 2 weeks". Shared with the `sensor`
 * card, whose graph window is the same `hours_to_show` key with the same default of 24.
 */
internal fun historyRangeLabel(card: CardConfig): String =
  historyWindow(hoursToShow(card)).replaceFirstChar { it.uppercase() }

/** The card-level empty state: "No history in the last 2 days". */
internal fun historyEmptyLabel(card: CardConfig): String =
  "No history in the ${historyWindow(hoursToShow(card))}"

/**
 * `hours_to_show` as words, lower case: "last 6 hours", "last 7 days", "last 2 weeks".
 *
 * Under 48 hours reads in hours ("last 24 hours", "last 36 hours"); whole days from 2 up read in
 * days ("last 2 days", "last 7 days", "last 30 days") unless they are 2 or more whole weeks ("last
 * 2 weeks"); anything else stays in hours ("last 50 hours"), and under an hour in minutes.
 */
internal fun historyWindow(hours: Double): String {
  fun plural(n: Long, unit: String) = if (n == 1L) "last $unit" else "last $n ${unit}s"
  val wholeHours = hours.toLong()
  return when {
    hours < 1 -> plural((hours * 60).roundToLong().coerceAtLeast(1), "minute")
    hours != wholeHours.toDouble() -> "last ${formatFixed(hours, 1)} hours"
    wholeHours < 48 || wholeHours % 24 != 0L -> plural(wholeHours, "hour")
    (wholeHours / 24) % 7 == 0L && wholeHours / 24 >= 14 -> plural(wholeHours / 168, "week")
    else -> plural(wholeHours / 24, "day")
  }
}
