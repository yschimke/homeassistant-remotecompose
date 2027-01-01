package ee.schimke.ha.previews

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

private val json = Json {
  ignoreUnknownKeys = true
  isLenient = true
}

fun card(yamlLike: String): CardConfig {
  val obj = json.parseToJsonElement(yamlLike).jsonObject
  val type = obj["type"]!!.toString().trim('"')
  return CardConfig(type = type, raw = obj)
}

fun state(
  entityId: String,
  state: String,
  attributes: Map<String, String> = emptyMap(),
): Pair<String, EntityState> {
  val attrJson =
    JsonObject(attributes.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) })
  return entityId to EntityState(entityId = entityId, state = state, attributes = attrJson)
}

fun snapshot(vararg states: Pair<String, EntityState>): HaSnapshot =
  HaSnapshot(states = states.toMap())

/**
 * Build a `weather.*` entity carrying a `forecast` JSON array — needed for weather-forecast
 * previews because the basic [state] helper only accepts `Map<String, String>` attributes.
 */
private fun weatherStateWithForecast(
  entityId: String,
  condition: String,
  attrs: Map<String, String>,
  forecast: List<JsonObject>,
): Pair<String, EntityState> {
  val merged: Map<String, JsonElement> =
    attrs.mapValues { JsonPrimitive(it.value) } + ("forecast" to JsonArray(forecast))
  return entityId to
    EntityState(entityId = entityId, state = condition, attributes = JsonObject(merged))
}

private fun forecastDay(
  datetime: String,
  condition: String,
  high: Double,
  low: Double,
): JsonObject =
  JsonObject(
    mapOf(
      "datetime" to JsonPrimitive(datetime),
      "condition" to JsonPrimitive(condition),
      "temperature" to JsonPrimitive(high),
      "templow" to JsonPrimitive(low),
    ),
  )

/**
 * Fixture snapshots used across previews. Mirrors HA's ui-lovelace.yaml so RC renderings can be
 * diffed apples-to-apples against the committed reference captures.
 */
object Fixtures {
  val livingRoomTemp =
    snapshot(
      state(
        "sensor.living_room",
        "21.4",
        mapOf(
          "friendly_name" to "Living Room",
          "unit_of_measurement" to "°C",
          "device_class" to "temperature",
        ),
      ),
    )

  val kitchenLight =
    snapshot(
      state("light.kitchen", "on", mapOf("friendly_name" to "Kitchen", "brightness" to "200")),
    )

  /**
   * Combined snapshot matching `integration/config/ui-lovelace.yaml` — sensor + light + switch +
   * lock + cover so entities / glance / stacks have the same data HA sees.
   */
  val mixed =
    snapshot(
      state(
        "sensor.living_room",
        "21.4",
        mapOf(
          "friendly_name" to "Living Room",
          "unit_of_measurement" to "°C",
          "device_class" to "temperature",
        ),
      ),
      state("light.kitchen", "on", mapOf("friendly_name" to "Kitchen", "brightness" to "200")),
      state("light.office_lamp", "off", mapOf("friendly_name" to "Office lamp")),
      state("switch.coffee_maker", "on", mapOf("friendly_name" to "Coffee maker")),
      state("lock.front_door", "locked", mapOf("friendly_name" to "Front door")),
      state(
        "cover.living_room_window",
        "open",
        mapOf("friendly_name" to "Living Room Window", "device_class" to "window"),
      ),
    )

