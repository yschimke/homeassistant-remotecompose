package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The camera's side of WebRTC as Home Assistant 2026.12 speaks it (`camera/webrtc.py`). */
val HaClientCameraWebRtcTest by testSuite {
  testFixture {
    object {
      val commands = CopyOnWriteArrayList<JsonObject>()

      fun withHomeAssistant(
        results: Map<String, String> = emptyMap(),
        events: List<String> = emptyList(),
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
              commands += command
              val id = command.getValue("id").jsonPrimitive.int
              val result = results[command.text("type")] ?: """"success":true,"result":null"""
              send(Frame.Text("""{"id":$id,"type":"result",$result}"""))
              if (command.text("type") == "camera/webrtc/offer") {
                events.forEach { send(Frame.Text("""{"id":$id,"type":"event","event":$it}""")) }
              }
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
    }
  } asContextForEach
    {
      test("a nest cameras config names its data channel") {
        withHomeAssistant(
          mapOf(
            "camera/webrtc/get_client_config" to
              """"success":true,"result":{"configuration":{"iceServers":[
            {"urls":"stun:stun.home-assistant.io:80"},
            {"urls":["turn:a","turn:b"],"username":"u","credential":"c"}]},
            "dataChannel":"dataSendChannel"}""",
          ),
        ) { client ->
          assertEquals(
            WebRtcClientConfig(
              listOf(
                WebRtcClientConfig.IceServer(listOf("stun:stun.home-assistant.io:80")),
                WebRtcClientConfig.IceServer(listOf("turn:a", "turn:b"), "u", "c"),
              ),
              "dataSendChannel",
            ),
            client.cameraWebRtc.clientConfig("camera.back_door"),
          )
          assertEquals("camera.back_door", commands.last().text("entity_id"))
        }
      }

      test("a camera without web rtc has no config") {
        withHomeAssistant(
          mapOf(
            "camera/webrtc/get_client_config" to
              """"success":false,"error":{"code":"webrtc_get_client_config_failed",
            "message":"Camera does not support WebRTC, frontend_stream_types={'hls'}"}""",
          ),
        ) { client ->
          assertNull(client.cameraWebRtc.clientConfig("camera.yard"))
        }
      }

      test("an offers answers arrive in order and leaving ends the stream") {
        withHomeAssistant(
          events =
            listOf(
              """{"type":"session","session_id":"s1"}""",
              """{"type":"candidate","candidate":{"candidate":"candidate:1","sdpMid":"0","sdpMLineIndex":0}}""",
              """{"type":"something_new"}""",
              """{"type":"answer","answer":"v=0"}""",
              """{"type":"error","code":"webrtc_offer_failed","message":"Nest API error"}""",
            ),
        ) { client ->
          val signals = client.cameraWebRtc.offer("camera.back_door", "v=0 offer").take(4).toList()
          assertEquals(
            listOf(
              WebRtcSignal.Session("s1"),
              WebRtcSignal.Candidate(WebRtcCandidate("candidate:1", "0", 0)),
              WebRtcSignal.Answer("v=0"),
              WebRtcSignal.Error("webrtc_offer_failed", "Nest API error"),
            ),
            signals,
          )
          val offer = commands.first { it.text("type") == "camera/webrtc/offer" }
          assertEquals("v=0 offer", offer.text("offer"))
          // Home Assistant stops the camera's stream when the offer is unsubscribed.
          val left = commands.last()
          assertEquals("unsubscribe_events", left.text("type"))
          assertEquals(offer.text("id"), left.text("subscription"))
        }
      }

      test("a candidate names its session") {
        withHomeAssistant { client ->
          client.cameraWebRtc.addCandidate(
            "camera.yard",
            "s1",
            WebRtcCandidate("candidate:2", "1", 1),
          )
          val sent = commands.last()
          assertEquals("camera/webrtc/candidate", sent.text("type"))
          assertEquals("s1", sent.text("session_id"))
          assertEquals(
            Json.parseToJsonElement(
              """{"candidate":"candidate:2","sdpMid":"1","sdpMLineIndex":1}""",
            ),
            sent.getValue("candidate"),
          )
        }
      }
    }
}

private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
