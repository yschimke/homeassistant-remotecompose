package ee.schimke.ha.rc

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.StatisticPoint
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The cards, states and cells the launcher widget suites sweep. In a file of its own: a suite reads
// the cards while it registers its tests, and that sets up every suite in the file they are in.

private fun entity(id: String, state: String, vararg attributes: Pair<String, Any>) =
  id to
    EntityState(
      id,
      state,
      JsonObject(
        attributes.associate { (k, v) ->
          k to
            when (v) {
              is JsonElement -> v
              is Number -> JsonPrimitive(v)
              else -> JsonPrimitive(v.toString())
            }
        },
      ),
    )

private fun Pair<String, EntityState>.changed(at: Instant) = first to second.copy(lastChanged = at)

private fun obj(vararg fields: Pair<String, Any>) =
  JsonObject(
    fields.associate { (k, v) ->
      k to (if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()))
    },
  )

private val base by lazy { Instant.parse("2026-05-05T00:00:00Z") }

private fun hours(count: Int, value: (Int) -> Double) =
  (0 until count).map {
    HistoryPoint(base.plus(kotlin.time.Duration.parse("${it}h")), "${value(it)}")
  }

internal val launcherSweepSnapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        entity("light.kitchen", "on", "friendly_name" to "Kitchen", "brightness" to 200),
        entity("light.office", "off", "friendly_name" to "Office"),
        entity(
          "climate.living_room",
          "heat",
          "friendly_name" to "Living Room",
          "current_temperature" to 21.4,
          "temperature" to 22.0,
          "min_temp" to 7.0,
          "max_temp" to 35.0,
          "hvac_action" to "heating",
        ),
        entity(
          "humidifier.bedroom",
          "on",
          "friendly_name" to "Bedroom",
          "current_humidity" to 45,
          "humidity" to 55,
          "min_humidity" to 20,
          "max_humidity" to 80,
          "action" to "humidifying",
        ),
        entity("alarm_control_panel.house", "disarmed", "friendly_name" to "House"),
        entity(
          "sensor.living_temperature",
          "21.5",
          "friendly_name" to "Living room",
          "unit_of_measurement" to "°C",
          "device_class" to "temperature",
        ),
        entity(
          "sensor.humidity",
          "48",
          "friendly_name" to "Humidity",
          "unit_of_measurement" to "%",
          "device_class" to "humidity",
        ),
        entity("switch.fan", "off", "friendly_name" to "Fan"),
        entity("lock.front_door", "locked", "friendly_name" to "Front door"),
        entity(
          "cover.blinds",
          "open",
          "friendly_name" to "Blinds",
          "device_class" to "blind",
        ),
        entity(
          "sensor.power",
          "640",
          "friendly_name" to "Power",
          "unit_of_measurement" to "W",
          "device_class" to "power",
        ),
        entity(
          "sensor.download",
          "776.0",
          "friendly_name" to "Download",
          "unit_of_measurement" to "Mbit/s",
        ),
        entity(
          "sensor.garage",
          "79.0",
          "friendly_name" to "Garage",
          "unit_of_measurement" to "Mbit/s",
        ),
        // Changed long enough ago for a date, and hours ago: what a card says of each is worked out
        // from the player's clock.
        entity(
            "binary_sensor.front_door",
            "off",
            "friendly_name" to "Front door",
            "device_class" to "door",
          )
          .changed(base),
        entity(
            "binary_sensor.garage_motion",
            "on",
            "friendly_name" to "Garage motion",
            "device_class" to "motion",
          )
          .changed(Clock.System.now() - 3.hours),
        entity(
          "weather.home",
          "partlycloudy",
          "friendly_name" to "Home",
          "temperature" to 11.2,
          "temperature_unit" to "°C",
          "humidity" to 72,
          "wind_speed" to 14,
          "wind_speed_unit" to "km/h",
          "forecast" to
            JsonArray(
              listOf(
                obj(
                  "datetime" to "2026-05-07",
                  "condition" to "partlycloudy",
                  "temperature" to 13.4,
                  "templow" to 7.5,
                ),
                obj(
                  "datetime" to "2026-05-08",
                  "condition" to "rainy",
                  "temperature" to 11.9,
                  "templow" to 6.8,
                ),
                obj(
                  "datetime" to "2026-05-09",
                  "condition" to "cloudy",
                  "temperature" to 12.2,
                  "templow" to 8.1,
                ),
                obj(
                  "datetime" to "2026-05-10",
                  "condition" to "sunny",
                  "temperature" to 16.7,
                  "templow" to 9.0,
                ),
                obj(
                  "datetime" to "2026-05-11",
                  "condition" to "rainy",
                  "temperature" to 14.0,
                  "templow" to 7.3,
                ),
              ),
            ),
        ),
        entity(
          "cover.garage_door",
          "closed",
          "friendly_name" to "Garage Door",
          "device_class" to "garage",
          "current_position" to 0,
          "supported_features" to 15,
        ),
        entity(
          "media_player.speaker",
          "playing",
          "friendly_name" to "Office speaker",
          "media_title" to "The Anthem",
          "media_artist" to "Good Charlotte",
          "media_position" to 75.0,
          "media_duration" to 176.0,
        ),
        entity(
          "todo.shopping",
          "2",
          "friendly_name" to "Shopping list",
          "items" to
            JsonArray(
              listOf(
                obj("summary" to "Salt", "status" to "needs_action"),
                obj("summary" to "Butter", "status" to "needs_action"),
                obj("summary" to "Milk", "status" to "completed"),
              ),
            ),
        ),
        entity(
          "calendar.family",
          "off",
          "friendly_name" to "Family calendar",
          "events" to
            JsonArray(
              listOf(
                obj("summary" to "Dentist appointment", "start" to "2026-05-08T09:30:00+01:00"),
                obj("summary" to "Trash day", "start" to "2026-05-09"),
                obj("summary" to "Anniversary", "start" to "2026-05-12"),
              ),
            ),
        ),
        entity(
          "camera.driveway",
          "streaming",
          "friendly_name" to "Driveway",
          "entity_picture" to "https://example.invalid/driveway.jpg",
        ),
        entity(
          "person.alex",
          "home",
          "friendly_name" to "Alex",
          "latitude" to 51.5,
          "longitude" to -0.12,
        ),
      ),
    history =
      mapOf(
        "sensor.power" to hours(24) { (400 + 300 * kotlin.math.sin(it / 3.0)).toInt().toDouble() },
        "sensor.living_temperature" to hours(24) { 20.0 + 2 * kotlin.math.sin(it / 4.0) },
        "binary_sensor.front_door" to
          listOf(
            HistoryPoint(base.plus(kotlin.time.Duration.parse("2h")), "on"),
            HistoryPoint(base.plus(kotlin.time.Duration.parse("3h")), "off"),
          ),
        "binary_sensor.garage_motion" to
          listOf(HistoryPoint(base.plus(kotlin.time.Duration.parse("5h")), "on")),
      ),
    statistics =
      listOf("sensor.power", "sensor.living_temperature", "sensor.humidity")
        .withIndex()
        .associate { (k, id) ->
          id to
            (0 until 24).map {
              StatisticPoint(
                start = base.plus(kotlin.time.Duration.parse("${it}h")),
                mean = 500 + 400 * kotlin.math.sin((it + 4 * k) / 3.0),
              )
            }
        },
  )
}

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json) as JsonObject
  return CardConfig(type = (raw["type"] as JsonPrimitive).content, raw = raw)
}

