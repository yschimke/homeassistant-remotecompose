@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.ConvertedCards
import ee.schimke.ha.rc.FixedHaClock
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Cards no design draws, drawn by their converters as the Android app does ([ConvertedCard]). */
val ConvertedCardTest by testSuite {
  test("a card with no design is converted without asking the server and follows its entity") {
    runComposeUiTest {
      var snapshot by mutableStateOf(home())
      val asked = mutableListOf<LibraryDesignKey>()
      val opened = mutableListOf<String>()
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember {
          DashboardLoadCache<LibraryDesignKey, ByteArray?>(scope) {
            asked += it
            null
          }
        }
        MaterialTheme {
          LibraryCard(
            climate,
            snapshot,
            "classic",
            false,
            onMoreInfo = { opened += it },
            requireExactDesign = true,
            designCache = cache,
          ) {
            Text("built-in")
          }
        }
      }
      waitForText("Idle · 22.2 °C")
      onNodeWithText("built-in").assertDoesNotExist()
      onNodeWithText("Design unavailable", substring = true).assertDoesNotExist()
      runOnIdle { snapshot = home("heating", 21.5) }
      waitForText("Heating · 21.5 °C")
      onNodeWithText("Heating · 21.5 °C").performClick()
      waitForIdle()
      assertEquals(listOf("climate.downstairs"), opened.distinct())
      assertTrue(asked.isEmpty(), "no design draws it, so none is asked for: $asked")
    }
  }

  test("a light tile's icon toggles it and the rest of the tile opens its details") {
    runComposeUiTest {
      val snapshot = HaSnapshot(mapOf(state("light.lamp", "off", """{"friendly_name":"Lamp"}""")))
      val toggled = mutableListOf<String>()
      val opened = mutableListOf<String>()
      setContent {
        MaterialTheme {
          ConvertedCard(
            card("""{"type":"tile","entity":"light.lamp"}"""),
            snapshot,
            "classic",
            false,
            onMoreInfo = { opened += it },
            onAction = null,
            onToggle = { toggled += it },
            onUnavailable = {},
            controls = {},
          ) {
            Text("built-in")
          }
        }
      }
      waitUntil(timeoutMillis = 10_000) {
        onAllNodesWithText("built-in").fetchSemanticsNodes().isEmpty()
      }
      waitForIdle()
      onNodeWithContentDescription("Toggle Lamp").performClick()
      waitForIdle()
      assertEquals(listOf("light.lamp") to emptyList(), toggled.toList() to opened.toList())
      onNodeWithText("Off").performClick()
      waitForIdle()
      assertEquals(
        listOf("light.lamp") to listOf("light.lamp"),
        toggled.toList() to opened.toList(),
      )
    }
  }

  for ((name, slider) in tileSliders) {
    test("dragging a tile's $name slider sends the value it is let go at, once") {
      runComposeUiTest {
        val sent = mutableListOf<String>()
        showSlider(slider) { sent += it }
        dragSlider(0.2f)
        assertEquals(1, sent.size, "$sent")
        val call = requireNotNull(cardActionCall(sent.single()))
        assertEquals(slider.service, "${call.domain}.${call.service}")
        assertEquals(slider.entity.first, call.entityId)
        val value = call.serviceData.getValue(slider.field).jsonPrimitive.double / slider.scale
        // From 30, a fifth of the track less the touch slop.
        assertTrue(value in 40.0..52.0, "$call")
      }
    }
  }

  test("tapping a slider sends nothing") {
    runComposeUiTest {
      val sent = mutableListOf<String>()
      showSlider(tileSliders.getValue("brightness")) { sent += it }
      dragSlider(0f)
      assertEquals(emptyList(), sent)
    }
  }

  test("a slider on a read-only card stays at its value") {
    runComposeUiTest {
      showSlider(tileSliders.getValue("brightness"), onAction = null)
      val before = onNodeWithTag("card").captureToImage().toPixelMap().buffer
      dragSlider(0.5f)
      assertContentEquals(before, onNodeWithTag("card").captureToImage().toPixelMap().buffer)
    }
  }

  // UI Minimalist draws a plain tile's icon at the end, but not beside a feature on the same row.
  for ((config, atEnd) in
    listOf(
      """{"type":"tile","entity":"light.lamp"}""" to true,
      """{"type":"tile","entity":"light.lamp","features_position":"inline",
          "features":[{"type":"light-brightness"}]}""" to
        false,
    )) {
    test("the icon's tap follows the icon ${if (atEnd) "to the end" else "beside a feature"}") {
      runComposeUiTest {
        val snapshot =
          HaSnapshot(
            mapOf(
              state(
                "light.lamp",
                "on",
                """{"friendly_name":"Lamp","brightness":120,
                "supported_color_modes":["brightness"]}""",
              ),
            ),
          )
        setContent {
          MaterialTheme {
            ConvertedCard(
              card(config),
              snapshot,
              "minimalist",
              false,
              onMoreInfo = null,
              onAction = null,
              onUnavailable = {},
              controls = {},
            ) {
              Text("built-in")
            }
          }
        }
        waitUntil(timeoutMillis = 10_000) {
          onAllNodesWithText("built-in").fetchSemanticsNodes().isEmpty()
        }
        waitForIdle()
        val icon = onNodeWithContentDescription("Toggle Lamp").fetchSemanticsNode().boundsInRoot
        val name = onNodeWithText("Lamp").fetchSemanticsNode().boundsInRoot
        assertEquals(atEnd, icon.left > name.left, "icon target $icon, name $name")
      }
    }
  }

  // The mode chips and volume buttons the drawn card has no part for stay beneath it.
  test("a converted card keeps the controls its drawing lacks") {
    runComposeUiTest {
      val snapshot =
        HaSnapshot(
          mapOf(
            state(
              "climate.downstairs",
              "heat",
              """{"friendly_name":"Downstairs","hvac_modes":["off","heat"],
              "current_temperature":22.2,"temperature":20.9}""",
            ),
            state("media_player.den", "playing", """{"friendly_name":"Den","volume_level":0.5}"""),
          ),
          temperatureUnit = "°C",
        )
      val sent = mutableListOf<String>()
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember { DashboardLoadCache<LibraryDesignKey, ByteArray?>(scope) { null } }
        MaterialTheme {
          Column {
            for (json in
              listOf(
                """{"type":"thermostat","entity":"climate.downstairs"}""",
                """{"type":"media-control","entity":"media_player.den"}""",
              )) LibraryCard(
              card(json),
              snapshot,
              "classic",
              false,
              onAction = { sent += it },
              requireExactDesign = true,
              designCache = cache,
            ) {
              Text("built-in")
            }
          }
        }
      }
      waitUntil(timeoutMillis = 10_000) {
        onAllNodesWithText("built-in").fetchSemanticsNodes().isEmpty()
      }
      waitForIdle()
      onNodeWithContentDescription("Volume up").performClick()
      onNodeWithContentDescription("HVAC mode Off").performClick()
      waitForIdle()
      assertEquals(listOf("volume_set", "set_hvac_mode"), sent.map(::service))
    }
  }

  test("other cards with no design are converted too") {
    runComposeUiTest {
      val cards =
        listOf(
          """{"type":"tile","entity":"lock.front"}""",
          """{"type":"tile","entity":"vacuum.robot"}""",
          """{"type":"glance","entities":["light.lamp"]}""",
          """{"type":"light","entity":"light.lamp"}""",
        )
      val failures = mutableListOf<String>()
      setContent {
        MaterialTheme {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (json in cards) ConvertedCard(
              card(json),
              home(),
              "classic",
              false,
              onMoreInfo = null,
              onAction = null,
              onUnavailable = { failures += json },
            ) {
              Text("loading")
            }
          }
        }
      }
      waitUntil(timeoutMillis = 10_000) {
        onAllNodesWithText("loading").fetchSemanticsNodes().isEmpty()
      }
      assertEquals(emptyList(), failures)
    }
  }

  test("a card drawn before its states arrive takes its name") {
    runComposeUiTest {
      var snapshot by mutableStateOf(HaSnapshot())
      setContent {
        MaterialTheme {
          ConvertedCard(
            card("""{"type":"tile","entity":"vacuum.robot"}"""),
            snapshot,
            "classic",
            false,
            onMoreInfo = null,
            onAction = null,
          ) {
            Text("loading")
          }
        }
      }
      waitForText("vacuum.robot")
      runOnIdle { snapshot = home() }
      waitForText("Robot")
    }
  }

  test("a clock is drawn again only when its date or zone offset changes") {
    fun key(config: String, now: String) =
      ConvertedCards.key(
        card(config),
        HaSnapshot(),
        ThemeStyle.entries.first(),
        false,
        HaUberTheme.byId("classic"),
        sharedConverters,
        FixedHaClock(Instant.parse(now)),
      )
    val clock = """{"type":"clock"}"""
    assertEquals(key(clock, "2026-12-25T08:00:00Z"), key(clock, "2026-12-25T23:59:00Z"))
    assertNotEquals(key(clock, "2026-12-25T23:59:00Z"), key(clock, "2026-12-26T00:00:00Z"))
    // No date line, so only London's switch to summer time at 01:00 UTC counts.
    val zoned = """{"type":"clock","display":"time","time_zone":"Europe/London"}"""
    assertEquals(key(zoned, "2026-03-28T12:00:00Z"), key(zoned, "2026-03-29T00:59:00Z"))
    assertNotEquals(key(zoned, "2026-03-29T00:59:00Z"), key(zoned, "2026-03-29T01:00:00Z"))
  }

  test("an input helper on any card is one to edit beneath it") {
    val edited = listOf("select.mode", "input_select.scene", "text.note", "input_text.note")
    val ids = (listOf("light.lamp", "sensor.hall") + edited).joinToString { "\"$it\"" }
    val glance = card("""{"type":"glance","entities":[$ids]}""")
    assertTrue(drawsConverted(glance))
    assertEquals(edited, editedEntityIds(glance))
  }

  test("this host draws its own text and layouts") {
    for (type in listOf("markdown", "heading", "conditional", "grid", "vertical-stack")) {
      assertFalse(drawsConverted(card("""{"type":"$type"}""")), type)
    }
  }

  // A picture the player can't fetch travels in the document; one that fails leaves the card.
  test("a picture card draws the picture Home Assistant stores") {
    runComposeUiTest {
      val asked = mutableListOf<String>()
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember {
          DashboardLoadCache(scope) { key: EntityPictureKey ->
            asked += key.path
            check(key.path == "/local/plan.png")
            redPicture()
          }
        }
        MaterialTheme {
          Column {
            for ((tag, image) in
              listOf("drawn" to "/local/plan.png", "failed" to "/local/no.png")) {
              Box(Modifier.testTag(tag)) {
                ConvertedCard(
                  card("""{"type":"picture","image":"$image"}"""),
                  home(),
                  "classic",
                  false,
                  onMoreInfo = null,
                  onAction = null,
                  pictureCache = cache,
                ) {
                  Text("built-in")
                }
              }
            }
          }
        }
      }
      fun red(tag: String): Boolean {
        val pixels = onNodeWithTag(tag).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2] == Color.Red
      }
      waitUntil(timeoutMillis = 10_000) {
        onAllNodesWithText("built-in").fetchSemanticsNodes().isEmpty() && red("drawn")
      }
      assertFalse(red("failed"))
      assertEquals(setOf("/local/plan.png", "/local/no.png"), asked.toSet())
    }
  }

  test("a picture of one home is not drawn in another with the same address") {
    for (color in listOf(Color.Red, Color.Blue)) runComposeUiTest {
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember { DashboardLoadCache(scope) { _: EntityPictureKey -> picture(color) } }
        MaterialTheme {
          Box(Modifier.testTag("card")) {
            ConvertedCard(
              card("""{"type":"picture","image":"/local/home.png"}"""),
              home(),
              "classic",
              false,
              onMoreInfo = null,
              onAction = null,
              pictureCache = cache,
            ) {
              Text("built-in")
            }
          }
        }
      }
      waitUntil(timeoutMillis = 10_000) { centre("card") == color }
    }
  }

  test("a camera on a card moves on while its address stays the same") {
    runComposeUiTest {
      val asked = mutableListOf<String>()
      // The picture changes once the first is seen: waiting moves the clock too, so a slow machine
      // can be frames ahead by the time the card is drawn.
      var now = Color.Red
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember {
          DashboardLoadCache(scope) { key: EntityPictureKey ->
            asked += key.path
            picture(now)
          }
        }
        MaterialTheme {
          val porch =
            card("""{"type":"picture-glance","camera_image":"camera.porch","entities":[]}""")
          val snapshot =
            HaSnapshot(
              mapOf(state("camera.porch", "idle", """{"entity_picture":"/api/camera?token=a"}""")),
            )
          Box(Modifier.testTag("card")) {
            ConvertedCard(
              porch,
              rememberCameraFrames(snapshot, cardCameras(porch), cache),
              "classic",
              false,
              onMoreInfo = null,
              onAction = null,
              pictureCache = cache,
            ) {
              Text("built-in")
            }
          }
        }
      }
      waitUntil(timeoutMillis = 10_000) { centre("card") == Color.Red }
      now = Color.Blue
      mainClock.advanceTimeBy(CAMERA_FRAME_MS)
      waitUntil(timeoutMillis = 10_000) { centre("card") == Color.Blue }
      assertTrue(asked.all(::isCameraFrame), "$asked")
    }
  }

  test("a camera scrolled back into view starts on a new frame") {
    runComposeUiTest {
      var visits = 0
      var shown by mutableStateOf(true)
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember {
          DashboardLoadCache(scope) { _: EntityPictureKey ->
            picture(if (visits == 0) Color.Red else Color.Blue)
          }
        }
        MaterialTheme {
          val porch =
            card("""{"type":"picture-glance","camera_image":"camera.porch","entities":[]}""")
          val snapshot =
            HaSnapshot(
              mapOf(state("camera.porch", "idle", """{"entity_picture":"/api/camera?token=b"}""")),
            )
          Box(Modifier.testTag("card").size(200.dp)) {
            if (shown)
              ConvertedCard(
                porch,
                rememberCameraFrames(snapshot, cardCameras(porch), cache),
                "classic",
                false,
                onMoreInfo = null,
                onAction = null,
                pictureCache = cache,
              ) {
                Text("built-in")
              }
          }
        }
      }
      waitUntil(timeoutMillis = 10_000) { centre("card") == Color.Red }
      shown = false
      waitUntil(timeoutMillis = 10_000) { centre("card") != Color.Red }
      visits++
      shown = true
      waitUntil(timeoutMillis = 10_000) { centre("card") in setOf(Color.Red, Color.Blue) }
      assertEquals(Color.Blue, centre("card"))
    }
  }

  test("a camera slower than its frames still shows them") {
    runComposeUiTest {
      val asked = mutableListOf<CompletableDeferred<ImageBitmap>>()
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember {
          DashboardLoadCache(scope) { _: EntityPictureKey ->
            CompletableDeferred<ImageBitmap>().also { asked += it }.await()
          }
        }
        MaterialTheme {
          val porch =
            card("""{"type":"picture-glance","camera_image":"camera.porch","entities":[]}""")
          val snapshot =
            HaSnapshot(
              mapOf(state("camera.porch", "idle", """{"entity_picture":"/api/camera?token=c"}""")),
            )
          Box(Modifier.testTag("card").size(200.dp)) {
            ConvertedCard(
              porch,
              rememberCameraFrames(snapshot, cardCameras(porch), cache),
              "classic",
              false,
              onMoreInfo = null,
              onAction = null,
              pictureCache = cache,
            ) {
              Text("built-in")
            }
          }
        }
      }
      waitUntil(timeoutMillis = 10_000) { asked.size == 1 }
      mainClock.advanceTimeBy(CAMERA_FRAME_MS * 3)
      waitForIdle()
      assertEquals(1, asked.size)
      asked.single().complete(picture(Color.Blue))
      waitUntil(timeoutMillis = 10_000) { centre("card") == Color.Blue }
      mainClock.advanceTimeBy(CAMERA_FRAME_MS * 2)
      waitUntil(timeoutMillis = 10_000) { asked.size == 2 }
    }
  }

  test("a card with no converter keeps its fallback") {
    runComposeUiTest {
      setContent {
        MaterialTheme {
          ConvertedCard(
            card("""{"type":"custom:unknown-card"}"""),
            home(),
            "classic",
            false,
            onMoreInfo = null,
            onAction = null,
            onUnavailable = { Text("unavailable") },
          ) {
            Text("built-in")
          }
        }
      }
      onNodeWithText("built-in").assertExists()
      onNodeWithText("unavailable").assertExists()
    }
  }
}

