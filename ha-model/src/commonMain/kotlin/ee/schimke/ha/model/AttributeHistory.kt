package ee.schimke.ha.model

import kotlin.math.roundToInt
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * The history of an entity whose state is a mode rather than a reading. A thermostat's state is
 * `heat` all winter; what changed is in its attributes, so its history charts those, as Home
 * Assistant's own more-info does.
 */

/** One attribute's values over time. */
data class HistoryLine(
  /** What the line shows (`Current`, `Target`), for a legend; null when it needs none. */
  val label: String?,
  /** Oldest first; a null value is a gap (the entity was unavailable, or had no such value). */
  val points: List<HistoryValue>,
  /** A set point someone chose, held until the next, rather than a measurement. */
  val setPoint: Boolean = false,
)

data class HistoryValue(val ts: Instant, val value: Float?)

/** When a climate device or humidifier was doing one thing (`heating`), as its [spans]. */
data class HistoryActivity(val action: String, val spans: List<HistorySpan>) {
  val totalMs: Long
    get() = spans.sumOf { (it.end - it.start).inWholeMilliseconds }
}

data class HistorySpan(val start: Instant, val end: Instant)

/** What to chart for an entity whose attributes hold its readings. */
data class AttributeHistory(
  val lines: List<HistoryLine>,
  val unit: String,
  /** True for a share of the whole (a brightness, a position), charted on a 0 to 100 axis. */
  val percentage: Boolean,
  val activities: List<HistoryActivity>,
)

/**
 * The attributes [attributeHistory] reads for [entityId]'s domain; empty when its state is enough.
 */
fun historyAttributes(entityId: String): Set<String> = charted(entityId)?.attributes.orEmpty()

/** Only the attributes [attributeHistory] reads, so a week of history holds nothing else. */
fun historyAttributesOf(entityId: String, attributes: JsonObject): JsonObject {
  val keep = historyAttributes(entityId)
  return JsonObject(attributes.filterKeys { it in keep })
}

/**
 * [points] as lines of [entityId]'s attributes, the last value held to [end]. Null when the
 * entity's state is what to chart, or when no point carries one of its attributes (a cover that
 * doesn't report its position). [temperatureUnit] is the unit its temperatures are in.
 */
fun attributeHistory(
  entityId: String,
  points: List<HistoryPoint>,
  temperatureUnit: String,
  end: Instant,
): AttributeHistory? {
  val charted = charted(entityId) ?: return null
  val last = points.lastOrNull() ?: return null
  val held = if (last.ts < end) points + last.copy(ts = end) else points
  val lines =
    charted.lines.mapNotNull { line ->
      val values = held.map { HistoryValue(it.ts, line.valueOf(it)) }
      if (values.all { it.value == null }) null else HistoryLine(line.label, values, line.setPoint)
    }
  if (lines.isEmpty()) return null
  // An off light has no brightness, which reads as 0; one that never reported any (an on/off light)
  // has nothing to chart.
  if (charted.offIsZero && points.none { charted.lines.single().read(it) != null }) return null
  return AttributeHistory(
    lines = lines,
    unit = if (charted.temperature) temperatureUnit else "%",
    percentage = charted.percentage,
    activities = charted.action?.let { activities(held, it) }.orEmpty(),
  )
}

/** The mean of [points] weighted by how long each value held; null when there are none. */
fun heldAverage(points: List<HistoryValue>): Float? {
  var sum = 0.0
  var held = 0L
  points.zipWithNext { a, b ->
    val value = a.value ?: return@zipWithNext
    val ms = (b.ts - a.ts).inWholeMilliseconds
    sum += value.toDouble() * ms
    held += ms
  }
  return if (held > 0) (sum / held).toFloat() else points.firstNotNullOfOrNull { it.value }
}

private fun activities(points: List<HistoryPoint>, attribute: String): List<HistoryActivity> {
  val spans = linkedMapOf<String, MutableList<HistorySpan>>()
  var openedAt: Instant? = null
  var current: String? = null
  fun close(at: Instant) {
    val action = current ?: return
    openedAt?.let { spans.getOrPut(action) { mutableListOf() } += HistorySpan(it, at) }
  }
  for (point in points) {
    val action =
      (point.attributes[attribute] as? JsonPrimitive)?.contentOrNull?.takeIf { it !in AT_REST }
    if (action == current) continue
    close(point.ts)
    current = action
    openedAt = point.ts
  }
  points.lastOrNull()?.let { close(it.ts) }
  return spans
    .map { (action, list) -> HistoryActivity(action, list) }
    .sortedByDescending {
      it.totalMs
    }
}

/** `hvac_action` / humidifier `action` values that mean the device is doing nothing. */
private val AT_REST = setOf("off", "idle")

private class ChartedLine(
  val attribute: String,
  val label: String?,
  val setPoint: Boolean = false,
  val scale: Float = 1f,
  val offIsZero: Boolean = false,
) {
  fun read(point: HistoryPoint): Float? =
    (point.attributes[attribute] as? JsonPrimitive)
      ?.contentOrNull
      ?.toFloatOrNull()
      ?.takeIf { it.isFinite() }
      ?.let { if (scale == 1f) it else (it * scale).roundToInt().toFloat() }

  fun valueOf(point: HistoryPoint): Float? =
    if (offIsZero && point.state == "off") 0f else read(point)
}

private class Charted(
  val lines: List<ChartedLine>,
  val action: String? = null,
  val temperature: Boolean = false,
  val percentage: Boolean = false,
) {
  val offIsZero: Boolean = lines.any { it.offIsZero }
  val attributes: Set<String> = lines.mapTo(mutableSetOf()) { it.attribute } + setOfNotNull(action)
}

private val TEMPERATURES =
  listOf(
    ChartedLine("current_temperature", "Current"),
    ChartedLine("temperature", "Target", setPoint = true),
    ChartedLine("target_temp_low", "Target low", setPoint = true),
    ChartedLine("target_temp_high", "Target high", setPoint = true),
  )

private val POSITION =
  Charted(listOf(ChartedLine("current_position", label = null)), percentage = true)

private val CHARTED: Map<String, Charted> =
  mapOf(
    "climate" to Charted(TEMPERATURES, action = "hvac_action", temperature = true),
    "water_heater" to Charted(TEMPERATURES, temperature = true),
    "humidifier" to
      Charted(
        listOf(
          ChartedLine("current_humidity", "Current"),
          ChartedLine("humidity", "Target", setPoint = true),
        ),
        action = "action",
      ),
    "weather" to Charted(listOf(ChartedLine("temperature", label = null)), temperature = true),
    "cover" to POSITION,
    "valve" to POSITION,
    "light" to
      Charted(
        listOf(ChartedLine("brightness", label = null, scale = 100f / 255f, offIsZero = true)),
        percentage = true,
      ),
    "fan" to
      Charted(
        listOf(ChartedLine("percentage", label = null, offIsZero = true)),
        percentage = true,
      ),
  )

private fun charted(entityId: String): Charted? = CHARTED[entityId.substringBefore('.', "")]
