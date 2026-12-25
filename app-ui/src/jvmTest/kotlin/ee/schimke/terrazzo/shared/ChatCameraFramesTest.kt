@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.*
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A camera in the chat moves on a frame every few seconds, with no blank between frames. */
val ChatCameraFramesTest by testSuite {
  test("each frame is a new picture for the camera only") {
    assertSame(snapshot, withCameraFrame(snapshot, setOf("camera.yard"), 0))
    val first = withCameraFrame(snapshot, setOf("camera.yard"), 1)
    val second = withCameraFrame(snapshot, setOf("camera.yard"), 2)
    val keys = listOf(snapshot, first, second).map { entityPictureKey(it.states["camera.yard"]) }
    assertEquals(3, keys.toSet().size, "each frame fetches afresh: $keys")
    assertEquals(
      "/api/camera_proxy/camera.yard?token=t&terrazzo_tick=1",
      keys[1]!!.path,
    )
    assertEquals(snapshot.states["sensor.porch"], second.states["sensor.porch"])
  }

  test("the last frame stays up while the next loads") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 400, height = 400) {
      val frames = mutableMapOf<String, CompletableDeferred<ImageBitmap>>()
      fun frame(path: String) = frames.getOrPut(path) { CompletableDeferred() }
      var shown by mutableStateOf(snapshot)
      val card = CardConfig("picture-entity", buildJsonObject { put("entity", "camera.yard") })
      setContent {
        val scope = rememberCoroutineScope()
        val cache =
          androidx.compose.runtime.remember {
            DashboardLoadCache<EntityPictureKey, ImageBitmap>(scope) { frame(it.path).await() }
          }
        EntityPictureCard(card, shown.states["camera.yard"], cache, onMoreInfo = {})
      }
      onNodeWithText("Loading preview…").assertExists()
      frame(entityPictureKey(yard)!!.path).complete(ImageBitmap(4, 3))
      waitForIdle()
      onNodeWithText("Loading preview…").assertDoesNotExist()

      // The next frame is on its way: the card keeps the last one rather than going blank.
      shown = withCameraFrame(snapshot, setOf("camera.yard"), 1)
      waitForIdle()
      assertNotEquals(snapshot, shown)
      onNodeWithText("Loading preview…").assertDoesNotExist()
      onNodeWithText("yard", substring = true, ignoreCase = true).assertExists()
      onNodeWithText("Couldn't refresh", substring = true).assertDoesNotExist()

      // That frame fails: the earlier one stays, marked as earlier rather than passed off as new.
      frame(entityPictureKey(shown.states["camera.yard"])!!.path)
        .completeExceptionally(IllegalStateException("502"))
      waitForIdle()
      onNodeWithText("Couldn't refresh", substring = true).assertExists()

      // The next one comes: the mark goes.
      shown = withCameraFrame(snapshot, setOf("camera.yard"), 2)
      frame(entityPictureKey(shown.states["camera.yard"])!!.path).complete(ImageBitmap(4, 3))
      waitForIdle()
      onNodeWithText("Couldn't refresh", substring = true).assertDoesNotExist()
    }
  }
}

private val yard =
  EntityState(
    "camera.yard",
    "idle",
    JsonObject(mapOf("entity_picture" to JsonPrimitive("/api/camera_proxy/camera.yard?token=t"))),
    lastUpdated = Instant.parse("2026-12-20T10:00:00Z"),
  )

private val porch =
  EntityState(
    "sensor.porch",
    "on",
    JsonObject(mapOf("entity_picture" to JsonPrimitive("/local/porch.png"))),
  )

private val snapshot = HaSnapshot(states = mapOf(yard.entityId to yard, porch.entityId to porch))
