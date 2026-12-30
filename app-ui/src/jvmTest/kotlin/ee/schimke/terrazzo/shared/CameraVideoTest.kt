@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.test.*
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.Bitmap

/** A live camera card shows its camera's video, and says how the video is doing. */
@OptIn(ExperimentalCoroutinesApi::class)
val CameraVideoTest by testSuite {
  test("cards share one connection, dropped a while after the last leaves") {
    testScope.run {
      var connections = 0
      var open = 0
      // Not ImageBitmap(4, 2), which needs a Compose window.
      val frame = Bitmap().apply { allocN32Pixels(4, 2) }.asComposeImageBitmap()
      val videos =
        CameraVideos(backgroundScope) { _, onFrame ->
          connections++
          open++
          try {
            onFrame(frame)
            awaitCancellation()
          } finally {
            open--
          }
        }
      val card = launch { videos.video("camera.door").collect {} }
      val other = launch { videos.video("camera.door").collect {} }
      runCurrent()
      assertEquals(1, connections)
      assertSame(frame, videos.frame("camera.door"))
      card.cancel()
      other.cancel()
      advanceTimeBy(CameraVideos.LINGER / 2)
      assertEquals(1, open)
      advanceTimeBy(CameraVideos.LINGER)
      assertEquals(0, open)
      // An old scene never passes for now.
      assertNull(videos.frame("camera.door"))
    }
  }

  test("a camera that fails is tried again") {
    testScope.run {
      var connections = 0
      val videos =
        CameraVideos(backgroundScope) { _, _ ->
          connections++
          error("unreachable")
        }
      var last: CameraVideo? = null
      val card = launch { videos.video("camera.door").collect { last = it } }
      runCurrent()
      assertEquals(CameraVideo.Failed, last)
      advanceTimeBy(VideoRetry.WAITS.first() * 1.1)
      assertEquals(2, connections)
      card.cancel()
    }
  }

  test("Home Assistant is waited for, then tried at once") {
    testScope.run {
      var connections = 0
      val connected = MutableStateFlow(false)
      val videos =
        CameraVideos(backgroundScope, connected) { _, _ ->
          connections++
          awaitCancellation()
        }
      val card = launch { videos.video("camera.door").collect {} }
      advanceTimeBy(VideoRetry.WAITS.last())
      assertEquals(0, connections)
      connected.value = true
      runCurrent()
      assertEquals(1, connections)
      card.cancel()
    }
  }

  test("a camera that sends nothing fails") {
    testScope.run {
      val videos = CameraVideos(backgroundScope) { _, _ -> awaitCancellation() }
      var last: CameraVideo? = null
      val card = launch { videos.video("camera.door").collect { last = it } }
      runCurrent()
      assertEquals(CameraVideo.Connecting, last)
      advanceTimeBy(CameraVideos.FIRST_FRAME_TIMEOUT * 1.1)
      assertEquals(CameraVideo.Failed, last)
      card.cancel()
    }
  }

  test("a camera without video isn't asked again") {
    testScope.run {
      var connections = 0
      val videos =
        CameraVideos(backgroundScope) { _, _ ->
          connections++
          throw NoCameraVideoException("none")
        }
      var last: CameraVideo? = null
      val card = launch { videos.video("camera.yard").collect { last = it } }
      advanceTimeBy(VideoRetry.WAITS.last() * 10)
      assertIs<CameraVideo.Unsupported>(last)
      assertEquals(1, connections)
      card.cancel()
    }
  }

  test("a picture path names its camera") {
    assertEquals("camera.door", cameraOfPicture("/api/camera_proxy/camera.door?token=t"))
    assertNull(cameraOfPicture("/api/image_proxy/image.door?token=t"))
    assertNull(cameraOfPicture("/local/door.png"))
  }

  test("the still, a placeholder on some cameras, waits until the video can't be had") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 400, height = 400) {
      val loaded = mutableListOf<String>()
      var video by mutableStateOf<CameraVideo>(CameraVideo.Connecting)
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember {
          DashboardLoadCache<EntityPictureKey, ImageBitmap>(scope) {
            loaded += it.path
            ImageBitmap(4, 3)
          }
        }
        EntityPictureCard(card, snapshot, cache, onMoreInfo = {}, video)
      }
      onNodeWithText("Connecting to the camera…").assertExists()
      assertEquals(emptyList(), loaded)

      video = CameraVideo.Playing(ImageBitmap(16, 9))
      waitForIdle()
      onNodeWithText("Connecting to the camera…").assertDoesNotExist()
      onNodeWithContentDescription("Back door").assertExists()

      video = CameraVideo.Failed
      waitForIdle()
      onNodeWithText("Couldn't play the live video", substring = true).assertExists()
      assertEquals("/api/camera_proxy/camera.back_door?token=t", loaded.distinct().single())
    }
  }

  test("a card shows its camera's picture beside its own entity's state") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 400, height = 400) {
      val loaded = mutableListOf<String>()
      val opened = mutableListOf<String>()
      setContent {
        val scope = rememberCoroutineScope()
        val cache = remember {
          DashboardLoadCache<EntityPictureKey, ImageBitmap>(scope) {
            loaded += it.path
            ImageBitmap(4, 3)
          }
        }
        EntityPictureCard(card, snapshot, cache, onMoreInfo = { opened += it })
      }
      waitForIdle()
      assertEquals(listOf("/api/camera_proxy/camera.back_door?token=t"), loaded)
      onNodeWithText("Person · 1 min ago").assertExists()
      onNodeWithContentDescription("Back door").performClick()
      assertEquals(listOf("camera.back_door"), opened)
    }
  }
}

private val card =
  CardConfig(
    "picture-entity",
    Json.parseToJsonElement(
        """{"type":"picture-entity","entity":"sensor.back_door_status","name":"Back door",
        "camera_image":"camera.back_door","camera_view":"live","aspect_ratio":"16:9",
        "tap_action":{"action":"more-info","entity":"camera.back_door"}}""",
      )
      .jsonObject,
  )

private val snapshot =
  HaSnapshot(
    states =
      listOf(
          EntityState(
            "camera.back_door",
            "streaming",
            JsonObject(
              mapOf(
                "entity_picture" to JsonPrimitive("/api/camera_proxy/camera.back_door?token=t"),
              ),
            ),
          ),
          EntityState("sensor.back_door_status", "Person · 1 min ago", JsonObject(emptyMap())),
        )
        .associateBy { it.entityId },
  )
