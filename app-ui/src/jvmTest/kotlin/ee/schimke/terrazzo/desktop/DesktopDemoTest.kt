@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaConfig
import ee.schimke.terrazzo.core.session.DemoHaServer
import ee.schimke.terrazzo.shared.TerrazzoMultiplatformApp
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The desktop's demo is the app itself, on a made-up home this process serves ([DemoHaServer]). */
val DesktopDemoTest by testSuite {
  test("the demo opens a dashboard, offers no saving to it, and can be left") {
    val server = DemoHaServer().start()
    try {
      runComposeUiTest {
        var left = false
        setContent {
          TerrazzoMultiplatformApp(
            hostedConfig = HaConfig(server.url, ""),
            hostedAccessToken = { server.mintToken() },
            demo = true,
            onSignOut = { left = true },
          )
        }
        waitUntil(timeoutMillis = 20_000) {
          onAllNodes(hasText("Security", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, onAllNodes(hasText("Pick your first dashboard")).fetchSemanticsNodes().size)
        onNodeWithContentDescription("Settings").performClick()
        onNodeWithText("Demo home").assertExists()
        onNodeWithText("Exit demo").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { left }
      }
    } finally {
      server.stop()
    }
  }

  for (path in
    listOf(
      "/api/camera_proxy/camera.back_door_camera?token=demo&frame=12",
      "/api/camera_proxy/camera.p1s_camera?frame=1",
      "/api/image_proxy/image.plate_cover?token=demo",
      "/api/image/serve/person/512x512",
    )) {
    test("the demo home has a picture for $path") {
      val picture = assertNotNull(DesktopDemoImages.image(path))
      assertEquals("image/png", picture.contentType)
      assertNotNull(ImageIO.read(picture.bytes.inputStream()))
    }
  }
}
