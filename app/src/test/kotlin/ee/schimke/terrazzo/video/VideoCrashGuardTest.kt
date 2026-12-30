package ee.schimke.terrazzo.video

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.graphics.Bitmap
import android.os.Process
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivityManager

val VideoCrashGuardTest by testSuite {
  robolectricTestSuite<VideoCrashGuardTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
        qualifiers = "w360dp-h640dp-xhdpi"
      },
  )
}

internal class VideoCrashGuardTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        /** A video that was still playing as the process ended for [reason]. */
        suspend fun endedWhilePlaying(context: Context, reason: Int) {
          lateinit var left: String
          VideoCrashGuard(context).whilePlaying { left = marker(context).readText() }
          marker(context).writeText(left)
          shadowOf(context.getSystemService(ActivityManager::class.java))
            .addApplicationExitInfo(
              ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(context.packageName)
                .setPackageUid(Process.myUid())
                .setPid(Process.myPid())
                .setReason(reason)
                .setTimestamp(System.currentTimeMillis() + 1_000)
                .build(),
            )
        }

        fun marker(context: Context) = directory(context).resolve("playing")

        private fun directory(context: Context) =
          File(context.noBackupFilesDir, "terrazzo/live-video")
      }
    } asContextForEach
      {
        test("video that crashed the app stays off, also after a restart, until allowed") {
          val context = ApplicationProvider.getApplicationContext<Context>()
          runTest {
            endedWhilePlaying(context, ApplicationExitInfo.REASON_CRASH_NATIVE)
            assertFailsWith<VideoCrashedException> { VideoCrashGuard(context).whilePlaying {} }
            val restarted = VideoCrashGuard(context)
            assertFailsWith<VideoCrashedException> { restarted.whilePlaying {} }
            assertTrue(restarted.blocked.value)
            restarted.allow()
            assertEquals("played", restarted.whilePlaying { "played" })
            assertEquals("played", VideoCrashGuard(context).whilePlaying { "played" })
          }
        }

        for (startedBeforeUpdate in listOf(true, false)) {
          val order = if (startedBeforeUpdate) "noticed before" else "first noticed after"
          test("an update of the app turns video on again, its crash $order the update") {
            val context = ApplicationProvider.getApplicationContext<Context>()
            runTest {
              endedWhilePlaying(context, ApplicationExitInfo.REASON_CRASH_NATIVE)
              if (startedBeforeUpdate) {
                assertFailsWith<VideoCrashedException> { VideoCrashGuard(context).whilePlaying {} }
              }
              shadowOf(context.packageManager)
                .getInternalMutablePackageInfo(context.packageName)
                .longVersionCode += 1
              assertEquals("played", VideoCrashGuard(context).whilePlaying { "played" })
            }
          }
        }

        for ((end, reason) in
          mapOf(
            "swiped away" to ApplicationExitInfo.REASON_USER_REQUESTED,
            "out of memory" to ApplicationExitInfo.REASON_LOW_MEMORY,
            "a Java crash" to ApplicationExitInfo.REASON_CRASH,
          )) {
          test("an app that ended while playing, $end, still plays video") {
            val context = ApplicationProvider.getApplicationContext<Context>()
            endedWhilePlaying(context, reason)
            runTest { assertEquals("played", VideoCrashGuard(context).whilePlaying { "played" }) }
          }
        }

        test("the marker is there only while a video plays") {
          val context = ApplicationProvider.getApplicationContext<Context>()
          val guard = VideoCrashGuard(context)
          runTest {
            guard.whilePlaying {
              guard.whilePlaying {}
              assertTrue(marker(context).isFile)
            }
          }
          assertFalse(marker(context).exists())
        }

        test("the card says its video crashed, and offers to try again") {
          var tries = 0
          compose.setContent {
            MaterialTheme {
              Column {
                for (problem in
                  listOf(
                    VideoStatus.Crashed,
                    VideoStatus.Failed(),
                    VideoStatus.Failed("couldn't connect to the camera"),
                  )) {
                  Box(Modifier.fillMaxWidth().height(160.dp).background(Color.Gray)) {
                    LiveVideoProblemNote(problem, onTryAgain = { tries++ })
                  }
                }
              }
            }
          }
          compose.onNodeWithText("Live video isn't playing").assertExists()
          compose
            .onNodeWithText("Live video isn't playing: couldn't connect to the camera")
            .assertExists()
          val directory = File("build/reports/tests/live-video").apply { mkdirs() }
          File(directory, "problems.png").outputStream().use {
            compose
              .onRoot()
              .captureToImage()
              .asAndroidBitmap()
              .compress(Bitmap.CompressFormat.PNG, 100, it)
          }
          compose.onNodeWithText("Try again").performClick()
          assertEquals(1, tries)
        }
      }
  })
