package ee.schimke.terrazzo.core.capture

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

val SessionRecorderTest by testSuite {
  testFixture {
    object {
      val dir = createTempDirectory("capture").toFile()

      var now = 0L

      fun cleanUp() {
        dir.deleteRecursively()
      }

      fun recorder(
        limits: SessionRecorder.Limits = SessionRecorder.Limits(),
        onLimit: (String) -> Unit = {},
      ) =
        SessionRecorder(
          dir.resolve("work"),
          CaptureManifest(startedAtMs = 1_000),
          CaptureRedactor(listOf("https://ha.example.org:8123")),
          limits,
          nowMs = { now },
          onLimit = onLimit,
        )

      fun SessionRecorder.read(): CaptureArchive =
        CaptureArchive.read(finish(dir.resolve("out.zip")))
    }
  }
    .closeWith { cleanUp() }
    .asContextForEach {
      test("records when each state arrived and when it was shown") {
        val recorder = recorder()
        recorder.states(home(door("closed", 0), EntityState("person.someone", "home")))
        recorder.show(home(door("closed", 0)))
        now = 500
        recorder.states(home(door("opening", 20), EntityState("person.someone", "away")))
        now = 900
        recorder.shown("dashboard-tile-1", listOf(DOOR), home(door("opening", 20)))

        val events = recorder.read().events
        val states = events.filterIsInstance<CaptureEvent.State>()
        assertEquals(listOf("closed" to 0L, "opening" to 500L), states.map { it.state to it.t })
        val shown = events.filterIsInstance<CaptureEvent.Shown>()
        assertEquals(listOf("closed 0%", "opening 20%"), shown.map { it.states.getValue(DOOR) })
        assertEquals(900, shown.last().t)
        // Nothing on screen uses it, so it is left out.
        assertFalse(events.any { "person.someone" in it.toString() })
      }

      test("a state only the screen has is recorded once from there") {
        val recorder = recorder()
        recorder.show(home(door("closed", 0)))
        recorder.show(home(door("closed", 0)))
        recorder.shown("dashboard-tile-1", listOf(DOOR), home(door("open", 100)))
        val events = recorder.read().events
        assertEquals(
          listOf("closed", "open"),
          events.filterIsInstance<CaptureEvent.State>().map { it.state },
        )
        assertTrue(events.filterIsInstance<CaptureEvent.State>().all { it.via == "screen" })
        assertEquals(1, events.count { it is CaptureEvent.Card })
      }

      test("a picture is recorded again only when it changed") {
        val recorder = recorder()
        for ((at, picture) in listOf(1L to 9, 2L to 9, 3L to 8, 4L to 9)) {
          recorder.image("/api/camera_proxy/camera.door", byteArrayOf(picture.toByte()), "png", at)
        }
        val capture = recorder.read()
        assertEquals(
          listOf(1L to 9, 3L to 8, 4L to 9),
          capture.events.filterIsInstance<CaptureEvent.Image>().map {
            it.t to capture.file(it.file).single().toInt()
          },
        )
      }

      test("nothing that opens the home reaches the capture") {
        val recorder = recorder()
        val token = "0123456789abcdef0123456789abcdef"
        val picture = "/api/camera_proxy/camera.door?token=$token"
        val state =
          door(
            "closed",
            0,
            "access_token" to token,
            "entity_picture" to picture,
            "link" to "https://ha.example.org:8123/local/x.png",
          )
        // The baked document repeats the picture's address.
        val document = "..https://ha.example.org:8123$picture..".encodeToByteArray()
        recorder.show(home(state), document)
        recorder.image("https://ha.example.org:8123$picture", byteArrayOf(9), "png")
        recorder.action(
          CaptureSurfaces.DASHBOARD,
          Json.parseToJsonElement("""{"type":"x.HaAction.AlarmKey","entityId":"a.b","key":"7"}"""),
          "sent",
        )
        recorder.call(
          "alarm_control_panel",
          "alarm_disarm",
          "alarm_control_panel.home",
          buildJsonObject { put("code", "4821") },
        )
        recorder.callResult(0, IllegalStateException("https://ha.example.org:8123 refused $token"))

        val capture = recorder.read()
        val card = capture.events.filterIsInstance<CaptureEvent.Card>().single()
        val everything =
          capture.events.joinToString("\n") {
            CaptureJson.encodeToString(CaptureEvent.serializer(), it)
          } + capture.file(card.document).decodeToString()
        for (secret in listOf(token, "ha.example.org", "4821", "\"7\"")) {
          assertFalse(secret in everything, "$secret is in $everything")
        }
        assertEquals(document.size, capture.file(card.document).size, "a document keeps its layout")
        // The card's state and the picture it loaded still name the same picture.
        val image = capture.events.filterIsInstance<CaptureEvent.Image>().single()
        val shown = capture.events.filterIsInstance<CaptureEvent.State>().single()
        assertEquals(
          (shown.attributes["entity_picture"] as JsonPrimitive).content,
          image.url,
        )
        assertContentEquals(byteArrayOf(9), capture.file(image.file))
      }

      test("a password helpers value is left out") {
        val redactor = CaptureRedactor()
        val helper = Json.parseToJsonElement("""{"mode":"password","state":"hunter2"}""").jsonObject
        assertEquals("REDACTED", (redactor.obj(helper)["state"] as JsonPrimitive).content)
        val plain = Json.parseToJsonElement("""{"mode":"text","state":"hello"}""").jsonObject
        assertEquals(plain, redactor.obj(plain))
      }

      test("stops by itself at its limit") {
        var reason: String? = null
        val recorder = recorder(SessionRecorder.Limits(durationMs = 1_000)) { reason = it }
        recorder.note("one")
        now = 1_000
        recorder.note("two")
        now = 2_000
        recorder.note("three")
        assertEquals("time limit", reason)
        val capture = recorder.read()
        assertEquals(2, capture.events.size)
        assertEquals("time limit", capture.manifest.stoppedBy)
      }

      test("a failed call is recorded and still fails") {
        val recorder = recorder()
        CaptureTap.active = recorder
        try {
          val failure = runCatching {
            runBlocking {
              tappedCall("cover", "open_cover", DOOR, JsonObject(emptyMap())) { error("no answer") }
            }
          }
          assertEquals("no answer", failure.exceptionOrNull()?.message)
        } finally {
          CaptureTap.active = null
        }
        val events = recorder.read().events
        assertEquals("open_cover", assertIs<CaptureEvent.Call>(events[0]).service)
        assertEquals("no answer", assertIs<CaptureEvent.CallResult>(events[1]).error)
      }

      test("an edited directory reads in time order and names a bad line") {
        val zip = recorder().apply { note("late") }.finish(dir.resolve("out.zip"))
        val edited = dir.resolve("edited").apply { mkdirs() }
        java.util.zip.ZipFile(zip).use { file ->
          file.entries().asSequence().forEach {
            File(edited, it.name).writeBytes(file.getInputStream(it).readBytes())
          }
        }
        val events = edited.resolve("events.jsonl")
        events.writeText(
          """
          |{"type":"note","t":50,"text":"second"}
          |
          |{"type":"note","t":10,"text":"first"}
          |"""
            .trimMargin(),
        )
        assertEquals(
          listOf("first", "second"),
          CaptureArchive.read(edited).events.map { (it as CaptureEvent.Note).text },
        )
        events.appendText("""{"type":"note","t":"soon"}""")
        val message = runCatching {
          CaptureArchive.read(edited)
        }
          .exceptionOrNull()
          ?.message
          .orEmpty()
        assertTrue("line 4" in message, message)
      }

      test("a one word host is taken out of addresses only") {
        val redactor = CaptureRedactor(origins = listOf("http://garage:8123", "demo://terrazzo"))
        assertEquals("http://home.invalid/api", redactor.text("http://garage:8123/api"))
        assertEquals("http://home.invalid/api", redactor.text("http://garage/api"))
        assertEquals("cover.garage", redactor.text("cover.garage"))
        assertEquals("terrazzo://open-app", redactor.text("terrazzo://open-app"))
      }

      for (password in listOf("hunter2-long", "1234")) {

        test("a password on a card is blanked in its document: $password") {
          val redactor = CaptureRedactor()
          redactor.obj(
            JsonObject(
              mapOf("mode" to JsonPrimitive("password"), "state" to JsonPrimitive(password)),
            ),
          )
          fun written(text: String) =
            byteArrayOf(0, 0, 0, text.length.toByte()) + text.encodeToByteArray()
          val document = written("Wi-Fi") + written(password) + written("id 91234")
          val clean = redactor.bytes(document)
          assertEquals(document.size, clean.size)
          assertEquals(
            (written("Wi-Fi") + written("x".repeat(password.length)) + written("id 91234"))
              .toList(),
            clean.toList(),
          )
        }
      }

      test("a password helper that is unavailable hides nothing else") {
        val redactor = CaptureRedactor()
        redactor.obj(
          JsonObject(
            mapOf("mode" to JsonPrimitive("password"), "state" to JsonPrimitive("unavailable")),
          ),
        )
        assertEquals("unavailable", redactor.text("unavailable"))
      }

      test("a password being set is left out of the action and the call") {
        fun helper(id: String, mode: String) =
          EntityState(id, "", JsonObject(mapOf("mode" to JsonPrimitive(mode))))
        val recorder = recorder()
        recorder.states(
          home(helper("input_text.wifi", "password"), helper("input_text.note", "text")),
        )
        // The last isn't in any state yet, so nothing says it is plain.
        for (id in listOf("input_text.wifi", "input_text.note", "text.unheard_of")) {
          val domain = id.substringBefore('.')
          val data = JsonObject(mapOf("value" to JsonPrimitive("typed into $id")))
          recorder.action(
            CaptureSurfaces.DASHBOARD,
            JsonObject(
              mapOf(
                "domain" to JsonPrimitive(domain),
                "service" to JsonPrimitive("set_value"),
                "entityId" to JsonPrimitive(id),
                "serviceData" to data,
              ),
            ),
            "sent",
          )
          recorder.call(domain, "set_value", id, data)
        }
        val events = recorder.read().events
        val expected = listOf("REDACTED", "typed into input_text.note", "REDACTED")
        fun value(data: Any?) = ((data as JsonObject)["value"] as JsonPrimitive).content
        assertEquals(
          expected,
          events.filterIsInstance<CaptureEvent.Action>().map {
            value((it.action as JsonObject)["serviceData"])
          },
        )
        assertEquals(expected, events.filterIsInstance<CaptureEvent.Call>().map { value(it.data) })
      }

      test("the sun a design reads is recorded too roughly to place the home") {
        fun sun(elevation: Double) =
          EntityState(
            "sun.sun",
            "above_horizon",
            JsonObject(
              mapOf(
                "elevation" to JsonPrimitive(elevation),
                "rising" to JsonPrimitive(true),
                "next_rising" to JsonPrimitive("2026-12-23T08:03:41.123456+00:00"),
                "friendly_name" to JsonPrimitive("Sun"),
              ),
            ),
          )
        val recorder = recorder()
        for (elevation in listOf(-3.47, -3.21, 6.8)) {
          recorder.card(
            "dashboard-tile-1",
            CaptureSurfaces.DASHBOARD,
            CARD,
            listOf(DOOR),
            home(door("closed", 0), sun(elevation)),
            byteArrayOf(1),
            CaptureSources.DESIGN,
            CardLook(),
            shared = listOf("sun.sun"),
          )
        }
        val events = recorder.read().events
        val recorded =
          events.filterIsInstance<CaptureEvent.State>().filter { it.entity == "sun.sun" }
        assertEquals(listOf("-3", "7"), recorded.map { "${it.attributes["elevation"]}" })
        assertEquals(
          JsonPrimitive("2026-12-23T08:00:00Z"),
          recorded.first().attributes["next_rising"],
        )
        assertEquals(setOf("elevation", "rising", "next_rising"), recorded.first().attributes.keys)
        // Not one of the card's own.
        assertEquals(
          setOf(DOOR),
          events.filterIsInstance<CaptureEvent.Shown>().flatMap { it.states.keys }.toSet(),
        )
      }
    }
}

private const val DOOR = "cover.garage_door"

private val CARD =
  CardConfig(
    "tile",
    Json.parseToJsonElement("""{"type":"tile","entity":"$DOOR"}""").jsonObject,
  )

private fun door(state: String, position: Int, vararg extra: Pair<String, String>) =
  EntityState(
    DOOR,
    state,
    JsonObject(
      mapOf("current_position" to JsonPrimitive(position)) +
        extra.associate { it.first to JsonPrimitive(it.second) },
    ),
  )

private fun home(vararg states: EntityState) = HaSnapshot(states.associateBy { it.entityId })

private fun SessionRecorder.show(snapshot: HaSnapshot, document: ByteArray = byteArrayOf(1)) =
  card(
    "dashboard-tile-1",
    CaptureSurfaces.DASHBOARD,
    CARD,
    listOf(DOOR),
    snapshot,
    document,
    CaptureSources.DESIGN,
    CardLook(widthDp = 380),
  )
