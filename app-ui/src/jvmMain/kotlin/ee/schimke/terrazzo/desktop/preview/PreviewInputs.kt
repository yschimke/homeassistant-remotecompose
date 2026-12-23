package ee.schimke.terrazzo.desktop.preview

import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.Locale
import ee.schimke.ha.model.StatisticInfo
import ee.schimke.ha.model.StatisticPoint
import ee.schimke.ha.model.cardStatistics
import ee.schimke.ha.model.statisticsRequests
import ee.schimke.ha.rc.FixedHaClock
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.room.HaArea
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** An input file the preview can't read, with what it should hold. */
internal class PreviewInputException(message: String) : IllegalArgumentException(message)

/** Home Assistant's states as a preview draws them, and the moment they were read. */
internal class PreviewStates(val snapshot: HaSnapshot, val clock: HaClock)

private val previewJson = Json {
  ignoreUnknownKeys = true
  isLenient = true
}

/** [text] as JSON; [what] names it in the error when it isn't. */
internal fun parsePreviewJson(text: String, what: String): JsonElement =
  try {
    previewJson.parseToJsonElement(text)
  } catch (e: IllegalArgumentException) {
    throw PreviewInputException("$what isn't JSON: ${e.message?.lineSequence()?.first()}")
  }

/**
 * A tool's answer without its wrapping, so an agent can save what a connector returned as it came:
 * `{"result": …}`, an MCP `{"content": [{"type": "text", "text": …}]}`, and JSON inside a string.
 */
private fun unwrap(element: JsonElement): JsonElement {
  if (element is JsonPrimitive && element.isString) {
    val inner = runCatching { previewJson.parseToJsonElement(element.content) }.getOrNull()
    return if (inner is JsonObject || inner is JsonArray) unwrap(inner) else element
  }
  if (element !is JsonObject) return element
  element["result"]?.let {
    return unwrap(it)
  }
  val content = (element["content"] as? JsonArray)?.singleOrNull() as? JsonObject
  return if (content?.get("type") == JsonPrimitive("text")) unwrap(content["text"]!!) else element
}

private val VIEW_TYPES = setOf("masonry", "panel", "sidebar", "sections")

/**
 * A dashboard config: bare (`views` at the top), or under `config` as an edit session holds it. One
 * view, or one card, is read as a dashboard of its own.
 */
internal fun parsePreviewDashboard(text: String): Dashboard {
  val given = unwrap(parsePreviewJson(text, "The dashboard")) as? JsonObject
  var root = given
  while (root != null && root["views"] == null) {
    root =
      listOf("config", "draft", "dashboard").firstNotNullOfOrNull { root?.get(it) as? JsonObject }
  }
  if (root == null && given != null) {
    fun dashboard(view: JsonObject) = JsonObject(mapOf("views" to JsonArray(listOf(view))))
    val type = (given["type"] as? JsonPrimitive)?.contentOrNull
    // A stack or a grid has `cards` too.
    val isView = given["cards"] is JsonArray && (type == null || type in VIEW_TYPES)
    if (given["sections"] is JsonArray || isView) root = dashboard(given)
    else if (type != null) root = dashboard(JsonObject(mapOf("cards" to JsonArray(listOf(given)))))
  }
  if (root == null) throw PreviewInputException("The dashboard has no `views` list.")
  return try {
    previewJson.decodeFromJsonElement(Dashboard.serializer(), root)
  } catch (e: IllegalArgumentException) {
    throw PreviewInputException("The dashboard can't be read: ${e.message}")
  }
}

/**
 * Entity states: the answer to [statesTemplates], or a list of Home Assistant's own state objects,
 * or a map of them by entity id.
 */
