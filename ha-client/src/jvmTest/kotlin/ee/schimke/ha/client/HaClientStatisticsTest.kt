package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.StatisticsPeriod
import ee.schimke.ha.model.StatisticsRequest
import ee.schimke.ha.model.StatisticsSpan
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The recorder reads behind the `statistic` and `statistics-graph` cards. */
val HaClientStatisticsTest by testSuite {
  testFixture {
    object {
      val asked = mutableListOf<JsonObject>()

      /**
       * Fetches [requests] from a Home Assistant whose recorder refuses the commands in [refused].
       */
      fun fetch(
        vararg requests: StatisticsRequest,
        refused: Set<String> = emptySet(),
        at: Instant = now,
        zone: TimeZone? = TimeZone.UTC,
        check: (Map<String, CardStatistics>) -> Unit,
      ) = testApplication {
        install(WebSockets)
        routing {
          webSocket("/api/websocket") {
            send(Frame.Text("""{"type":"auth_required"}"""))
            incoming.receive()
            send(Frame.Text("""{"type":"auth_ok"}"""))
            for (frame in incoming) {
              val command = Json.parseToJsonElement((frame as Frame.Text).readText()).jsonObject
              asked += command
              val id = command.getValue("id").jsonPrimitive.int
              val type = command.getValue("type").jsonPrimitive.content
              send(
                Frame.Text(
                  if (type in refused)
                    """{"id":$id,"type":"result","success":false,"error":{"code":"no","message":"no"}}"""
                  else """{"id":$id,"type":"result","success":true,"result":${answer(type)}}""",
                ),
              )
            }
          }
        }
        val client = HaClient(HaConfig("http://localhost", "token"), createClient {}.engine)
        try {
          client.connect()
          check(
            client.fetchCardStatistics(
              requests.toList(),
              mapOf(
                "sensor.solar" to
                  EntityState(
                    "sensor.solar",
                    "1",
                    buildJsonObject { put("unit_of_measurement", "kWh") },
                  ),
              ),
              at,
              zone,
            ),
          )
        } finally {
          client.close()
        }
      }

      fun asked(type: String) = asked.single { it["type"] == JsonPrimitive(type) }
    }
  } asContextForEach
    {
      test("a graphs statistics share the first ones unit") {
        val request =
          StatisticsRequest(
            listOf("sensor.solar", "grid:use"),
            StatisticsSpan.LastDays(2),
            StatisticsPeriod.Day,
          )
        fetch(request) { answers ->
          val answer = answers.getValue(request.key)
          assertEquals(
            listOf(2.5, null, 1.5),
            answer.buckets.getValue("sensor.solar").map { it?.change },
          )
          assertTrue(answer.buckets.getValue("grid:use").all { it == null })
          assertEquals("Grid", answer.info.getValue("grid:use").name)
          assertEquals("kWh", answer.info.getValue("grid:use").unit, "converted, not its own Wh")
          assertTrue(answer.info.getValue("sensor.solar").counts)
        }
        val command = asked("recorder/statistics_during_period")
        assertEquals(JsonPrimitive("day"), command["period"])
        assertEquals(JsonPrimitive("kWh"), command.getValue("units").jsonObject["energy"])
      }

      test("a statistic card takes the recorders own total") {
        val request =
          StatisticsRequest(listOf("sensor.solar"), StatisticsSpan.Calendar("month"), total = true)
        fetch(request) { assertEquals(4.25, it.getValue(request.key).total?.change) }
        val calendar = asked("recorder/statistic_during_period").getValue("calendar").jsonObject
        assertEquals(JsonPrimitive("month"), calendar["period"])
      }

      test("today is the homes wherever the device is") {
        val request =
          StatisticsRequest(listOf("sensor.solar"), StatisticsSpan.Calendar("day"), total = true)
        // Already the 17th in UTC, still the 16th at home.
        fetch(request, at = Instant.parse("2026-06-17T02:00:00Z"), zone = null) {
          val answer = it.getValue(request.key)
          assertEquals("America/Los_Angeles", answer.timeZone)
          assertEquals(Instant.parse("2026-06-16T07:00:00Z"), answer.starts.first())
        }
        assertEquals(
          JsonPrimitive("2026-06-16T07:00:00Z"),
          asked("recorder/statistics_during_period")["start_time"],
        )
      }

      test("a fixed period without a start totals everything") {
        val span = StatisticsSpan.Fixed(null, "2026-06-01")
        val request = StatisticsRequest(listOf("sensor.solar"), span, total = true)
        fetch(request) { assertEquals(4.25, it.getValue(request.key).total?.change) }
        assertEquals(
          buildJsonObject { put("end_time", "2026-06-01T00:00:00Z") },
          asked("recorder/statistic_during_period")["fixed_period"],
        )
      }

      test("a week starts on the configured day") {
        val span = StatisticsSpan.Calendar("week", firstWeekday = "sun")
        val request = StatisticsRequest(listOf("sensor.solar"), span, total = true)
        fetch(request) {
          // The 3rd is a Wednesday.
          assertEquals(
            Instant.parse("2026-05-31T00:00:00Z"),
            it.getValue(request.key).starts.first(),
          )
        }
        val calendar = asked("recorder/statistic_during_period").getValue("calendar").jsonObject
        assertEquals(JsonPrimitive("sun"), calendar["first_weekday"])
      }

      test("a refused total still leaves the points") {
        val request =
          StatisticsRequest(listOf("sensor.solar"), StatisticsSpan.Calendar("month"), total = true)
        fetch(request, refused = setOf("recorder/statistic_during_period")) {
          val answer = it.getValue(request.key)
          assertEquals(4.0, answer.total?.change, "added up from the points")
          assertEquals(4.0, answer.buckets.getValue("sensor.solar").sumOf { p -> p?.change ?: 0.0 })
        }
      }

      test("a failed read leaves the card out") {
        val request = StatisticsRequest(listOf("sensor.solar"), StatisticsSpan.LastDays(2))
        fetch(request, refused = setOf("recorder/statistics_during_period")) {
          assertEquals(emptyMap(), it)
        }
      }
    }
}

private val now = Instant.parse("2026-06-03T12:00:00Z")

private fun answer(type: String): String =
  when (type) {
    "get_config" -> """{"time_zone":"America/Los_Angeles"}"""
    "recorder/get_statistics_metadata" ->
      """[{"statistic_id":"sensor.solar","name":null,"has_sum":true,"unit_class":"energy",
             "statistics_unit_of_measurement":"Wh"},
            {"statistic_id":"grid:use","name":"Grid","has_sum":true,"unit_class":"energy",
             "statistics_unit_of_measurement":"Wh"}]"""
    "recorder/statistics_during_period" ->
      """{"sensor.solar":[
             {"start":${ms("2026-06-01")},"end":0,"change":2.5,"sum":10.0},
             {"start":${ms("2026-06-03")},"end":0,"change":1.5,"sum":14.0}]}"""
    else -> """{"change":4.25}"""
  }

private fun ms(day: String) = Instant.parse("${day}T00:00:00Z").toEpochMilliseconds()
