package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

val DashboardDataTest by testSuite {
  test("every history graph entity with its longest window") {
    assertEquals(
      mapOf(
        "sensor.power" to 48,
        "sensor.temp" to 48,
        "binary_sensor.door" to 2,
        "sensor.week" to MAX_HISTORY_HOURS,
      ),
      historyWindows(dashboard),
    )
  }

  test("every weather cards forecast by type") {
    assertEquals(
      mapOf("daily" to setOf("weather.home", "weather.cabin"), "hourly" to setOf("weather.office")),
      forecastRequests(dashboard),
    )
  }

  test("forecasts are held by entity then type") {
    val daily = JsonArray(listOf(JsonPrimitive("d")))
    val hourly = JsonArray(listOf(JsonPrimitive("h")))
    assertEquals(
      mapOf("weather.home" to JsonObject(mapOf("daily" to daily, "hourly" to hourly))),
      forecastsByEntity(
        mapOf(
          "daily" to mapOf("weather.home" to daily),
          "hourly" to mapOf("weather.home" to hourly),
        ),
      ),
    )
  }

  test("every to-do list and calendar with the days its card shows") {
    assertEquals(
      ListRequests(
        todo = setOf("todo.shopping"),
        calendars = mapOf("calendar.family" to 28, "calendar.work" to 7),
      ),
      listRequests(
        json.decodeFromString<Dashboard>(
          """
          {"views":[{"cards":[
            {"type":"todo-list","entity":"todo.shopping"},
            {"type":"calendar","entities":["calendar.family",{"entity":"calendar.work"}]},
            {"type":"custom:remote-compose-card","card":{"type":"calendar","initial_view":"dayGridMonth","entities":["calendar.family"]}},
            {"type":"todo-list"},
            {"type":"tile","entity":"todo.other"}
          ]}]}
          """,
        ),
      ),
    )
  }

  test("a list read by the host wins over the entitys own attribute") {
    fun items(name: String) = JsonArray(listOf(JsonPrimitive(name)))
    val entity =
      EntityState("todo.shopping", "1", attributes = JsonObject(mapOf("items" to items("old"))))
    val states = HaSnapshot(states = mapOf("todo.shopping" to entity))
    assertEquals(items("old"), states.listItemsOf("todo.shopping", "items"))
    val read = states.withCardData(HaSnapshot(listItems = mapOf("todo.shopping" to items("new"))))
    assertEquals(items("new"), read.listItemsOf("todo.shopping", "items"))
    assertEquals(JsonArray(emptyList()), read.listItemsOf("todo.gone", "items"))
  }

  test("a series ends at the live state") {
    val fetched = listOf(HistoryPoint(Instant.fromEpochSeconds(100), "20"))
    val live = EntityState("sensor.temp", "21.5", lastUpdated = Instant.fromEpochSeconds(200))
    val snapshot =
      HaSnapshot(states = mapOf("sensor.temp" to live), history = mapOf("sensor.temp" to fetched))
    val tail = HistoryPoint(Instant.fromEpochSeconds(200), "21.5")
    assertEquals(fetched + tail, snapshot.withLiveHistoryTail().history["sensor.temp"])
    // Already ends there: nothing is added.
    val current = snapshot.copy(history = mapOf("sensor.temp" to fetched + tail))
    assertEquals(fetched + tail, current.withLiveHistoryTail().history["sensor.temp"])
  }

  test("each graph plots only its own window") {
    val now = Instant.fromEpochSeconds(100 * 3600)
    fun at(hoursAgo: Int, value: String) = HistoryPoint(now - hoursAgo.hours, value)
    val snapshot =
      HaSnapshot(history = mapOf("sensor.temp" to listOf(at(40, "10"), at(5, "11"), at(1, "12"))))
    val twoHours =
      json.decodeFromString<CardConfig>(
        """{"type":"history-graph","hours_to_show":2,"entities":["sensor.temp"]}""",
      )
    assertEquals(
      listOf(at(2, "11"), at(1, "12")),
      snapshot.forCardHistoryWindow(twoHours, now).history["sensor.temp"],
    )
    val tile = json.decodeFromString<CardConfig>("""{"type":"tile","entity":"sensor.temp"}""")
    assertEquals(snapshot, snapshot.forCardHistoryWindow(tile, now))
  }
}

private val json = Json { ignoreUnknownKeys = true }

private val dashboard =
  json.decodeFromString<Dashboard>(
    """
      {"views":[{"type":"sections","sections":[{"cards":[
        {"type":"history-graph","hours_to_show":48,"entities":["sensor.power",{"entity":"sensor.temp"}]},
        {"type":"grid","cards":[{"type":"history-graph","entities":["sensor.temp"]}]},
        {"type":"conditional","conditions":[],"card":{"type":"history-graph","hours_to_show":2,"entities":["binary_sensor.door"]}},
        {"type":"custom:remote-compose-card","card":{"type":"history-graph","hours_to_show":9999,"entities":["sensor.week"]}},
        {"type":"weather-forecast","entity":"weather.home","forecast_type":"daily"},
        {"type":"weather-forecast","entity":"weather.office","forecast_type":"hourly"},
        {"type":"weather-forecast","entity":"weather.cabin"},
        {"type":"weather-forecast","entity":"weather.quiet","show_forecast":false},
        {"type":"tile","entity":"sensor.other"}
      ]}]}]}
      """,
  )