  /**
   * State colour follows state: the same kinds of entity on, off, and unavailable / unknown /
   * non-boolean, for the availability previews. Unavailable rows dim; off is neutral; a problem
   * that is on is the alert colour.
   */
  val availability =
    snapshot(
      state(
        "binary_sensor.hall_motion",
        "on",
        mapOf("friendly_name" to "Hall", "device_class" to "motion"),
      ),
      state(
        "binary_sensor.front_room_motion",
        "off",
        mapOf("friendly_name" to "Front room", "device_class" to "motion"),
      ),
      state(
        "binary_sensor.driveway_motion",
        "unavailable",
        mapOf("friendly_name" to "Driveway", "device_class" to "motion"),
      ),
      state(
        "binary_sensor.mqtt_broker",
        "off",
        mapOf("friendly_name" to "MQTT broker", "device_class" to "connectivity"),
      ),
      state(
        "binary_sensor.room_server",
        "stale",
        mapOf("friendly_name" to "Room server", "device_class" to "connectivity"),
      ),
      state(
        "binary_sensor.printer_errors",
        "on",
        mapOf("friendly_name" to "HMS errors", "device_class" to "problem"),
      ),
      state("light.kitchen", "unknown", mapOf("friendly_name" to "Kitchen")),
      state("switch.coffee_maker", "on", mapOf("friendly_name" to "Coffee maker")),
    )

  val battery =
    snapshot(
      state(
        "sensor.repeater_battery",
        "62",
        mapOf(
          "friendly_name" to "Repeater battery",
          "unit_of_measurement" to "%",
          "device_class" to "battery",
        ),
      ),
    )

  val weather =
    snapshot(
      weatherStateWithForecast(
        entityId = "weather.forecast_home",
        condition = "partlycloudy",
        attrs =
          mapOf(
            "friendly_name" to "Forecast Home",
            "temperature" to "11.2",
            "temperature_unit" to "°C",
            "apparent_temperature" to "9.8",
            "humidity" to "72",
            "wind_speed" to "14",
            "wind_speed_unit" to "km/h",
            "pressure" to "1014",
            "pressure_unit" to "hPa",
            "uv_index" to "3",
            "cloud_coverage" to "40",
          ),
        forecast =
          listOf(
            forecastDay("2026-05-07", "partlycloudy", high = 13.4, low = 7.5),
            forecastDay("2026-05-08", "rainy", high = 11.9, low = 6.8),
            forecastDay("2026-05-09", "cloudy", high = 12.2, low = 8.1),
            forecastDay("2026-05-10", "sunny", high = 16.7, low = 9.0),
            forecastDay("2026-05-11", "lightning-rainy", high = 14.0, low = 7.3),
          ),
      ),
    )

  val driveway =
    snapshot(state("camera.driveway", "streaming", mapOf("friendly_name" to "Driveway")))

  /**
   * Camera entity carrying an `entity_picture` URL so the picture-entity matrix exercises the real
   * fill-crop image path. The URL is never fetched — the matrix bakes a sample bitmap via an Inline
   * [ee.schimke.ha.rc.components.PictureImageStrategy].
   */
  val cameraWithPicture =
    snapshot(
      state(
        "camera.driveway",
        "streaming",
        mapOf(
          "friendly_name" to "Driveway",
          "entity_picture" to "https://example.invalid/driveway.jpg",
        ),
      ),
    )

  val activity =
    snapshot(
      state(
        "binary_sensor.front_door",
        "off",
        mapOf("friendly_name" to "Front door", "device_class" to "door"),
      ),
      state(
        "binary_sensor.garage_motion",
        "on",
        mapOf("friendly_name" to "Garage motion", "device_class" to "motion"),
      ),
    )

  /** Picture-glance fixture: light + cover + switch entities for the chip strip. */
  val livingRoomGlance =
    snapshot(
      state("light.living_room_lamp", "on", mapOf("friendly_name" to "Lamp")),
      state("light.kitchen_lights", "off", mapOf("friendly_name" to "Kitchen")),
      state(
        "cover.living_room_blinds",
        "open",
        mapOf("friendly_name" to "Blinds", "device_class" to "blind"),
      ),
      state("switch.fan", "on", mapOf("friendly_name" to "Fan")),
    )

