package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.HaConfig
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Talking on a computer: Home Assistant's own voice assistant, over a real socket. */
val AssistSpeechTest by testSuite {
  test("it hears through the home's voice assistant") {
    talking(heard = "turn off the lights") { speech, home, audio ->
      val partial = mutableListOf<String>()
      assertEquals("turn off the lights", speech.listen(partial::add))
      assertEquals(listOf("turn off the lights"), partial)
      // The microphone's sound, after the byte that says which command reads it.
      assertTrue(home.sound.isNotEmpty())
      home.sound.forEach { assertContentEquals(byteArrayOf(HANDLER.toByte()) + LOUD, it) }
      assertTrue(audio.closed, "the microphone is let go of")
      assertEquals(0f, speech.level)
    }
  }

  test("an engine that finds the end itself isn't cut short") {
    // Home Assistant Cloud: nothing says that someone began, and the words take a while.
    talking(heard = "a long story", endsItself = true) { speech, _, _ ->
      assertEquals("a long story", speech.listen {})
    }
  }

  test("words it can't make out are silence") {
    talking(heard = null) { speech, _, _ -> assertNull(speech.listen {}) }
  }

  test("a home with no speech engine says where to choose one") {
    talking(engine = null) { speech, _, audio ->
      val failure = assertFailsWith<SpeechUnavailable> { speech.listen {} }
      assertEquals("/config/voice-assistants/assistants", failure.settingsPath)
      assertTrue(!audio.opened, "nothing is recorded for it")
    }
  }

  test("a reply is read in the assistant's voice") {
    talking(heard = "hello") { speech, home, audio ->
      speech.listen {}
      assertTrue(speech.speaks)
      speech.speak("Good evening.")
      val asked = Json.parseToJsonElement(home.spoken.single()).jsonObject
      assertEquals("Good evening.", asked.getValue("message").jsonPrimitive.content)
      assertEquals("tts.home", asked.getValue("engine_id").jsonPrimitive.content)
      assertEquals(22_050, audio.played.single().rate)
      assertContentEquals(LOUD, audio.played.single().data)
    }
  }

  test("a home with no voice leaves replies to be read") {
    talking(heard = "hello", voice = null) { speech, home, _ ->
      speech.listen {}
      assertTrue(!speech.speaks)
      speech.speak("Good evening.")
      assertTrue(home.spoken.isEmpty())
    }
  }

  test("a sound of unknown length is all that follows") {
    assertContentEquals(LOUD, PcmSound.ofWav(wav(LOUD, length = -1)).data)
    assertContentEquals(LOUD, PcmSound.ofWav(wav(LOUD, length = 0)).data)
  }

  test("something other than sound is refused") {
    assertFailsWith<IllegalArgumentException> {
      PcmSound.ofWav("ID3 not a wav".encodeToByteArray())
    }
  }

  test("loudness goes from quiet to loud") {
    assertEquals(0f, loudness(ByteArray(320)))
    assertTrue(loudness(LOUD) > 0.8f)
    assertEquals(0f, loudness(byteArrayOf()))
  }
}

private const val HANDLER = 7

/** Eighty samples of a loud square wave. */
private val LOUD = ByteArray(160) { if (it % 2 == 0) 0 else if (it % 4 == 1) 0x40 else -0x40 }

private class HomeHeard {
  val sound = CopyOnWriteArrayList<ByteArray>()
  val spoken = CopyOnWriteArrayList<String>()
}

private class FakeAudio : ChatAudio {
  @Volatile var opened = false
  @Volatile var closed = false
  val played = mutableListOf<PcmSound>()

  override fun record(): Flow<ByteArray> = flow {
    opened = true
    try {
      while (true) {
        emit(LOUD)
        delay(5)
      }
    } finally {
      closed = true
    }
  }

  override suspend fun play(sound: PcmSound) {
    played += sound
  }
}