private class TileSlider(
  val entity: Pair<String, EntityState>,
  val feature: String,
  val service: String,
  val field: String,
  val scale: Double = 1.0,
)

/** Each resting at 30 of 0 to 100. */
private val tileSliders by lazy {
  mapOf(
    "brightness" to
      TileSlider(
        state(
          "light.lamp",
          "on",
          """{"friendly_name":"Lamp","brightness":77,"supported_color_modes":["brightness"]}""",
        ),
        "light-brightness",
        "light.turn_on",
        "brightness_pct",
      ),
    "cover position" to
      TileSlider(
        state(
          "cover.blind",
          "open",
          """{"friendly_name":"Blind","current_position":30,"supported_features":15,
            "device_class":"blind"}""",
        ),
        "cover-position",
        "cover.set_cover_position",
        "position",
      ),
    "volume" to
      TileSlider(
        state(
          "media_player.den",
          "playing",
          """{"friendly_name":"Den","volume_level":0.3,"supported_features":4}""",
        ),
        "media-player-volume-slider",
        "media_player.volume_set",
        "volume_level",
        scale = 0.01,
      ),
  )
}

private fun ComposeUiTest.showSlider(slider: TileSlider, onAction: ((String) -> Unit)?) {
  setContent {
    MaterialTheme {
      Box(Modifier.width(400.dp).testTag("card")) {
        ConvertedCard(
          card(
            """{"type":"tile","entity":"${slider.entity.first}",
              "features":[{"type":"${slider.feature}"}]}""",
          ),
          HaSnapshot(mapOf(slider.entity)),
          "classic",
          false,
          onMoreInfo = null,
          onAction = onAction,
        ) {
          Text("built-in")
        }
      }
    }
  }
  waitUntil(timeoutMillis = 10_000) {
    onAllNodesWithText("built-in").fetchSemanticsNodes().isEmpty()
  }
  waitForIdle()
}