  /** Climate entity in heating mode at 21.4°C, target 22°C. */
  val thermostat =
    snapshot(
      "climate.living_room" to
        EntityState(
          entityId = "climate.living_room",
          state = "heat",
          attributes =
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Living Room"),
                "current_temperature" to JsonPrimitive(21.4),
                "temperature" to JsonPrimitive(22.0),
                "min_temp" to JsonPrimitive(7.0),
                "max_temp" to JsonPrimitive(35.0),
                "temperature_unit" to JsonPrimitive("°C"),
                "hvac_action" to JsonPrimitive("heating"),
                "target_temp_step" to JsonPrimitive(0.5),
              ),
            ),
        ),
    )

  /** Humidifier at 45% current, target 55%. */
  val humidifier =
    snapshot(
      "humidifier.bedroom" to
        EntityState(
          entityId = "humidifier.bedroom",
          state = "on",
          attributes =
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Bedroom"),
                "current_humidity" to JsonPrimitive(45),
                "humidity" to JsonPrimitive(55),
                "min_humidity" to JsonPrimitive(20),
                "max_humidity" to JsonPrimitive(80),
                "action" to JsonPrimitive("humidifying"),
              ),
            ),
        ),
    )

  /** Alarm-panel disarmed. */
  val alarmDisarmed =
    snapshot(state("alarm_control_panel.house", "disarmed", mapOf("friendly_name" to "House")))

  /** Office speaker mid-track. */
  val mediaPlaying =
    snapshot(
      "media_player.office_speaker" to
        EntityState(
          entityId = "media_player.office_speaker",
          state = "playing",
          attributes =
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Office speaker"),
                "media_title" to JsonPrimitive("The Anthem"),
                "media_artist" to JsonPrimitive("Good Charlotte"),
                "media_position" to JsonPrimitive(75.0),
                "media_duration" to JsonPrimitive(176.0),
              ),
            ),
        ),
    )

  /** Shopping list with two active items + one completed. */
  val shoppingList =
    snapshot(
      "todo.shopping" to
        EntityState(
          entityId = "todo.shopping",
          state = "2",
          attributes =
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Shopping list"),
                "items" to
                  JsonArray(
                    listOf(
                      JsonObject(
                        mapOf(
                          "summary" to JsonPrimitive("Salt"),
                          "status" to JsonPrimitive("needs_action"),
                        ),
                      ),
                      JsonObject(
                        mapOf(
                          "summary" to JsonPrimitive("Butter"),
                          "status" to JsonPrimitive("needs_action"),
                        ),
                      ),
                      JsonObject(
                        mapOf(
                          "summary" to JsonPrimitive("Milk"),
                          "status" to JsonPrimitive("completed"),
                        ),
                      ),
                    ),
                  ),
              ),
            ),
        ),
    )

  /** Calendar entity with three upcoming events. */
  val calendarEvents =
    snapshot(
      "calendar.family" to
        EntityState(
          entityId = "calendar.family",
          state = "off",
          attributes =
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Family calendar"),
                "events" to
                  JsonArray(
                    listOf(
                      JsonObject(
                        mapOf(
                          "summary" to JsonPrimitive("Dentist appointment"),
                          "start" to JsonPrimitive("2026-05-08T09:30:00+01:00"),
                        ),
                      ),
                      JsonObject(
                        mapOf(
                          "summary" to JsonPrimitive("Trash day"),
                          "start" to JsonPrimitive("2026-05-09"),
                        ),
                      ),
                      JsonObject(
                        mapOf(
                          "summary" to JsonPrimitive("Anniversary"),
                          "start" to JsonPrimitive("2026-05-12"),
                        ),
                      ),
                    ),
                  ),
              ),
            ),
        ),
    )

  /** Area with two sensors + a light + a switch. */
  val livingRoomArea =
    snapshot(
      state(
        "sensor.living_room_temp",
        "21.4",
        mapOf(
          "friendly_name" to "Temperature",
          "unit_of_measurement" to "°C",
          "device_class" to "temperature",
        ),
      ),
      state(
        "sensor.living_room_humidity",
        "48",
        mapOf(
          "friendly_name" to "Humidity",
          "unit_of_measurement" to "%",
          "device_class" to "humidity",
        ),
      ),
      state("light.living_room_lamp", "on", mapOf("friendly_name" to "Lamp")),
      state("switch.living_room_speaker", "off", mapOf("friendly_name" to "Speaker")),
      state(
        "cover.living_room_blinds",
        "open",
        mapOf("friendly_name" to "Blinds", "device_class" to "blind"),
      ),
    )

  /** Light at 60% brightness. */
  val brightLight =
    snapshot(
      "light.kitchen" to
        EntityState(
          entityId = "light.kitchen",
          state = "on",
          attributes =
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Kitchen"),
                "brightness" to JsonPrimitive(153), // 60% of 255
              ),
            ),
        ),
    )

  /**
   * Helper for AMS tray entities — the converter reads `color`, `remain`, `remain_enabled`, and
   * `active` off attributes; tray state is the filament name (e.g. "Generic PLA").
   */
  private fun trayState(
    entityId: String,
    material: String,
    color: String,
    remain: Int,
    active: Boolean = false,
  ): Pair<String, EntityState> =
    entityId to
      EntityState(
        entityId = entityId,
        state = material,
        attributes =
          JsonObject(
            mapOf(
              "friendly_name" to JsonPrimitive("$entityId tray"),
              "color" to JsonPrimitive(color),
              "remain" to JsonPrimitive(remain),
              "remain_enabled" to JsonPrimitive(true),
              "active" to JsonPrimitive(active),
              "type" to JsonPrimitive(material.substringAfterLast(' ')),
            ),
          ),
      )

  /** Bambu Lab AMS with four loaded spools, one of which is active. */
  val bambuAms =
    snapshot(
      trayState(
        "sensor.p2s_printing_ams_1_tray_1",
        "Generic PLA",
        "#000000FF",
        100,
        active = false,
      ),
      trayState("sensor.p2s_printing_ams_1_tray_2", "Generic PETG", "#FF6600FF", 87, active = true),
      trayState("sensor.p2s_printing_ams_1_tray_3", "Generic ASA", "#1E88E5FF", 43),
      trayState("sensor.p2s_printing_ams_1_tray_4", "Generic TPU", "#43A047FF", 70),
    )

  /**
   * Single spool — uses the same tray entities as bambuAms; the spool card surfaces the active tray
   * (slot 2 here).
   */
  val bambuSpool = bambuAms

  /**
   * Pause / Resume / Stop button entities for the print-control card. Same prefix as bambuPrinting
   * so prefix-discovery picks it up; we also include the print_progress sensor so the converter has
   * a printer-name source.
   */
  val bambuPrintControl =
    snapshot(
      state(
        "sensor.p2s_printing_print_progress",
        "34",
        mapOf("friendly_name" to "P2S Print progress", "unit_of_measurement" to "%"),
      ),
      state(
        "button.p2s_printing_pause_printing",
        "unknown",
        mapOf("friendly_name" to "P2S Pause printing"),
      ),
      state(
        "button.p2s_printing_resume_printing",
        "unknown",
        mapOf("friendly_name" to "P2S Resume printing"),
      ),
      state(
        "button.p2s_printing_stop_printing",
        "unknown",
        mapOf("friendly_name" to "P2S Stop printing"),
      ),
    )

  /**
   * Bambu Lab printer mid-print: progress, layer counts, time remaining, plus nozzle/bed
   * temperatures. The entity prefix matches HA's `bambulab` integration scheme so the converter's
   * prefix-discovery picks it up automatically.
   */
  val bambuPrinting =
    snapshot(
      state(
        "sensor.p2s_printing_print_progress",
        "34",
        mapOf("friendly_name" to "P2S Print progress", "unit_of_measurement" to "%"),
      ),
      state(
        "sensor.p2s_printing_current_stage",
        "inspecting_first_layer",
        mapOf("friendly_name" to "P2S Current stage"),
      ),
      state(
        "sensor.p2s_printing_print_status",
        "printing",
        mapOf("friendly_name" to "P2S Print status"),
      ),
      state(
        "sensor.p2s_printing_current_layer",
        "12",
        mapOf("friendly_name" to "P2S Current layer"),
      ),
      state(
        "sensor.p2s_printing_total_layer_count",
        "240",
        mapOf("friendly_name" to "P2S Total layer count"),
      ),
      state(
        "sensor.p2s_printing_remaining_time",
        "82",
        mapOf("friendly_name" to "P2S Remaining time", "unit_of_measurement" to "min"),
      ),
      state(
        "sensor.p2s_printing_nozzle_temperature",
        "218.4",
        mapOf("friendly_name" to "P2S Nozzle temperature", "unit_of_measurement" to "°C"),
      ),
      state(
        "sensor.p2s_printing_target_nozzle_temperature",
        "220",
        mapOf("friendly_name" to "P2S Target nozzle temperature", "unit_of_measurement" to "°C"),
      ),
      state(
        "sensor.p2s_printing_bed_temperature",
        "60",
        mapOf("friendly_name" to "P2S Bed temperature", "unit_of_measurement" to "°C"),
      ),
      state(
        "sensor.p2s_printing_target_bed_temperature",
        "60",
        mapOf("friendly_name" to "P2S Target bed temperature", "unit_of_measurement" to "°C"),
      ),
    )

  /**
   * An A1 mini that is switched on and not printing, as the demo "3D Printing" dashboard reports
   * it: `print_status` idle, progress and layers at 0, the factory printer name, cold temperatures.
   */
  val bambuIdle =
    snapshot(
      state(
        "sensor.a1mini_sn1_print_progress",
        "0",
        mapOf("friendly_name" to "A1MINI_sn1 Print progress", "unit_of_measurement" to "%"),
      ),
      state(
        "sensor.a1mini_sn1_print_status",
        "idle",
        mapOf("friendly_name" to "A1MINI_sn1 Print status"),
      ),
      state(
        "sensor.a1mini_sn1_current_stage",
        "idle",
        mapOf("friendly_name" to "A1MINI_sn1 Current stage"),
      ),
      state(
        "sensor.a1mini_sn1_printer_name",
        "3DP-030-293",
        mapOf("friendly_name" to "A1MINI_sn1 Printer name"),
      ),
      state(
        "sensor.a1mini_sn1_current_layer",
        "0",
        mapOf("friendly_name" to "A1MINI_sn1 Current layer"),
      ),
      state(
        "sensor.a1mini_sn1_total_layer_count",
        "0",
        mapOf("friendly_name" to "A1MINI_sn1 Total layer count"),
      ),
      state(
        "sensor.a1mini_sn1_remaining_time",
        "0.0",
        mapOf("friendly_name" to "A1MINI_sn1 Remaining time", "unit_of_measurement" to "min"),
      ),
      state(
        "sensor.a1mini_sn1_nozzle_temperature",
        "23",
        mapOf("friendly_name" to "A1MINI_sn1 Nozzle temperature", "unit_of_measurement" to "°C"),
      ),
      state(
        "sensor.a1mini_sn1_bed_temperature",
        "22",
        mapOf("friendly_name" to "A1MINI_sn1 Bed temperature", "unit_of_measurement" to "°C"),
      ),
      state("binary_sensor.a1mini_sn1_online", "on", mapOf("friendly_name" to "A1MINI_sn1 Online")),
    )

  /** [bambuIdle] just after a print finished: a named printer, a still-warm bed. */
  val bambuFinished =
    HaSnapshot(
      states =
        bambuIdle.states +
          snapshot(
              state(
                "sensor.a1mini_sn1_print_progress",
                "100",
                mapOf("friendly_name" to "A1MINI_sn1 Print progress", "unit_of_measurement" to "%"),
              ),
              state(
                "sensor.a1mini_sn1_print_status",
                "finish",
                mapOf("friendly_name" to "A1MINI_sn1 Print status"),
              ),
              state(
                "sensor.a1mini_sn1_printer_name",
                "Workshop A1",
                mapOf("friendly_name" to "A1MINI_sn1 Printer name"),
              ),
              state(
                "sensor.a1mini_sn1_nozzle_temperature",
                "61",
                mapOf(
                  "friendly_name" to "A1MINI_sn1 Nozzle temperature",
                  "unit_of_measurement" to "°C",
                ),
              ),
              state(
                "sensor.a1mini_sn1_bed_temperature",
                "48",
                mapOf(
                  "friendly_name" to "A1MINI_sn1 Bed temperature",
                  "unit_of_measurement" to "°C",
                ),
              ),
            )
            .states,
    )

  /**
   * [bambuPrintControl] while the printer's controls are unavailable (a printer reachable only over
   * the cloud, or mid-reconnect): the pad still shows what applies, greyed out and inert.
   */
  val bambuPrintControlUnavailable =
    HaSnapshot(
      states =
        bambuPrintControl.states.mapValues { (id, e) ->
          if (id.startsWith("button.")) e.copy(state = "unavailable") else e
        },
    )

  /** [bambuPrintControl] with the print paused: Resume and Stop. */
  val bambuPrintControlPaused =
    HaSnapshot(
      states =
        bambuPrintControl.states +
          snapshot(
              state(
                "sensor.p2s_printing_print_status",
                "pause",
                mapOf("friendly_name" to "P2S Print status"),
              ),
            )
            .states,
    )

  /**
   * The demo's two printers ([bambuPrinting]'s P2S and [bambuIdle]'s A1 mini) with no device
   * registry: a card whose `printer:` can't be resolved can't tell which one it means.
   */
  val bambuTwoPrinters =
    HaSnapshot(states = bambuPrintControl.states + bambuPrinting.states + bambuIdle.states)

  /**
   * Two temperature sensors with a 24-sample diurnal cycle so the history-graph preview has real
   * sparkline data to draw.
   */
  val temperatureHistory: HaSnapshot = run {
    val outsideStates = listOf("sensor.outside_temp", "sensor.upstairs_temp")
    val states =
      mapOf(
        "sensor.outside_temp" to
          EntityState(
            entityId = "sensor.outside_temp",
            state = "8.2",
            attributes =
              JsonObject(
                mapOf(
                  "friendly_name" to JsonPrimitive("Outside"),
                  "unit_of_measurement" to JsonPrimitive("°C"),
                  "device_class" to JsonPrimitive("temperature"),
                ),
              ),
          ),
        "sensor.upstairs_temp" to
          EntityState(
            entityId = "sensor.upstairs_temp",
            state = "22.2",
            attributes =
              JsonObject(
                mapOf(
                  "friendly_name" to JsonPrimitive("Upstairs"),
                  "unit_of_measurement" to JsonPrimitive("°C"),
                  "device_class" to JsonPrimitive("temperature"),
                ),
              ),
          ),
      )
    // Synthetic 24h sample series: outside follows a sine-ish day,
    // upstairs is flatter with mild dips overnight.
    val outside =
      listOf(
        7.1f,
        6.4f,
        5.8f,
        5.4f,
        5.6f,
        6.5f,
        8.0f,
        9.6f,
        11.0f,
        12.4f,
        13.5f,
        14.1f,
        14.4f,
        14.0f,
        13.5f,
        12.6f,
        11.4f,
        10.2f,
        9.4f,
        8.9f,
        8.6f,
        8.4f,
        8.3f,
        8.2f,
      )
    val upstairs =
      listOf(
        21.5f,
        21.3f,
        21.2f,
        21.0f,
        20.9f,
        21.0f,
        21.4f,
        21.9f,
        22.4f,
        22.7f,
        22.9f,
        23.0f,
        23.1f,
        23.0f,
        22.9f,
        22.8f,
        22.6f,
        22.5f,
        22.4f,
        22.3f,
        22.3f,
        22.2f,
        22.2f,
        22.2f,
      )
    val baseTime = Instant.parse("2026-05-05T00:00:00Z")
    fun series(name: String, samples: List<Float>) = samples.mapIndexed { i, v ->
      ee.schimke.ha.model.HistoryPoint(
        ts = baseTime.plus(kotlin.time.Duration.parse("${i}h")),
        state = v.toString(),
      )
    }
    HaSnapshot(
      states = states,
      history =
        mapOf(
          "sensor.outside_temp" to series("Outside", outside),
          "sensor.upstairs_temp" to series("Upstairs", upstairs),
        ),
    )
  }

  /** A boiler's day as words beside a temperature, ending at the previews' frozen now. */
  val boilerHistory: HaSnapshot = run {
    val end = Instant.parse("2026-05-05T10:08:00Z")
    fun at(hoursAgo: Double) =
      Instant.fromEpochSeconds(end.epochSeconds - (hoursAgo * 3600).toLong())
    val runs =
      listOf(
        24.0 to "Idle",
        20.0 to "Heating",
        15.5 to "Pump only",
        14.5 to "Idle",
        11.0 to "Off",
        8.0 to "unavailable",
        7.0 to "Heating",
        2.0 to "Pump only",
        1.0 to "Heating",
      )
    temperatureHistory.copy(
      states =
        temperatureHistory.states +
          ("select.boiler" to
            EntityState(
              "select.boiler",
              "Heating",
              JsonObject(
                mapOf(
                  "friendly_name" to JsonPrimitive("Boiler"),
                  "options" to
                    JsonArray(listOf("Idle", "Pump only", "Heating", "Off").map(::JsonPrimitive)),
                ),
              ),
            )),
      history =
        temperatureHistory.history +
          ("select.boiler" to
            runs.map { (ago, state) -> ee.schimke.ha.model.HistoryPoint(at(ago), state) }),
    )
  }

  /**
   * Electricity meters with long friendly names, where only the solar series has recorder history:
   * the history-graph's per-row `name:` overrides and its one-line empty rows.
   */
  val meterPartlyEmpty: HaSnapshot = run {
    fun meter(id: String, name: String, state: String) =
      id to
        EntityState(
          entityId = id,
          state = state,
          attributes =
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive(name),
                "unit_of_measurement" to JsonPrimitive("kW"),
                "device_class" to JsonPrimitive("power"),
              ),
            ),
        )
    val baseTime = Instant.parse("2026-05-05T00:00:00Z")
    val solar =
      listOf(0f, 0f, 0.4f, 1.6f, 2.9f, 3.8f, 4.1f, 3.6f, 2.4f, 1.1f, 0.2f, 0f).mapIndexed { i, v ->
        ee.schimke.ha.model.HistoryPoint(
          ts = baseTime.plus(kotlin.time.Duration.parse("${i * 2}h")),
          state = v.toString(),
        )
      }
    HaSnapshot(
      states =
        mapOf(
          meter(
            "sensor.meter_import_rate",
            "Electricity Meter Import Current Rate Import Electricity",
            "0.6",
          ),
          meter(
            "sensor.meter_export_rate",
            "Electricity Meter Export Current Rate Export Electricity",
            "0.0",
          ),
          meter("sensor.solaredge_power", "solaredge Current power", "0.0"),
        ),
      history = mapOf("sensor.solaredge_power" to solar),
    )
  }

  /**
   * Sensors with long friendly names and **no** recorder history, so the history-graph shows its
   * one card-level empty state. Reproduces the GitHub "Open issues per repo" dashboard card, whose
   * long repo names must truncate on the empty state's one legend line.
   */
  val issuesNoData: HaSnapshot = run {
    fun issueSensor(id: String, name: String) =
      id to
        EntityState(
          entityId = id,
          state = "unknown",
          attributes = JsonObject(mapOf("friendly_name" to JsonPrimitive(name))),
        )
    HaSnapshot(
      states =
        mapOf(
          issueSensor("sensor.gh_meshcore_mobile_issues", "yschimke/meshcore-mobile Issues"),
          issueSensor("sensor.gh_compose_ai_tools_issues", "yschimke/compose-ai-tools Issues"),
          issueSensor(
            "sensor.gh_remotecompose_issues",
            "yschimke/homeassistant-remotecompose Issues",
          ),
          issueSensor("sensor.gh_cadence_issues", "yschimke/cadence Issues"),
        ),
    )
  }

  /**
   * Hourly statistics for an energy-consumption sensor — synthetic series so the statistics-graph
   * preview has data to plot.
   */
  val energyStatistics: HaSnapshot = run {
    val states =
      mapOf(
        "sensor.house_power" to
          EntityState(
            entityId = "sensor.house_power",
            state = "1840",
            attributes =
              JsonObject(
                mapOf(
                  "friendly_name" to JsonPrimitive("House power"),
                  "unit_of_measurement" to JsonPrimitive("W"),
                  "device_class" to JsonPrimitive("power"),
                ),
              ),
          ),
        "sensor.solar_power" to
          EntityState(
            entityId = "sensor.solar_power",
            state = "640",
            attributes =
              JsonObject(
                mapOf(
                  "friendly_name" to JsonPrimitive("Solar power"),
                  "unit_of_measurement" to JsonPrimitive("W"),
                  "device_class" to JsonPrimitive("power"),
                ),
              ),
          ),
      )
    val baseTime = Instant.parse("2026-05-05T00:00:00Z")
    // Mean power consumption per hour — house draws are baseline
    // ~600W, peaks during cooking + evening; solar follows midday.
    val houseMeans =
      listOf(
        520.0,
        480.0,
        460.0,
        450.0,
        470.0,
        600.0,
        1450.0,
        2100.0,
        1800.0,
        1100.0,
        950.0,
        880.0,
        1700.0,
        1850.0,
        1300.0,
        1100.0,
        980.0,
        1450.0,
        2200.0,
        2800.0,
        2400.0,
        1700.0,
        980.0,
        720.0,
      )
    val solarMeans =
      listOf(
        0.0,
        0.0,
        0.0,
        0.0,
        0.0,
        30.0,
        180.0,
        480.0,
        960.0,
        1380.0,
        1780.0,
        2050.0,
        2150.0,
        2080.0,
        1840.0,
        1430.0,
        930.0,
        480.0,
        160.0,
        20.0,
        0.0,
        0.0,
        0.0,
        0.0,
      )
    fun statSeries(values: List<Double>) = values.mapIndexed { i, v ->
      ee.schimke.ha.model.StatisticPoint(
        start = baseTime.plus(kotlin.time.Duration.parse("${i}h")),
        mean = v,
      )
    }
    HaSnapshot(
      states = states,
      statistics =
        mapOf(
          "sensor.house_power" to statSeries(houseMeans),
          "sensor.solar_power" to statSeries(solarMeans),
        ),
    )
  }

  /** Thirty made-up days of two energy meters and a thermometer, one day of the grid's missing. */
  val meterStatistics: HaSnapshot = run {
    val baseTime = Instant.parse("2026-05-01T00:00:00Z")
    fun sensor(id: String, name: String, state: String, unit: String, deviceClass: String) =
      EntityState(
        entityId = id,
        state = state,
        attributes =
          JsonObject(
            mapOf(
              "friendly_name" to JsonPrimitive(name),
              "unit_of_measurement" to JsonPrimitive(unit),
              "device_class" to JsonPrimitive(deviceClass),
            ),
          ),
      )
    fun days(point: (Int, kotlin.time.Instant) -> ee.schimke.ha.model.StatisticPoint?) =
      (0 until 30).mapNotNull { day ->
        point(day, baseTime.plus(kotlin.time.Duration.parse("${day}d")))
      }
    fun wave(day: Int, length: Double) = kotlin.math.sin(day / length)
    HaSnapshot(
      states =
        listOf(
            sensor("sensor.grid_energy", "Grid energy", "8.2", "kWh", "energy"),
            sensor("sensor.solar_energy", "Solar energy", "5.1", "kWh", "energy"),
            sensor("sensor.outside", "Outside", "16.2", "°C", "temperature"),
          )
          .associateBy { it.entityId },
      statistics =
        mapOf(
          "sensor.grid_energy" to
            days { day, at ->
              if (day == 17) null
              else ee.schimke.ha.model.StatisticPoint(at, change = 9 + 3 * wave(day, 2.3) + day % 3)
            },
          "sensor.solar_energy" to
            days { day, at ->
              ee.schimke.ha.model.StatisticPoint(at, change = 7 + 4 * wave(day, 1.7) + day % 2)
            },
          "sensor.outside" to
            days { day, at ->
              val mean = 15 + 4 * wave(day, 4.0) + wave(day, 1.1)
              ee.schimke.ha.model.StatisticPoint(
                at,
                mean = mean,
                min = mean - 3 - wave(day, 0.9),
                max = mean + 4 + 2 * wave(day, 1.4),
              )
            },
        ),
    )
  }
}