internal fun parsePreviewStates(text: String): PreviewStates {
  val root = unwrap(parsePreviewJson(text, "The states"))
  val entities: List<JsonObject> =
    when {
      root is JsonArray -> root.filterIsInstance<JsonObject>()
      root is JsonObject && root["entities"] is JsonArray ->
        (root["entities"] as JsonArray).filterIsInstance<JsonObject>()
      root is JsonObject ->
        root.mapNotNull { (id, state) ->
          (state as? JsonObject)?.let { JsonObject(mapOf("entity_id" to JsonPrimitive(id)) + it) }
        }
      else -> emptyList()
    }
  val states = entities.mapNotNull(::entityState).associateBy { it.entityId }
  if (states.isEmpty() && (root as? JsonObject)?.get("entities") == null)
    throw PreviewInputException(
      "The states hold no entity: expected `entity_id` and `state` objects, as --states-template asks for.",
    )
  val now = (root as? JsonObject)?.text("now")
  val areas = (root as? JsonObject)?.get("areas") as? JsonObject
  val devices = entities.mapNotNull { e -> e.text("entity_id")?.let { it to deviceInfo(e) } }
  return PreviewStates(
    HaSnapshot(
      states = states,
      locale = Locale("en", "GB"),
      devices = devices.filter { it.second != DeviceInfo() }.toMap(),
      temperatureUnit = (root as? JsonObject)?.text("temperature_unit"),
      areas =
        areas
          .orEmpty()
          .mapNotNull { (id, name) ->
            (name as? JsonPrimitive)?.contentOrNull?.let { id to HaArea(id, it) }
          }
          .toMap(),
    ),
    FixedHaClock(
      now?.let(::instantOrNull) ?: Clock.System.now(),
      now?.let(::zoneOf) ?: TimeZone.currentSystemDefault(),
    ),
  )
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun instantOrNull(text: String): Instant? = Instant.parseOrNull(text)

/** Home Assistant's own offset at the time the states were read, off its timestamp. */
private fun zoneOf(timestamp: String): TimeZone? =
  Regex("([+-])(\\d{2}):(\\d{2})$").find(timestamp)?.let { match ->
    val (sign, hours, minutes) = match.destructured
    val factor = if (sign == "-") -1 else 1
    FixedOffsetTimeZone(UtcOffset(factor * hours.toInt(), factor * minutes.toInt()))
  }

private fun entityState(entity: JsonObject): EntityState? {
  val id = entity.text("entity_id") ?: return null
  val attributes = entity["attributes"] as? JsonObject ?: JsonObject(emptyMap())
  // The template leaves a picture's address out, since it carries an access token; that there is
  // one still shapes the card.
  val hasPicture = (entity["has_picture"] as? JsonPrimitive)?.booleanOrNull == true
  return EntityState(
    entityId = id,
    state = entity.text("state") ?: return null,
    attributes =
      if (!hasPicture || "entity_picture" in attributes) attributes
      else JsonObject(attributes + ("entity_picture" to JsonPrimitive(WITHHELD_PICTURE))),
    lastChanged = entity.text("last_changed")?.let(::instantOrNull),
    lastUpdated =
      (entity.text("last_updated") ?: entity.text("last_changed"))?.let(::instantOrNull),
  )
}

private const val WITHHELD_PICTURE = "/withheld"

private fun deviceInfo(entity: JsonObject): DeviceInfo {
  // Its id, integration, manufacturer and model, in the template's order.
  val device =
    (entity["device"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull }
  return DeviceInfo(
    deviceId = device.getOrNull(0),
    integration = device.getOrNull(1),
    manufacturer = device.getOrNull(2),
    model = device.getOrNull(3),
    areaId = entity.text("area_id"),
    translationKey = entity.text("translation_key"),
    // The registry's precision isn't readable from a template; the rounded state shows it.
    // One no shorter than the state is either already at its precision or has none set, and then
    // only a long tail of digits tells them apart.
    displayPrecision =
      entity.text("precision")?.toIntOrNull()
        ?: entity.text("display")?.let { display ->
          decimals(display)?.takeIf { display != entity.text("state") || it <= LONGEST_PRECISION }
        },
  )
}

/** Several answers as one: every entity any of them holds, at the latest moment read. */
internal fun List<PreviewStates>.merged(): PreviewStates {
  val latest = maxBy { it.clock.now() }
  return PreviewStates(
    latest.snapshot.copy(
      states = fold(emptyMap()) { all, next -> all + next.snapshot.states },
      devices = fold(emptyMap()) { all, next -> all + next.snapshot.devices },
      areas = fold(emptyMap()) { all, next -> all + next.snapshot.areas },
      temperatureUnit =
        latest.snapshot.temperatureUnit ?: firstNotNullOfOrNull { it.snapshot.temperatureUnit },
    ),
    latest.clock,
  )
}

/** Everything a preview draws, from one file: the answer of the `get_preview_data` tool. */
internal class PreviewBundle(
  val dashboard: Dashboard,
  val states: PreviewStates,
  val history: Map<String, List<HistoryPoint>>,
  val statistics: PreviewStatistics,
  val forecasts: Map<String, JsonObject>,
)

/** The file behind the tool's link, or the tool's own answer, which holds the same under `data`. */
internal fun parsePreviewBundle(text: String): PreviewBundle {
  val answer = unwrap(parsePreviewJson(text, "The preview data")) as? JsonObject
  val data = answer?.get("data") as? JsonObject ?: answer
  val dashboard =
    data?.get("dashboard")
      ?: throw PreviewInputException(
        "The preview data holds no `dashboard`: save what get_preview_data's link gives, " +
          "or its whole answer when called with inline true.",
      )
  val states = parsePreviewStates(data.toString())
  return PreviewBundle(
    parsePreviewDashboard(dashboard.toString()),
    states,
    data["history"]?.let { parsePreviewHistory(it.toString(), states.clock.zone()) }.orEmpty(),
    data["history"]?.let { parsePreviewStatistics(it.toString(), states.clock.zone()) }
      ?: PreviewStatistics(),
    (data["forecasts"] as? JsonObject)
      .orEmpty()
      .mapNotNull { (id, byType) -> (byType as? JsonObject)?.let { id to it } }
      .toMap(),
  )
}

/** More decimals than Home Assistant gives a unit by default. */
private const val LONGEST_PRECISION = 3

/** The decimals of a rounded number; null for a state that isn't one. */
private fun decimals(display: String): Int? =
  display.takeIf { it.toDoubleOrNull() != null }?.substringAfter('.', "")?.length

/**
 * The history a graph plots, by entity: the `get_history` tool's answer (each statistic's CSV, one
 * point a row, at its mean, or a total's state or change where it has none), or a map of entity ids
 * to `[time, state]` pairs.
 */
internal fun parsePreviewHistory(text: String, zone: TimeZone): Map<String, List<HistoryPoint>> {
  val root =
    unwrap(parsePreviewJson(text, "The history")) as? JsonObject
      ?: throw PreviewInputException("The history isn't an object, as get_history returns.")
  val statistics =
    root["statistics"] as? JsonObject
      ?: return root.mapValues { (_, points) ->
        (points as? JsonArray).orEmpty().mapNotNull { point ->
          val pair = (point as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }
          val ts = pair?.getOrNull(0)?.let { historyInstant(it, zone) }
          val state = pair?.getOrNull(1)
          if (ts == null || state == null) null else HistoryPoint(ts, state)
        }
      }
  return statistics.mapValues { (_, value) ->
    (value as? JsonObject)?.text("csv")?.let { csvPoints(it, zone) }.orEmpty()
  }
}

private fun csvPoints(csv: String, zone: TimeZone): List<HistoryPoint> {
  val rows = csv.lines().filter { it.isNotBlank() }.map { it.split(',') }
  val header = rows.firstOrNull() ?: return emptyList()
  val start = header.indexOf("start")
  val column = listOf("mean", "state", "change", "sum").map(header::indexOf).firstOrNull { it >= 0 }
  if (start < 0 || column == null) return emptyList()
  return rows.drop(1).mapNotNull { row ->
    val ts = row.getOrNull(start)?.let { historyInstant(it, zone) } ?: return@mapNotNull null
    row.getOrNull(column)?.takeIf { it.isNotBlank() }?.let { HistoryPoint(ts, it) }
  }
}

/**
 * Long-term statistics as a preview was given them, before a card's own window is cut from them.
 */
internal class PreviewStatistics(
  val points: Map<String, List<StatisticPoint>> = emptyMap(),
  val info: Map<String, StatisticInfo> = emptyMap(),
) {
  operator fun plus(other: PreviewStatistics) =
    PreviewStatistics(points + other.points, info + other.info)

  /** What [dashboard]'s statistics cards draw of these at [clock]'s now. */
  fun answers(dashboard: Dashboard, clock: HaClock): Map<String, CardStatistics> =
    statisticsRequests(dashboard)
      .filter { request -> request.ids.any { it in points } }
      .associate { request ->
        val window = request.window(clock.now(), clock.zone())
        request.key to cardStatistics(request, window, points, info, zone = clock.zone())
      }
}

/**
 * The statistics in a `get_history` answer, every column of each one's CSV; none in any other form
 * of history, whose readings are no recorder statistics.
 */
internal fun parsePreviewStatistics(text: String, zone: TimeZone): PreviewStatistics {
  val statistics =
    (unwrap(parsePreviewJson(text, "The history")) as? JsonObject)?.get("statistics") as? JsonObject
      ?: return PreviewStatistics()
  val points = mutableMapOf<String, List<StatisticPoint>>()
  val info = mutableMapOf<String, StatisticInfo>()
  for ((id, value) in statistics) {
    val given = value as? JsonObject ?: continue
    val rows = given.text("csv").orEmpty().lines().filter { it.isNotBlank() }.map { it.split(',') }
    val header = rows.firstOrNull()?.map { it.trim() } ?: continue
    points[id] =
      rows.drop(1).mapNotNull { row ->
        fun column(name: String) = header.indexOf(name).let(row::getOrNull)?.trim()
        val start = column("start")?.let { historyInstant(it, zone) } ?: return@mapNotNull null
        StatisticPoint(
          start = start,
          mean = column("mean")?.toDoubleOrNull(),
          min = column("min")?.toDoubleOrNull(),
          max = column("max")?.toDoubleOrNull(),
          sum = column("sum")?.toDoubleOrNull(),
          state = column("state")?.toDoubleOrNull(),
          change = column("change")?.toDoubleOrNull(),
        )
      }
    info[id] =
      StatisticInfo(
        name = given.text("name"),
        unit = given.text("unit"),
        counts = "mean" !in header && ("change" in header || "sum" in header),
      )
  }
  return PreviewStatistics(points, info)
}

private fun historyInstant(text: String, zone: TimeZone): Instant? =
  instantOrNull(text)
    ?: instantOrNull(
      text.replace(' ', 'T') + if (zone is FixedOffsetTimeZone) "${zone.offset}" else "Z",
    )

private val EntityIdInText = Regex("(?:\\bstates\\.)?\\b([a-z][a-z0-9_]*\\.[a-z0-9_]+)\\b")
private val EntityId = Regex("[a-z][a-z0-9_]*\\.[a-z0-9_]+")
private val DeviceId = Regex("[0-9a-f]{32}")

/** Fields whose dotted value is a service, never an entity. */
private val ServiceKeys = setOf("service", "action", "perform_action")

/**
 * What a dashboard may read: every entity id in it (Jinja in a card's text included, so a few may
 * be no entity at all, which the template skips) and every device id, whose entities a card finds.
 */
internal class DashboardRefs(val entities: Set<String>, val devices: Set<String>)

internal fun dashboardRefs(dashboard: Dashboard): DashboardRefs {
  val entities = sortedSetOf<String>()
  val devices = sortedSetOf<String>()
  fun walk(element: JsonElement, key: String?) {
    when (element) {
      is JsonObject -> element.forEach { (name, value) -> walk(value, name) }
      is JsonArray -> element.forEach { walk(it, key) }
      is JsonPrimitive -> {
        val text = element.contentOrNull?.takeIf { element.isString } ?: return
        when {
          key in ServiceKeys -> {}
          DeviceId.matches(text) -> devices += text
          EntityId.matches(text) -> entities += text
          "{{" in text || "{%" in text ->
            EntityIdInText.findAll(text).mapTo(entities) { it.groupValues[1] }
        }
      }
    }
  }
  walk(previewJson.encodeToJsonElement(Dashboard.serializer(), dashboard), null)
  return DashboardRefs(entities, devices)
}

/**
 * The Home Assistant templates that answer with every state [refs] names, for [parsePreviewStates]:
 * one for each [batch] entities, since Home Assistant's tools cut a template's answer off at 16384
 * characters. They only read. Pictures' addresses and access tokens are left out of what they
 * return, as are attributes too long for a card to show.
 */
internal fun statesTemplates(refs: DashboardRefs, batch: Int): List<String> {
  val entities = refs.entities.chunked(batch).map { statesTemplate(it, emptyList()) }
  // A device's entities can't be counted here, so each device is a template of its own.
  return entities + refs.devices.map { statesTemplate(emptyList(), listOf(it)) }
}

private fun statesTemplate(entities: List<String>, devices: List<String>): String {
  fun list(ids: List<String>) = ids.joinToString(",", "[", "]") { "'$it'" }
  val ids =
    if (devices.isEmpty()) list(entities)
    else devices.joinToString(" + ") { "device_entities('$it') | list" }
  return "{% set ns = namespace(out=[]) %}{% for e in $ids %}{% set s = states[e] %}{% if s %}" +
    "{% set d = device_id(e) %}{% set c = config_entry_id(e) %}" +
    "{% set a = namespace(kept=[]) %}{% for k, v in s.attributes.items() %}" +
    "{% if k not in ['access_token', 'entity_picture', 'entity_picture_local', 'attribution'] " +
    "and v | string | length < $LONGEST_ATTRIBUTE %}" +
    // A date can't be written as JSON.
    "{% set plain = v is none or v is number or v is iterable %}" +
    "{% set a.kept = a.kept + [(k, v if plain else v | string)] %}{% endif %}" +
    "{% endfor %}" +
    "{% set shown = states(e, rounded=True) %}{% set ns.out = ns.out + [dict([('entity_id', e), " +
    "('state', s.state), ('attributes', dict(a.kept)), " +
    "('has_picture', 'entity_picture' in s.attributes), " +
    "('last_changed', s.last_changed.isoformat(timespec='seconds')), " +
    "('display', shown if shown != s.state or 'unit_of_measurement' in s.attributes else none), ('area_id', area_id(e)), " +
    "('device', [d, config_entry_attr(c, 'domain') if c else none, " +
    "device_attr(d, 'manufacturer') if d else none, device_attr(d, 'model') if d else none] " +
    // Fields with nothing in them are left out: an agent copies this answer to a file.
    "if d or c else none)] | rejectattr(1, 'in', [none, false]) | list)] %}" +
    "{% endif %}{% endfor %}" +
    // Templates can't read the home's own unit, which a thermostat doesn't name. Home Assistant
    // shows
    // every temperature sensor in it, unless its owner chose another for that one.
    "{% set t = states.sensor | selectattr('attributes.device_class', 'defined') | " +
    "selectattr('attributes.device_class', 'eq', 'temperature') | " +
    "map(attribute='attributes.unit_of_measurement', default='') | list %}" +
    "{% set f = t.count('°F') %}{% set c = t.count('°C') %}" +
    "{{ {'now': now().isoformat(timespec='seconds'), " +
    "'temperature_unit': '°F' if f > c else '°C' if c else none, " +
    "'entities': ns.out} | to_json }}"
}

/**
 * An attribute longer than this is a list for a data card or a blob, not something a tile shows.
 */
private const val LONGEST_ATTRIBUTE = 1500
