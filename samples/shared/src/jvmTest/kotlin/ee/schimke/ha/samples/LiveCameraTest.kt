@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package ee.schimke.ha.samples

import androidx.compose.ui.test.runDesktopComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.embed.HomeCard
import ee.schimke.ha.embed.PreviewHome
import ee.schimke.ha.embed.ProvideHome
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val STILL = "/api/camera_proxy/camera.printer?token=t"

val LiveCameraTest by testSuite {
  test("a live card asks for frames, and waits for one slower than they come") {
    val asked = Collections.synchronizedList(mutableListOf<String>())
    val came = AtomicInteger()
    val home =
      PreviewHome(
        PrintWatch.app.scope,
        HaSnapshot(
          states =
            mapOf(
              "camera.printer" to
                EntityState(
                  "camera.printer",
                  "idle",
                  buildJsonObject { put("entity_picture", STILL) },
                ),
            ),
          devices =
            mapOf(
              "camera.printer" to ee.schimke.ha.design.DeviceInfo("bambu_lab", deviceId = "d1"),
            ),
        ),
        pictures = { url ->
          asked += url
          // Longer than the two seconds between a live card's frames.
          if ("frame=" in url) delay(2_500)
          came.incrementAndGet()
          SampleFiles.picture("printer.jpg")
        },
      )
    val card =
      CardConfig(
        "picture-entity",
        buildJsonObject {
          put("type", "picture-entity")
          put("entity", "camera.printer")
          put("camera_view", "live")
        },
      )
    runDesktopComposeUiTest(400, 300) {
      setContent { ProvideHome(controller(PrintWatch), home) { HomeCard(card) } }
      val end = System.currentTimeMillis() + 30_000
      while (came.get() < 3 && System.currentTimeMillis() < end) {
        // The card is captured in real time; its frames come in the test's.
        Thread.sleep(20)
        mainClock.advanceTimeBy(200)
        waitForIdle()
      }
    }
    assertTrue(came.get() >= 3, "only ${came.get()} of ${asked.size} pictures arrived: $asked")
  }
}
