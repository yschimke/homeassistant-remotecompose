package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.rc.components.HaAction
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

private const val STATES =
  """[{"entity_id":"light.strip","state":"on","attributes":{"friendly_name":"Strip"}},
    {"entity_id":"light.lamp","state":"on","attributes":{"friendly_name":"Lamp"}}]"""

/** A home with a WLED light and another, as Home Assistant's WebSocket API tells of it. */
private class FakeHome(terrazzo: Boolean = false) : AutoCloseable {
  val sent = CopyOnWriteArrayList<JsonObject>()
  private val sessions = CopyOnWriteArrayList<WebSocketSession>()
  val answers =
    ConcurrentHashMap(
      mapOf(
        "get_states" to STATES,
        "get_config" to """{"components":[],"unit_system":{"temperature":"°C"}}""",
        "auth/current_user" to """{"id":"me"}""",
        "config/entity_registry/list_for_display" to
          """{"entities":[{"ei":"light.strip","pl":"wled","di":"d1"},
          {"ei":"light.lamp","pl":"hue","di":"d2"}]}""",
        "config/device_registry/list" to
          """[{"id":"d1","name":"Shelf"},{"id":"d2","name":"Lamp"}]""",
        "config/area_registry/list" to "[]",
        "subscribe_events" to "null",
        "subscribe_entities" to "null",
        "call_service" to "{}",
      ),
    )

  init {
    if (terrazzo) {
      answers +=
        mapOf(
          "terrazzo/info" to """{"version":"9.0.0","protocol":1,"min_client_protocol":1}""",
          "terrazzo/design_selections/get" to """{"cards":{}}""",
          "lovelace/config" to
            """{"views":[{"cards":[{"type":"tile","entity":"light.strip"},
              {"type":"tile","entity":"light.lamp"}]}]}""",
        )
    }
  }

  private val server =
    embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        install(WebSockets)
        routing {
          webSocket("/api/websocket") {
            send(Frame.Text("""{"type":"auth_required","ha_version":"2026.12.0"}"""))
            incoming.receive()
            send(Frame.Text("""{"type":"auth_ok","ha_version":"2026.12.0"}"""))
            sessions += this
            for (frame in incoming) {
              val command = json((frame as? Frame.Text ?: continue).readText())
              sent += command
              val id = command.getValue("id")
              val result = answers[command.text("type")]
              send(
                Frame.Text(
                  if (result != null)
                    """{"id":$id,"type":"result","success":true,"result":$result}"""
                  else
                    """{"id":$id,"type":"result","success":false,
                      "error":{"code":"unknown_command","message":"unknown"}}""",
                ),
              )
            }
          }
        }
      }
      .start(wait = false)

  suspend fun address() =
    HomeAddress.parse("http://127.0.0.1:${server.engine.resolvedConnectors().first().port}")!!

  fun commands(type: String) = sent.filter { it.text("type") == type }

  /** Says that something in [registry] changed. */
  suspend fun registryChanged(registry: String) {
    val type = "${registry}_registry_updated"
    val id = commands("subscribe_events").last { it.text("event_type") == type }.getValue("id")
    val event = """{"event_type":"$type","data":{"action":"update"}}"""
    sessions.last().send(Frame.Text("""{"id":$id,"type":"event","event":$event}"""))
  }

  /** Sends [event] to whoever subscribed last to entities. */
  suspend fun entities(event: String) {
    val id = commands("subscribe_entities").last().getValue("id")
    sessions.last().send(Frame.Text("""{"id":$id,"type":"event","event":$event}"""))
  }

  suspend fun hangUp() = sessions.last().close()

  override fun close() = server.stop(0, 1_000)
}

private fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.contentOrNull

private object SaysYes : SignInBrowser {
  override suspend fun authorize(url: String, redirectUri: String) =
    "$redirectUri?code=abc&state=${io.ktor.http.Url(url).parameters["state"]}"
}