/** Drags the slider at the foot of the card right, by [share] of the card's width. */
private fun ComposeUiTest.dragSlider(share: Float) {
  onNodeWithTag("card").performTouchInput {
    val y = height - 30.dp.toPx()
    down(Offset(width * 0.4f, y))
    if (share != 0f) for (i in 1..8) moveTo(Offset(width * (0.4f + share * i / 8), y))
    advanceEventTime(200)
    up()
  }
  waitForIdle()
}

private fun ComposeUiTest.centre(tag: String): Color {
  val pixels = onNodeWithTag(tag).captureToImage().toPixelMap()
  return pixels[pixels.width / 2, pixels.height / 2]
}

private fun redPicture(): ImageBitmap = picture(Color.Red)

private fun picture(fill: Color): ImageBitmap =
  ImageBitmap(32, 18).also {
    Canvas(it).drawRect(0f, 0f, 32f, 18f, Paint().apply { color = fill })
  }

private fun card(json: String) = Json.decodeFromString<CardConfig>(json)

private fun state(id: String, state: String, attributes: String) =
  id to EntityState(id, state, Json.parseToJsonElement(attributes).jsonObject)

private fun home(action: String = "idle", temperature: Double = 22.2) =
  HaSnapshot(
    mapOf(
      state(
        "climate.downstairs",
        "heat",
        """{"friendly_name":"Downstairs","hvac_action":"$action",
          "current_temperature":$temperature,"temperature":20.9}""",
      ),
      state("lock.front", "locked", """{"friendly_name":"Front door"}"""),
      state("vacuum.robot", "docked", """{"friendly_name":"Robot"}"""),
      state("light.lamp", "on", """{"friendly_name":"Lamp"}"""),
    ),
    temperatureUnit = "°C",
  )

private fun service(payload: String) =
  listOf("volume_set", "volume_up", "set_hvac_mode").firstOrNull { it in payload } ?: payload

private val climate =
  card(
    """{"type":"tile","entity":"climate.downstairs",
      "state_content":["hvac_action","current_temperature"],"tap_action":{"action":"more-info"}}""",
  )

private fun ComposeUiTest.waitForText(text: String) =
  waitUntil(timeoutMillis = 10_000) {
    onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
  }