private fun wav(sound: ByteArray, length: Int = sound.size): ByteArray =
  ByteBuffer.allocate(44 + sound.size)
    .order(ByteOrder.LITTLE_ENDIAN)
    .put("RIFF".encodeToByteArray())
    .putInt(length)
    .put("WAVEfmt ".encodeToByteArray())
    .putInt(16)
    .putShort(1)
    .putShort(1)
    .putInt(22_050)
    .putInt(44_100)
    .putShort(2)
    .putShort(16)
    .put("data".encodeToByteArray())
    .putInt(length)
    .put(sound)
    .array()

/** A Home Assistant whose voice assistant hears [heard] once some sound has come. */
private fun talking(
  heard: String? = "",
  engine: String? = "stt.home",
  voice: String? = "tts.home",
  endsItself: Boolean = false,
  check: suspend (AssistSpeech, HomeHeard, FakeAudio) -> Unit,
) = runBlocking {
  val home = HomeHeard()
  fun quoted(text: String?) = text?.let { "\"$it\"" } ?: "null"
  val server =
    embeddedServer(CIO, port = 0, host = "127.0.0.1") {
        install(WebSockets)
        routing {
          post("/api/tts_get_url") {
            home.spoken += call.receiveText()
            call.respondText(
              """{"url":"http://elsewhere.invalid/x.wav","path":"/api/tts_proxy/x.wav"}""",
              ContentType.Application.Json,
            )
          }
          get("/api/tts_proxy/x.wav") {
            call.respondBytes(wav(LOUD), ContentType.parse("audio/wav"), HttpStatusCode.OK)
          }
          webSocket("/api/websocket") {
            suspend fun say(text: String) = send(Frame.Text(text))
            say("""{"type":"auth_required","ha_version":"2026.11.0"}""")
            incoming.receive()
            say("""{"type":"auth_ok","ha_version":"2026.11.0"}""")
            var run = 0
            for (frame in incoming) {
              if (frame is Frame.Binary) {
                home.sound += frame.readBytes()
                suspend fun event(type: String, data: String) =
                  say("""{"id":$run,"type":"event","event":{"type":"$type","data":$data}}""")
                if (home.sound.size == 1)
                  event(
                    "stt-start",
                    """{"audio_processing":{"requires_external_vad":${!endsItself}}}""",
                  )
                if (home.sound.size == 3) {
                  if (endsItself) delay(9_000) else event("stt-vad-start", """{"timestamp":300}""")
                  event("stt-vad-end", """{"timestamp":900}""")
                  if (heard == null)
                    event("error", """{"code":"stt-no-text-recognized","message":"No text"}""")
                  else event("stt-end", """{"stt_output":{"text":" $heard "}}""")
                }
                continue
              }
              val command = Json.parseToJsonElement((frame as? Frame.Text ?: continue).readText())
              val id = command.jsonObject.getValue("id").jsonPrimitive.int
              when (command.jsonObject.getValue("type").jsonPrimitive.content) {
                "assist_pipeline/pipeline/get" ->
                  say(
                    """{"id":$id,"type":"result","success":true,"result":{"id":"p1","name":"Home",
                      "stt_engine":${quoted(engine)},"tts_engine":${quoted(voice)},
                      "tts_language":"en-GB","tts_voice":null,"wake_word_id":null}}""",
                  )
                "assist_pipeline/run" -> {
                  run = id
                  say("""{"id":$id,"type":"result","success":true,"result":null}""")
                  say(
                    """{"id":$id,"type":"event","event":{"type":"run-start","data":
                      {"pipeline":"p1","runner_data":{"stt_binary_handler_id":$HANDLER}}}}""",
                  )
                }
                else -> say("""{"id":$id,"type":"result","success":true,"result":null}""")
              }
            }
          }
        }
      }
      .start(wait = false)
  val client =
    HaClient(HaConfig("http://127.0.0.1:${server.engine.resolvedConnectors().first().port}", "t"))
  try {
    client.connect()
    val audio = FakeAudio()
    check(AssistSpeech(client, audio), home, audio)
  } finally {
    client.close()
    server.stop(0, 1_000)
  }
}