internal val launcherSweepCards =
  linkedMapOf(
    "tile" to card("""{"type":"tile","entity":"light.kitchen"}"""),
    "tile-cover" to
      card(
        """{"type":"tile","entity":"cover.garage_door","features":[{"type":"cover-open-close"}]}""",
      ),
    "entities-closed" to
      card("""{"type":"entities","entities":["cover.garage_door","lock.front_door"]}"""),
    "enhanced-shutter" to
      card(
        """{"type":"custom:enhanced-shutter-card","entities":[{"entity":"cover.garage_door","name":"Garage"}]}""",
      ),
    "button" to card("""{"type":"button","entity":"light.kitchen"}"""),
    "entity" to card("""{"type":"entity","entity":"sensor.living_temperature"}"""),
    "sensor" to card("""{"type":"sensor","entity":"sensor.living_temperature"}"""),
    "sensor-history" to card("""{"type":"sensor","entity":"sensor.power"}"""),
    "gauge" to card("""{"type":"gauge","entity":"sensor.living_temperature","min":0,"max":40}"""),
    "entities" to
      card(
        """{"type":"entities","title":"Home","entities":["light.kitchen","sensor.living_temperature","switch.fan"]}""",
      ),
    "glance" to
      card(
        """{"type":"glance","title":"Glance","entities":["light.kitchen","sensor.living_temperature","switch.fan"]}""",
      ),
    "heading" to card("""{"type":"heading","heading":"Kitchen","heading_style":"title"}"""),
    "statistic" to
      card(
        """{"type":"statistic","entity":"sensor.living_temperature","period":"day","stat_type":"mean"}""",
      ),
    "light" to card("""{"type":"light","entity":"light.kitchen"}"""),
    "thermostat" to card("""{"type":"thermostat","entity":"climate.living_room"}"""),
    "humidifier" to card("""{"type":"humidifier","entity":"humidifier.bedroom"}"""),
    "alarm-panel" to card("""{"type":"alarm-panel","entity":"alarm_control_panel.house"}"""),
    "media-control" to card("""{"type":"media-control","entity":"media_player.speaker"}"""),
    "weather-forecast" to
      card(
        """{"type":"weather-forecast","entity":"weather.home","show_current":true,"show_forecast":true}""",
      ),
    "markdown" to
      card(
        """{"type":"markdown","title":"Notes","content":"Welcome home.\nTemperature is normal."}""",
      ),
    // Mixed emphasis takes the flow-row path, which a launcher can't play (no FlowLayout).
    "markdown-inline" to
      card(
        """{"type":"markdown","title":"Networks","content":"**Download:** {{ states('sensor.download') }} Mbit/s · **Garage:** {{ states('sensor.garage') }} Mbit/s"}""",
      ),
    // One link on a line: drawn as one wrapping text that still taps through.
    "markdown-link" to
      card(
        """{"type":"markdown","content":"Open the [energy dashboard](/energy) to see **today's** use."}""",
      ),
    "history-graph" to
      card(
        """{"type":"history-graph","title":"Power","hours_to_show":24,"entities":["sensor.power","sensor.living_temperature"]}""",
      ),
    "statistics-graph" to
      card(
        """{"type":"statistics-graph","title":"Power","period":"hour","stat_types":["mean"],"entities":["sensor.power"]}""",
      ),
    // A stacked chart is one plot with a legend line per series below it.
    "statistics-graph-stacked" to
      card(
        """{"type":"statistics-graph","title":"Power","period":"hour","stat_types":["mean"],"chart_type":"bar","stack":true,"entities":["sensor.power","sensor.living_temperature","sensor.humidity"]}""",
      ),
    "logbook" to
      card(
        """{"type":"logbook","title":"Recent activity","hours_to_show":24,"entities":["binary_sensor.front_door","binary_sensor.garage_motion"]}""",
      ),
    "todo-list" to
      card("""{"type":"todo-list","entity":"todo.shopping","title":"Shopping list"}"""),
    "calendar" to
      card(
        """{"type":"calendar","title":"Family calendar","initial_view":"listWeek","entities":["calendar.family"]}""",
      ),
    "clock" to card("""{"type":"clock","clock_size":"medium","time_format":"24"}"""),
    "area" to
      card(
        """{"type":"area","name":"Living room","entities":["sensor.living_temperature","sensor.humidity","light.kitchen","switch.fan","cover.blinds"]}""",
      ),
    "picture" to card("""{"type":"picture","image":"/local/floorplan.png","name":"Floor plan"}"""),
    "picture-entity" to
      card("""{"type":"picture-entity","entity":"camera.driveway","name":"Driveway"}"""),
    "picture-glance" to
      card(
        """{"type":"picture-glance","title":"Living room","image":"/local/lr.png","entities":["light.kitchen","light.office","cover.blinds","switch.fan"]}""",
      ),
    "picture-elements" to
      card(
        """{"type":"picture-elements","image":"/local/floorplan.png","elements":[{"type":"state-icon","entity":"light.kitchen","style":{"left":"22%","top":"30%"}},{"type":"state-label","entity":"light.kitchen","style":{"left":"30%","top":"55%"}}]}""",
      ),
    "map" to card("""{"type":"map","entities":["person.alex"]}"""),
    "vertical-stack" to
      card(
        """{"type":"vertical-stack","cards":[{"type":"tile","entity":"light.kitchen"},{"type":"tile","entity":"switch.fan"}]}""",
      ),
    "horizontal-stack" to
      card(
        """{"type":"horizontal-stack","cards":[{"type":"button","entity":"light.kitchen"},{"type":"button","entity":"switch.fan"}]}""",
      ),
    "grid" to
      card(
        """{"type":"grid","columns":2,"cards":[{"type":"button","entity":"light.kitchen"},{"type":"button","entity":"light.office"},{"type":"button","entity":"switch.fan"},{"type":"button","entity":"lock.front_door"}]}""",
      ),
    "conditional" to
      card(
        """{"type":"conditional","conditions":[{"entity":"light.kitchen","state":"on"}],"card":{"type":"tile","entity":"light.kitchen"}}""",
      ),
    "entity-filter" to
      card(
        """{"type":"entity-filter","state_filter":["on"],"entities":["light.kitchen","light.office","switch.fan"],"card":{"type":"glance","title":"On now"}}""",
      ),
  )

/** Android's launcher grid: `n` columns × `m` rows. */
internal fun launcherCell(n: Int, m: Int) = (73 * n - 16) to (118 * m - 16)