/** Runs [block] with an app for WLED signed in to [fake]. */
private suspend fun withLiveHome(fake: FakeHome, block: suspend (LiveHome) -> Unit) = fake.use {
  // A socket keeps real time, not a test's.
  withContext(Dispatchers.Default) {
    val identity = AppIdentity("https://example.com/", "app://home-assistant")
    val app =
      HomeApp(
        id = "wled",
        name = "WLED",
        scope = HomeScope(EntityRule(integration = "wled")),
        template = """{"id":"wled","groups":[]}""",
        identity = identity,
      )
    val http =
      HttpClient(
        mockHome {
          respond(
            """{"access_token":"t","refresh_token":"r","expires_in":1800}""",
            HttpStatusCode.OK,
          )
        },
      )
    val signIn = HomeSignIn(identity, SaysYes, InMemorySecretStore(), http)
    signIn.signIn(fake.address())
    val home = LiveHome(app, signIn, selectionAge = 50.milliseconds)
    val run = launch { home.run() }
    withTimeout(20.seconds) { block(home) }
    run.cancel()
  }
}

val LiveHomeTest by testSuite {
  test("only the entities in scope are shown and followed") {
    val fake = FakeHome()
    withLiveHome(fake) { home ->
      val state = home.state.first { it.loaded }
      assertEquals(setOf("light.strip"), state.snapshot.states.keys)
      assertEquals(mapOf("d1" to "Shelf"), state.deviceNames)
      while (fake.commands("subscribe_entities").isEmpty()) kotlinx.coroutines.delay(20)
      assertEquals(
        listOf("light.strip"),
        fake.commands("subscribe_entities").single().getValue("entity_ids").jsonArray.map {
          it.jsonPrimitive.content
        },
      )
      fake.entities("""{"c":{"light.strip":{"+":{"s":"off"}}}}""")
      home.state.first { it.snapshot.states["light.strip"]?.state == "off" }
    }
  }

  test("a device's new name is followed") {
    val fake = FakeHome()
    withLiveHome(fake) { home ->
      home.state.first { it.loaded }
      fake.answers["config/device_registry/list"] = """[{"id":"d1","name":"Desk"}]"""
      fake.registryChanged("device")
      home.state.first { it.deviceNames == mapOf("d1" to "Desk") }
    }
  }

  test("an area's new name is followed") {
    val fake = FakeHome()
    withLiveHome(fake) { home ->
      home.state.first { it.loaded }
      fake.answers["config/area_registry/list"] = """[{"area_id":"a1","name":"Study"}]"""
      fake.registryChanged("area")
      home.state.first { it.snapshot.areas.values.any { area -> area.name == "Study" } }
    }
  }

  test("an action outside the scope is never sent") {
    val fake = FakeHome()
    withLiveHome(fake) { home ->
      home.state.first { it.loaded }
      home.call(HaAction.CallService("light", "toggle", "light.strip"))
      assertFailsWith<HomeCallException> {
        home.call(HaAction.CallService("light", "toggle", "light.lamp"))
      }
      assertEquals(1, fake.commands("call_service").size)
    }
  }

  test("a connection that goes is made again") {
    val fake = FakeHome()
    withLiveHome(fake) { home ->
      home.state.first { it.connection == HomeConnection.Connected }
      fake.hangUp()
      home.state.first { it.connection != HomeConnection.Connected }
      home.state.first { it.connection == HomeConnection.Connected }
      assertEquals(2, fake.commands("get_states").size)
    }
  }

  test("a home without Terrazzo works, and has nothing to customise") {
    withLiveHome(FakeHome()) { home ->
      home.state.first { it.loaded }
      assertNull(home.state.value.terrazzo)
      assertFailsWith<HomeCallException> { home.customise(HomePlan(null, "", emptyList(), null)) }
    }
  }

  test("a home with Terrazzo gives the app its own cards") {
    withLiveHome(FakeHome(terrazzo = true)) { home ->
      val cards = home.state.first { it.terrazzo?.cards != null }.terrazzo?.cards.orEmpty()
      assertEquals(listOf("tile", "tile"), cards.map { it.type })
    }
  }

  test("a design chosen on another device is followed") {
    val fake = FakeHome(terrazzo = true)
    withLiveHome(fake) { home ->
      home.state.first { it.terrazzo?.designs?.isEmpty() == true }
      fake.answers["terrazzo/design_selections/get"] = """{"cards":{"card":"design"}}"""
      home.state.first { it.terrazzo?.designs == mapOf("card" to "design") }
    }
  }

  test("the app's address is named after it") {
    val fake = FakeHome(terrazzo = true)
    withLiveHome(fake) { home ->
      home.state.first { it.terrazzo?.cards != null }
      assertEquals("app-wled", fake.commands("lovelace/config").last().text("url_path"))
    }
  }
}
