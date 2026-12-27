package ee.schimke.terrazzo

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow

val MobileConnectionStatusUiTest by testSuite {
  robolectricTestSuite<MobileConnectionStatusUiTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
        qualifiers = "w360dp-h640dp-mdpi"
      },
  )
}

internal class MobileConnectionStatusUiTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        fun screenshot(name: String) {
          val directory = File("build/reports/mobile-connection-status").apply { mkdirs() }
          compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            require(bitmap.width <= 1800 && bitmap.height <= 1800)
            File(directory, "$name.png").outputStream().use {
              bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
          }
        }
      }
    } asContextForEach
      {
        test("pending connection uses connecting chrome without an error") {
          val raw = MutableStateFlow(SessionConnectionStatus.Failed)
          val session =
            object : HaSession by DemoHaSession() {
              override val connectionStatus = raw
            }
          compose.setContent { StatusChrome(rememberMobileConnectionStatus(session)) }
          compose.onNodeWithContentDescription("Connecting").assertExists()
          compose.onNodeWithText("Can't reach Home Assistant").assertDoesNotExist()
          screenshot("after-startup-pending")

          compose.runOnIdle { raw.value = SessionConnectionStatus.Connected }
          compose.onNodeWithContentDescription("Connected").assertExists()
          compose.onNodeWithText("Can't reach Home Assistant").assertDoesNotExist()
          screenshot("after-recovery")
        }

        test("first frames use current target and foreground state") {
          val raw = MutableStateFlow(SessionConnectionStatus.Failed)
          val failed =
            object : HaSession by DemoHaSession() {
              override val connectionStatus = raw
            }
          var session by mutableStateOf<HaSession>(failed)
          val owner =
            object : LifecycleOwner {
              override val lifecycle =
                LifecycleRegistry.createUnsafe(this).apply {
                  currentState = Lifecycle.State.RESUMED
                }
            }
          val frames = mutableListOf<ConnectionStatus>()
          compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
              val status = rememberMobileConnectionStatus(session)
              SideEffect { frames += status }
              StatusChrome(status)
            }
          }
          compose.onNodeWithContentDescription("Connecting").assertExists()
          compose.runOnIdle { assertEquals(ConnectionStatus.Pending, frames.first()) }
          compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
          compose.onNodeWithContentDescription("Connecting").assertExists()
          compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
          compose.onNodeWithContentDescription("Connecting").assertExists()
          compose.runOnIdle { session = DemoHaSession() }
          compose.onNodeWithContentDescription("Connected").assertExists()
          // Covered in part, by a permission question say: still on screen, so still connected.
          compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
          compose.onNodeWithContentDescription("Connected").assertExists()
          compose.runOnIdle { session = failed }
          compose.onNodeWithContentDescription("Connecting").assertExists()
        }

        test("no status moves the dashboard under the bar") {
          var status by mutableStateOf(ConnectionStatus.Connected)
          compose.setContent { StatusChrome(status) }
          val top = compose.onNodeWithText("First card").getBoundsInRoot()
          ConnectionStatus.entries.forEach {
            compose.runOnIdle { status = it }
            assertEquals(top, compose.onNodeWithText("First card").getBoundsInRoot(), "$it")
          }
        }

        test("confirmed failure keeps existing error chrome") {
          compose.setContent { StatusChrome(ConnectionStatus.Failed) }
          compose.onNodeWithContentDescription("Failed").assertExists()
          compose.onNodeWithText("Can't reach Home Assistant").assertExists()
          screenshot("lasting-failure")
        }
      }
  })

@Composable
private fun StatusChrome(status: ConnectionStatus) {
  MaterialTheme {
    Surface {
      Scaffold(
        topBar = {
          DashboardTopBar(
            title = { Text("Home Assistant") },
            notifications = emptyList(),
            onDismissNotification = {},
            onClearNotifications = {},
            connectionStatus = status,
            onRetryConnection = {},
            writeMode = false,
            onWriteModeChange = {},
            overflowMenu = {},
          )
        },
        bottomBar = { ConnectionStatusStrip(status = status, onRetry = {}) },
      ) {
        LazyColumn(contentPadding = it) { item { Text("First card") } }
      }
    }
  }
}
