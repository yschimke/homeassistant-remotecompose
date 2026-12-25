package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.HistoryPoint
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What a chart asks the recorder for: a thermostat's temperatures are in its attributes. */
val HaClientHistoryTest by testSuite {
  testFixture {
    object {
      val asked = mutableListOf<JsonObject>()

      fun fetch(
        withAttributes: Boolean,
        check: (Map<String, List<HistoryPoint>>) -> Unit,
      ) = testApplication {
        install(WebSockets)
        routing {
          webSocket("/api/websocket") {
            send(Frame.Text("""{"type":"auth_required"}"""))
            incoming.receive()
            send(Frame.Text("""{"type":"auth_ok"}"""))
            for (frame in incoming) {
              val command = Json.parseToJsonElement((frame as Frame.Text).readText()).jsonObject
              val id = command.getValue("id").jsonPrimitive.int
              val ids = command["entity_ids"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
              if (ids.isNotEmpty()) asked += command
              val result = ids.joinToString(",") { """"$it":[${point(command)}]""" }
              send(
                Frame.Text("""{"id":$id,"type":"result","success":true,"result":{$result}}"""),
              )
            }
          }
        }
        val client = HaClient(HaConfig("http://localhost", "token"), createClient {}.engine)
        try {
          client.connect()
          check(
            client.fetchHistory(
              listOf("sensor.power", "climate.hall"),
              Instant.fromEpochSeconds(0),
              withAttributes = withAttributes,
            ),
          )
        } finally {
          client.close()
        }
      }
    }
  } asContextForEach
    {
      test("a charts history carries the attributes it draws") {
        fetch(withAttributes = true) { history ->
          val at = Instant.fromEpochMilliseconds(100_500)
          assertEquals(
            HistoryPoint(
              at,
              "heat",
              JsonObject(mapOf("current_temperature" to JsonPrimitive(19.5))),
            ),
            history.getValue("climate.hall").single(),
          )
          assertEquals(HistoryPoint(at, "heat"), history.getValue("sensor.power").single())
        }
        val climate = asked.single { "climate.hall" in it.getValue("entity_ids").toString() }
        // Minimal responses drop the attributes of every point but the first and last.
        assertEquals(JsonPrimitive(false), climate["minimal_response"])
        assertEquals(JsonPrimitive(false), climate["no_attributes"])
        val sensor = asked.single { "sensor.power" in it.getValue("entity_ids").toString() }
        assertEquals(JsonPrimitive(true), sensor["no_attributes"])
      }

      test("a dashboard graphs history stays minimal") {
        fetch(withAttributes = false) { history ->
          assertEquals(setOf("sensor.power", "climate.hall"), history.keys)
        }
        assertEquals(JsonPrimitive(true), asked.single()["no_attributes"])
      }
    }
}

private fun point(command: JsonObject): String =
  if (command["no_attributes"] == JsonPrimitive(true)) """{"s":"heat","lu":100.5}"""
  else """{"s":"heat","a":{"current_temperature":19.5,"friendly_name":"Hall"},"lc":90,"lu":100.5}"""
