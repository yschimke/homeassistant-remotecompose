package ee.schimke.terrazzo

import android.app.Activity
import android.app.Application
import android.graphics.BitmapFactory
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.shared.LocalScreenCapturer
import ee.schimke.terrazzo.shared.MAX_SCREENSHOT_SIDE
import ee.schimke.terrazzo.shared.ScreenCaptureRoot
import ee.schimke.terrazzo.shared.ScreenProtectedException
import ee.schimke.terrazzo.shared.hiddenInScreenshots
import ee.schimke.terrazzo.shared.privateInScreenshots
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch

/**
 * The Android side of showing the agent the screen (docs/architecture/screen-share.md): a capture
 * holds the app's drawing, downscaled to at most 1800px, with private content blanked and the share
 * button left out, and a `FLAG_SECURE` window is never captured.
 */
val ScreenShareRobolectricTest by testSuite {
  robolectricTestSuite<ScreenShareRobolectricTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
        qualifiers = "w411dp-h914dp-xxhdpi"
      },
  )
}

internal class ScreenShareRobolectricTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        var activity: Activity? = null

        var png: ByteArray? = null

        var failure: Exception? = null

        var done = false

        @Composable
        fun Screen() {
          activity = LocalActivity.current
          val capturer = LocalScreenCapturer.current!!
          val scope = rememberCoroutineScope()
          Column {
            Text("Garage")
            Column(Modifier.fillMaxWidth().height(300.dp).background(Color.Blue)) {}
            // A stand-in for a secret shown in the clear.
            Column(
              Modifier.fillMaxWidth().height(300.dp).privateInScreenshots().background(Color.Red),
            ) {}
            TextButton(
              onClick = {
                scope.launch {
                  try {
                    png = capturer.capture()
                  } catch (e: ScreenProtectedException) {
                    failure = e
                  } finally {
                    done = true
                  }
                }
              },
              modifier = Modifier.hiddenInScreenshots().background(Color.Green),
            ) {
              Text("Show the agent")
            }
          }
        }

        fun show() = compose.setContent { MaterialTheme { ScreenCaptureRoot { Screen() } } }
      }
    } asContextForEach
      {
        test("a capture is downscaled and blanks private content") {
          show()
          compose.onNodeWithText("Show the agent").performClick()
          // Robolectric has no display to draw frames to: drawing the window stands in for the
          // frames a device draws while the capture waits.
          compose.waitUntil(timeoutMillis = 10_000) {
            if (!done) compose.onRoot().captureToImage()
            done
          }
          assertNotNull(png, "the screen was captured")
          val bitmap = assertNotNull(BitmapFactory.decodeByteArray(png, 0, png!!.size))
          // 411 x 914 dp at xxhdpi is about 1233 x 2742 px: scaled to 1800 on its long side.
          val longSide = maxOf(bitmap.width, bitmap.height)
          assertTrue(
            longSide in MAX_SCREENSHOT_SIDE - 50..MAX_SCREENSHOT_SIDE,
            "${bitmap.width}x${bitmap.height}",
          )
          var blue = 0
          var red = 0
          var green = 0
          for (x in 0 until bitmap.width step 4) for (y in 0 until bitmap.height step 4) {
            val pixel = bitmap.getPixel(x, y)
            val (r, g, b) = Triple(pixel shr 16 and 0xff, pixel shr 8 and 0xff, pixel and 0xff)
            if (b > 200 && r < 40 && g < 40) blue++
            if (r > 200 && g < 40 && b < 40) red++
            if (g > 200 && r < 40 && b < 40) green++
          }
          assertTrue(blue > 0, "the screen is in the capture")
          assertEquals(0, red, "private content is blanked")
          assertEquals(0, green, "the share button is left out")
          File("build/screen-share-android-example.png").writeBytes(png!!)
          // Back to normal on screen once captured.
          compose.onNodeWithText("Show the agent").performClick()
        }

        test("a secure window is never captured") {
          show()
          compose.runOnUiThread {
            activity!!.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
          }
          compose.onNodeWithText("Show the agent").performClick()
          compose.waitUntil(timeoutMillis = 5_000) { failure != null }
          assertEquals("This screen is protected and can't be shared.", failure!!.message)
          assertEquals(null, png)
        }
      }
  })
