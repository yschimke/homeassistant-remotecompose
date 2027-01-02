package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The commands of `custom_components/terrazzo/wall_manage.py`, over a real socket. */
val HaClientWallPanelsTest by testSuite {
  test("panels come with what they are set to and what they have") {
    home { client, _ ->
      val panel = client.wallPanels.panels().first().single()
      assertEquals("Kitchen", panel.name)
      assertTrue(panel.online)
      assertEquals(1.5f, panel.now.scale)
      assertEquals(2 to 5, panel.now.page to panel.now.pages)
      assertEquals(null, panel.settings.scale)
      assertEquals(listOf(WallPage("lovelace", "rooms")), panel.settings.pages)
    }
  }

  test("a dashboard lists its views and cards and which are hidden") {
    home { client, asked ->
      val card = client.wallPanels.content("a1").single().views.single().cards.single()
      assertEquals("Oven", card.title)
      assertTrue(card.hidden)
      assertEquals("a1", asked.last().getValue("panel_id").jsonPrimitive.content)
    }
  }

  test("a change sends only its own setting and null gives it back") {
    home { client, asked ->
      suspend fun sent(change: WallPanelChange): String {
        client.wallPanels.change("a1", change)
        return asked.last().getValue("settings").toString()
      }
      assertEquals("""{"scale":2.0}""", sent(WallPanelChange.Scale(2f)))
      assertEquals("""{"font_scale":null}""", sent(WallPanelChange.FontScale(null)))
      assertEquals("""{"layout":"rich"}""", sent(WallPanelChange.Layout(WallLayout.RICH)))
      assertEquals("""{"pages":null}""", sent(WallPanelChange.Pages(null)))
      assertEquals(
        """{"pages":[{"dashboard":"energy","view":"0"}]}""",
        sent(WallPanelChange.Pages(listOf(WallPage("energy", "0")))),
      )
      assertEquals(
        """{"hidden":[{"dashboard":"energy","view":"0","card":"ab","type":"tile","entities":["light.a"]}]}""",
        sent(
          WallPanelChange.Hidden(
            listOf(HiddenCard("energy", "0", "ab", "tile", listOf("light.a"))),
          ),
        ),
      )
    }
  }

  test("every frame of a watched panel comes in order") {
    home { client, _ ->
      val frames = client.wallPanels.watch("a1").take(3).toList()
      assertContentEquals("whole".encodeToByteArray(), frames[0].picture())
      assertEquals(4 to 2, frames[1].top to frames[1].rows)
      assertEquals(listOf(3, 5), frames[2].finger)
      assertEquals(null, frames[2].picture())
    }
  }
}

private fun home(block: suspend (HaClient, List<JsonObject>) -> Unit) = testApplication {
  val asked = mutableListOf<JsonObject>()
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
        if (type.startsWith("terrazzo/")) asked += command
        val result = if (type.endsWith("content")) CONTENT else "{}"
        send(Frame.Text("""{"id":$id,"type":"result","success":true,"result":$result}"""))
        val events =
          when {
            type.endsWith("subscribe") -> listOf(PANELS)
            type.endsWith("watch") -> FRAMES
            else -> emptyList()
          }
        events.forEach { send(Frame.Text("""{"id":$id,"type":"event","event":$it}""")) }
      }
    }
  }
  val client = HaClient(HaConfig("http://localhost", "token"), createClient {}.engine)
  try {
    client.connect()
    block(client, asked)
  } finally {
    client.close()
  }
}

private const val PANELS =
  """{"panels":[{"id":"a1","name":"Kitchen","online":true,"width":800,"height":480,"new":1,
"settings":{"scale":null,"pages":[{"dashboard":"lovelace","view":"rooms"}],"style":"classic"},
"now":{"scale":1.5,"font_scale":1.33333,"page":2,"pages":5,"dashboard":"terrazzo-panel.a1"}}]}"""

private const val CONTENT =
  """{"dashboards":[{"dashboard":"lovelace","title":"Home","views":[{"view":"rooms","title":"Rooms",
"cards":[{"card":"ab","type":"tile","title":"Oven","entities":["sensor.oven"],"hidden":true}]}]}]}"""

private val FRAMES =
  listOf(
    """{"width":800,"height":480,"top":0,"rows":480,"png":"d2hvbGU=","finger":null}""",
    """{"width":800,"height":480,"top":4,"rows":2,"png":"cm93cw==","finger":null}""",
    """{"width":800,"height":480,"top":0,"rows":0,"png":null,"finger":[3,5]}""",
  )
