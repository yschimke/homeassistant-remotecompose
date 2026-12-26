package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.ListRequests
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** To-do items and calendar events come from services: Home Assistant's states don't carry them. */
val HaClientListItemsTest by testSuite {
  test("a to-do lists items and a calendars events, soonest first in the homes own time") {
    val asked = mutableListOf<JsonObject>()
    val answer = fetch(asked, ListRequests(setOf("todo.shopping"), mapOf("calendar.family" to 28)))
    assertEquals(
      """[{"summary":"Milk","status":"needs_action"},{"summary":"Tea","status":"completed"}]""",
      answer.getValue("todo.shopping").toString(),
    )
    assertEquals(
      listOf("2026-12-27", "2026-12-27T10:30", "2026-12-28T00:15"),
      answer.getValue("calendar.family").map {
        it.jsonObject.getValue("start").jsonPrimitive.content
      },
    )
    // From 10:00 at home on the 26th: the all-day event and the swim start within a day and two.
    assertEquals(
      listOf("1", "2", "2"),
      answer.getValue("calendar.family").map {
        it.jsonObject.getValue("within_days").jsonPrimitive.content
      },
    )
    val events = asked.single { it.text("service") == "get_events" }
    assertEquals("""{"duration":{"days":28}}""", events["service_data"].toString())
  }

  test("a list that can't be read doesn't hold back the others") {
    val answer =
      fetch(
        mutableListOf(),
        ListRequests(setOf("todo.broken"), mapOf("calendar.family" to 7)),
      )
    assertEquals(setOf("calendar.family"), answer.keys)
  }
}

private fun fetch(
  asked: MutableList<JsonObject>,
  requests: ListRequests,
): Map<String, JsonArray> {
  var answer: Map<String, JsonArray> = emptyMap()
  testApplication {
    install(WebSockets)
    routing {
      webSocket("/api/websocket") {
        send(Frame.Text("""{"type":"auth_required"}"""))
        incoming.receive()
        send(Frame.Text("""{"type":"auth_ok"}"""))
        for (frame in incoming) {
          val command = Json.parseToJsonElement((frame as Frame.Text).readText()).jsonObject
          val id = command.getValue("id").jsonPrimitive.int
          val reply =
            when {
              command.text("type") != "call_service" -> """"success":true,"result":null"""
              "todo.broken" in command.toString() ->
                """"success":false,"error":{"code":"home_assistant_error","message":"offline"}"""
              command.text("service") == "get_items" ->
                """"success":true,"result":{"context":{},"response":{"todo.shopping":$ITEMS}}"""
              else ->
                """"success":true,"result":{"context":{},"response":{"calendar.family":$EVENTS}}"""
            }
          if (command.text("type") == "call_service") asked += command
          send(Frame.Text("""{"id":$id,"type":"result",$reply}"""))
        }
      }
    }
    val client = HaClient(HaConfig("http://localhost", "token"), createClient {}.engine)
    try {
      client.connect()
      answer = client.fetchListItems(requests, TimeZone.of("Europe/Tallinn"), NOW)
    } finally {
      client.close()
    }
  }
  return answer
}

private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content

private val NOW = Instant.parse("2026-12-26T08:00:00Z")

private const val ITEMS =
  """{"items":[{"summary":"Milk","status":"needs_action"},{"summary":"Tea","status":"completed"}]}"""

private const val EVENTS =
  """{"events":[{"start":"2026-12-27T22:15:00+00:00","summary":"Late call"},{"start":"2026-12-27T08:30:00+00:00","summary":"Swim"},{"start":"2026-12-27","summary":"Holiday"}]}"""
