package ee.schimke.terrazzo.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val CameraFramesTest by testSuite {
  robolectricTestSuite<CameraFramesTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = android.app.Application::class
      },
  )
}

internal class CameraFramesTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val frames = CameraFrames(Files.createTempDirectory("frames").toFile())
      }
    } asContextForEach
      {
        test("keeps the last frame of each homes camera and when it was taken") {
          frames.put(HOME, "camera.door", bitmap(4), takenAtMs = 1_000_000)
          frames.put(HOME, "camera.door", bitmap(8), takenAtMs = 2_000_000)

          val frame = assertNotNull(frames.get(HOME, "camera.door"))
          assertEquals(8, frame.bitmap.width)
          assertEquals(2_000_000, frame.takenAtMs)
          assertEquals(2_000_000, frames.takenAtMs("$HOME/", "camera.door"))
          assertNull(frames.get("http://other", "camera.door"))
          assertNull(frames.takenAtMs(HOME, "camera.garden"))
        }

        test("a playing cameras picture stands in for its still, until it is old") {
          var now = 0L
          val pictures = VideoPictures { now }
          val still = "$HOME/api/camera_proxy/camera.door?token=t&frame=5"
          assertNull(pictures.jpeg(still))
          pictures.put("camera.door", bitmap(8))

          val jpeg = assertNotNull(pictures.jpeg(still))
          assertEquals(8, BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).width)
          assertNull(pictures.jpeg("$HOME/api/camera_proxy/camera.garden?token=t"))
          assertNull(pictures.jpeg("$HOME/api/image_proxy/image.door"))

          now = VideoPictures.MAX_AGE_MS + 1
          assertNull(pictures.jpeg(still))
        }

        test("signing out forgets them") {
          frames.put(HOME, "camera.door", bitmap(4), takenAtMs = 1_000_000)
          frames.clear()
          assertNull(frames.get(HOME, "camera.door"))
        }
      }
  })

private const val HOME = "http://home"

private fun bitmap(size: Int) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
