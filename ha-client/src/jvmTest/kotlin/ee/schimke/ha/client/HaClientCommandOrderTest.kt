package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** Home Assistant refuses a command whose id isn't above the last one it read. */
val HaClientCommandOrderTest by testSuite {
  test("commands sent together arrive in the order of their ids") {
    testApplication {
      install(WebSockets)
      routing {
        webSocket("/api/websocket") {
          send(Frame.Text("""{"type":"auth_required"}"""))
          incoming.receive()
          send(Frame.Text("""{"type":"auth_ok"}"""))
          var last = 0
          for (frame in incoming) {
            val text = (frame as Frame.Text).readText()
            val id = Regex("\"id\":(\\d+)").find(text)!!.groupValues[1].toInt()
            send(
              Frame.Text(
                if (id > last) """{"id":$id,"type":"result","success":true,"result":null}"""
                else
                  """{"id":$id,"type":"result","success":false,"error":{"code":"id_reuse","message":"Identifier values have to increase."}}""",
              ),
            )
            last = maxOf(last, id)
          }
        }
      }
      val client = HaClient(HaConfig("http://localhost", "token"), createClient {}.engine)
      try {
        client.connect()
        val failures =
          withContext(Dispatchers.Default) {
            List(COMMANDS) { n ->
                async {
                  runCatching {
                    if (n % 2 == 0) client.subscribeEvents("state_changed")
                    else client.fireEvent("test", JsonObject(emptyMap()))
                  }
                    .exceptionOrNull()
                    ?.message
                }
              }
              .awaitAll()
              .filterNotNull()
          }
        assertEquals(emptyList(), failures)
      } finally {
        client.close()
      }
    }
  }
}

private const val COMMANDS = 200
