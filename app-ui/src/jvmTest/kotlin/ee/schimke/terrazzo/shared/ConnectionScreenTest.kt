package ee.schimke.terrazzo.shared

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
val ConnectionScreenTest by testSuite {
  test("browser sign in is primary and token form is advanced") {
    runComposeUiTest {
      var server: String? = null
      var connected: Pair<String, String>? = null
      setContent {
        AppChromeTheme("classic", dark = false, host = null) {
          ConnectionScreen(false, null, { server = it }) { url, token -> connected = url to token }
        }
      }
      onNodeWithText("Long-lived access token").assertDoesNotExist()
      onNodeWithText("Sign in with Home Assistant").assertIsNotEnabled()
      onNodeWithText("Home Assistant address").performTextInput("https://ha.test/")
      onNodeWithText("Sign in with Home Assistant").performClick()
      assertEquals("https://ha.test", server)
      onNodeWithText("Advanced options").performClick()
      onNodeWithText("Long-lived access token").performTextInput("manual-token")
      onNodeWithText("Connect").performClick()
      assertEquals("https://ha.test/" to "manual-token", connected)
      onNodeWithText("Hide advanced options").performClick()
      onNodeWithText("Long-lived access token").assertDoesNotExist()
    }
  }

  test("browser errors and cancellation are visible without opening advanced") {
    runComposeUiTest {
      var cancelled = false
      setContent {
        ConnectionScreen(true, "Sign-in failed", {}, true, { cancelled = true }) { _, _ -> }
      }
      onNodeWithText("Sign-in failed").assertExists()
      onNodeWithText("Waiting for browser…").assertIsNotEnabled()
      onNodeWithText("Advanced options").assertIsNotEnabled()
      onNodeWithText("Cancel sign-in").performClick()
      assertEquals(true, cancelled)
    }
  }

  test("hosts without browser sign in retain token support") {
    runComposeUiTest {
      setContent { ConnectionScreen(false, null, null) { _, _ -> } }
      onNodeWithText("Long-lived access token").assertExists()
      onNodeWithText("Advanced options").assertDoesNotExist()
    }
  }

  test("the demo is offered only where the host has one") {
    runComposeUiTest {
      var opened = false
      setContent {
        ConnectionScreen(false, null, {}, onDemo = { opened = true }) { _, _ -> }
      }
      onNodeWithText("Try the demo").performScrollTo().performClick()
      assertEquals(true, opened)
    }
  }

  test("without a demo none is offered") {
    runComposeUiTest {
      setContent { ConnectionScreen(false, null, {}) { _, _ -> } }
      onNodeWithText("Try the demo").assertDoesNotExist()
    }
  }
}
