package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The Terrazzo integration's silent push commands, as the phone calls them. */
val HaClientTerrazzoPushTest by testSuite {
  test("registering sends the token and relay and returns what ha is to call") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(
      commands,
      { id ->
        """{"id":$id,"type":"result","success":true,"result":
          {"push_url":"http://127.0.0.1:8123/api/terrazzo/push/hook","push_token":"secret"}}"""
      },
    ) { client ->
      val result = client.registerTerrazzoPush("hook", "fcm-token", "https://relay.test/haPush")
      assertEquals("http://127.0.0.1:8123/api/terrazzo/push/hook", result.string("push_url"))
      assertEquals("secret", result.string("push_token"))
    }
    val command = commands.single()
    assertEquals("terrazzo/push/register", command.string("type"))
    assertEquals("hook", command.string("webhook_id"))
    assertEquals("fcm-token", command.string("fcm_token"))
    assertEquals("https://relay.test/haPush", command.string("relay_url"))
  }

  test("taking returns the held messages in order") {
    fakeHa(
      mutableListOf(),
      { id ->
        """{"id":$id,"type":"result","success":true,"result":{"messages":[
          {"message":"Washer done","title":"Laundry","data":{"tag":"washer"}},
          {"message":"Second"}]}}"""
      },
    ) { client ->
      val held = client.takeTerrazzoPushes("hook")
      assertEquals(listOf("Washer done", "Second"), held.map { it.string("message") })
      assertEquals("washer", HaPushNotification.parse(held.first())?.tag)
    }
  }

  test("watching sends the entities and lease and returns the lease granted") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(
      commands,
      { id -> """{"id":$id,"type":"result","success":true,"result":{"lease_seconds":120}}""" },
    ) { client ->
      assertEquals(120, client.watchTerrazzoStates("hook", listOf("cover.garage", "sun.sun"), 120))
    }
    val command = commands.single()
    assertEquals("terrazzo/push/watch", command.string("type"))
    assertEquals("hook", command.string("webhook_id"))
    assertEquals(
      listOf("cover.garage", "sun.sun"),
      command.getValue("entity_ids").jsonArray.map { it.jsonPrimitive.content },
    )
    assertEquals(120, command.getValue("lease_seconds").jsonPrimitive.int)
  }

  test("without the integration the command is refused") {
    fakeHa(
      mutableListOf(),
      { id ->
        """{"id":$id,"type":"result","success":false,
          "error":{"code":"unknown_command","message":"Unknown command."}}"""
      },
    ) { client ->
      val refused =
        assertFailsWith<HaCommandException> {
          client.registerTerrazzoPush("hook", "t", "https://r")
        }
      assertEquals("unknown_command", refused.code)
    }
  }

  test("the design server is asked for and a link opens only the page named") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(
      commands,
      { id ->
        if (id == 1)
          """{"id":$id,"type":"result","success":true,"result":
            {"available":true,"url":"/api/terrazzo/designs","panel":"/hassio/ingress/x_card_designs"}}"""
        else
          """{"id":$id,"type":"result","success":true,"result":
            {"url":"/api/terrazzo/designs-open/nonce"}}"""
      },
    ) { client ->
      assertEquals("true", client.terrazzoDesignServer().string("available"))
      assertEquals(
        "/api/terrazzo/designs-open/nonce",
        client.terrazzoDesignLink("/ui-builder/card-x"),
      )
    }
    assertEquals("terrazzo/design_server", commands[0].string("type"))
    assertEquals("terrazzo/design_server/open", commands[1].string("type"))
    assertEquals("/ui-builder/card-x", commands[1].string("path"))
  }

  test("card selections are read and changed as the authenticated user") {
    val commands = mutableListOf<JsonObject>()
    val fingerprint = "a".repeat(64)
    fakeHa(
      commands,
      { id ->
        """{"id":$id,"type":"result","success":true,"result":{"cards":{"$fingerprint":"user:door"}}}"""
      },
    ) { client ->
      assertEquals(mapOf(fingerprint to "user:door"), client.terrazzoDesignSelections())
      client.setTerrazzoDesignSelection(fingerprint, "user:door")
      client.setTerrazzoDesignSelection(fingerprint, null)
    }
    assertEquals("terrazzo/design_selections/get", commands[0].string("type"))
    assertEquals("terrazzo/design_selections/set", commands[1].string("type"))
    assertEquals(fingerprint, commands[1].string("card"))
    assertEquals("user:door", commands[1].string("design_id"))
    assertEquals(kotlinx.serialization.json.JsonNull, commands[2]["design_id"])
  }
}

private fun fakeHa(
  commands: MutableList<JsonObject>,
  answer: (Int) -> String,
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
        synchronized(commands) { commands += command }
        send(Frame.Text(answer(command.getValue("id").jsonPrimitive.int)))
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

private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
