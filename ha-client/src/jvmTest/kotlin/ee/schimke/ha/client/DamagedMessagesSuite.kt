package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What one bad value in a Home Assistant message costs: the entity, area or dashboard it belongs
 * to, never the rest of the answer or the connection.
 */
val DamagedMessagesSuite by testSuite {
  // Each answer's first item is damaged, one value at a time; its last is sound and must survive.
  val lists =
    mapOf<String, Pair<String, suspend (HaClient) -> Any?>>(
      "get_states" to
        ("""[{"entity_id":"light.a","state":"on","attributes":{"brightness":7},
           "last_changed":"2026-01-01T00:00:00+00:00","last_updated":"2026-01-01T00:00:00+00:00"},
           {"entity_id":"light.last","state":"off","attributes":{}}]""" to
          {
            it.fetchStates()["light.last"]?.state
          }),
      "config/area_registry/list" to
        ("""[{"area_id":"a","name":"A","floor_id":"f","icon":"mdi:sofa","aliases":["x"]},
           {"area_id":"last","name":"off"}]""" to
          {
            it.fetchAreas()["last"]?.name
          }),
      "lovelace/dashboards/list" to
        ("""[{"url_path":"a-b","title":"A","icon":"mdi:home"},
           {"url_path":"last-one","title":"off"}]""" to
          { client ->
            client.listDashboards().last().title
          }),
      "persistent_notification/get" to
        ("""[{"notification_id":"a","title":"A","message":"B","created_at":"now"},
           {"notification_id":"last","message":"off"}]""" to
          { client ->
            client.fetchPersistentNotifications().last().message
          }),
      "config/entity_registry/list_for_display" to
        ("""[{"ei":"light.a","di":"d","pl":"hue","tk":"t","dp":1,"ai":"a","ec":0,"hb":true},
           {"ei":"light.last","pl":"off"}]""" to
          {
            it.fetchDevices()["light.last"]?.integration
          }),
      "config/device_registry/list" to
        ("""[{"id":"d","manufacturer":"M","model":"N","area_id":"a"},
           {"id":"last","manufacturer":"off"}]""" to
          {
            it.fetchDevices()["light.last"]?.manufacturer
          }),
    )
  for ((command, case) in lists) {
    val (sound, read) = case
    test("$command keeps its other items") {
      val items = Json.parseToJsonElement(sound) as JsonArray
      var answer: JsonElement = items
      connected({ type ->
        when {
          type != command && type == "config/entity_registry/list_for_display" ->
            Json.parseToJsonElement("""{"entities":[{"ei":"light.last","di":"last"}]}""")
          type != command -> JsonArray(emptyList())
          type == "config/entity_registry/list_for_display" ->
            JsonObject(mapOf("entities" to answer))
          else -> answer
        }
      }) { client ->
        assertEquals("off", read(client), "undamaged")
        for (replacement in REPLACEMENTS) {
          answer = JsonArray(listOf(replacement, items.last()))
          assertEquals("off", read(client), "the item as $replacement")
          for (key in items.first().jsonObject.keys) {
            answer =
              JsonArray(
                listOf(JsonObject(items.first().jsonObject + (key to replacement)), items.last()),
              )
            assertEquals("off", read(client), "$key as $replacement")
          }
        }
        for (key in items.first().jsonObject.keys) {
          answer = JsonArray(listOf(JsonObject(items.first().jsonObject - key), items.last()))
          assertEquals("off", read(client), "without $key")
        }
      }
    }
  }

  // Sent ahead of every answer; the answer still arrives, on the same connection.
  for (odd in
    listOf(
      "null",
      "7",
      "[]",
      "{}",
      """{"id":{},"type":"result"}""",
      """{"id":[1],"type":"event"}""",
      """{"id":999,"type":{}}""",
      """{"id":999,"type":"event"}""",
      """{"id":999,"type":"event","event":null}""",
      """{"id":999,"type":"event","event":[1]}""",
      """{"id":999,"type":"some_future_type"}""",
    )) {
    test("the connection survives $odd") {
      connected({ JsonArray(emptyList()) }, before = odd) { client ->
        repeat(2) { assertEquals(emptyMap(), client.fetchAreas()) }
        assertEquals(HaClient.ConnectionState.Ready, client.state.value)
      }
    }
  }

  testSuite("a state change") {
    val before = HaSnapshot(states = mapOf("light.a" to EntityState("light.a", "on")))
    val state = buildJsonObject {
      put("entity_id", "light.a")
      put("state", "off")
      put("attributes", JsonObject(emptyMap()))
    }

    fun after(newState: JsonElement) =
      before.withStateEvent(
        buildJsonObject {
          put(
            "data",
            buildJsonObject {
              put("entity_id", "light.a")
              put("new_state", newState)
            },
          )
        },
      )

    test("that is sound is taken") {
      assertEquals("off", after(state).states["light.a"]?.state)
    }

    test("to null removes the entity") {
      assertTrue(after(JsonNull).states.isEmpty())
    }

    for (key in listOf("entity_id", "state", "attributes")) {
      test("with a damaged $key leaves the entity or changes it") {
        for (replacement in REPLACEMENTS) {
          val states = after(JsonObject(state + (key to replacement))).states
          assertEquals(setOf("light.a"), states.keys, "$key as $replacement")
        }
      }
    }

    test("that is not an object leaves the entity as it was") {
      for (replacement in REPLACEMENTS.filter { it !is JsonNull && it !is JsonObject }) {
        assertEquals(before, after(replacement), "$replacement")
      }
    }
  }
}

private val REPLACEMENTS: List<JsonElement> =
  listOf(
    JsonNull,
    JsonPrimitive(true),
    JsonPrimitive(-7.5),
    JsonPrimitive("text"),
    JsonArray(emptyList()),
    JsonArray(listOf(JsonNull)),
    JsonObject(emptyMap()),
  )

private fun connected(
  answer: (type: String) -> JsonElement,
  before: String? = null,
  block: suspend (HaClient) -> Unit,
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
        val type = command.getValue("type").jsonPrimitive.content
        if (before != null) send(Frame.Text(before))
        send(Frame.Text("""{"id":$id,"type":"result","success":true,"result":${answer(type)}}"""))
      }
    }
  }
  val client = HaClient(HaConfig("http://localhost", "token"), createClient {}.engine)
  try {
    client.connect()
    block(client)
  } finally {
    client.close()
  }
}
