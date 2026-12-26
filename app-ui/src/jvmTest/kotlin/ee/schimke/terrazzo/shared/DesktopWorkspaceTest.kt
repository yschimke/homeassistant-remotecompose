@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.terrazzo.dashboard.DashboardListState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val DesktopWorkspaceTest by testSuite {
  test("sidebar selects the default dashboard and navigates by path") {
    runComposeUiTest {
      var selected: String? = null
      var settings = 0
      setContent {
        MaterialTheme {
          DesktopDashboardSidebar(
            dashboards,
            null,
            true,
            false,
            true,
            onDashboard = { selected = it },
            onSettings = { settings++ },
          )
        }
      }
      onNodeWithText("Overview").assertIsSelected()
      onNodeWithText("Upstairs").performClick()
      runOnIdle { assertEquals("upstairs", selected) }
      onNodeWithText("Settings").performClick()
      runOnIdle { assertEquals(1, settings) }
    }
  }

  test("sidebar starts a new dashboard only with an agent") {
    runComposeUiTest {
      var agent by mutableStateOf(false)
      var started = 0
      setContent {
        MaterialTheme {
          DesktopDashboardSidebar(
            dashboards,
            null,
            true,
            false,
            true,
            onDashboard = {},
            onSettings = {},
            onNewDashboard = if (agent) ({ started++ }) else null,
          )
        }
      }
      onNodeWithText("New dashboard").assertDoesNotExist()
      runOnIdle { agent = true }
      onNodeWithText("New dashboard").performClick()
      runOnIdle { assertEquals(1, started) }
    }
  }

  test("sidebar opens the ready-made dashboards") {
    runComposeUiTest {
      var opened = 0
      setContent {
        MaterialTheme {
          DesktopDashboardSidebar(
            dashboards,
            null,
            true,
            false,
            true,
            onDashboard = {},
            onSettings = {},
            onReadyMade = { opened++ },
          )
        }
      }
      onNodeWithText("Add ready-made").performClick()
      runOnIdle { assertEquals(1, opened) }
    }
  }

  test("sidebar names the home and says when it is reconnecting") {
    runComposeUiTest {
      var connected by mutableStateOf(true)
      setContent {
        MaterialTheme {
          DesktopDashboardSidebar(
            dashboards,
            null,
            true,
            false,
            true,
            onDashboard = {},
            onSettings = {},
            homeName = "Demo home",
            connected = connected,
          )
        }
      }
      onNodeWithText("Demo home").assertExists()
      onNodeWithText("Connected").assertExists()
      runOnIdle { connected = false }
      onNodeWithText("Reconnecting…").assertExists()
    }
  }

  test("editing disables sidebar actions until editing finishes") {
    runComposeUiTest {
      var enabled by mutableStateOf(false)
      var navigations = 0
      setContent {
        MaterialTheme {
          DesktopDashboardSidebar(
            dashboards,
            null,
            false,
            false,
            enabled,
            onDashboard = { navigations++ },
            onSettings = { navigations++ },
          )
        }
      }
      onNodeWithText("Upstairs").assertIsNotEnabled().performClick()
      onNodeWithText("Settings").assertIsNotEnabled().performClick()
      runOnIdle {
        assertEquals(0, navigations)
        enabled = true
      }
      onNodeWithText("Upstairs").assertIsEnabled().performClick()
      runOnIdle { assertEquals(1, navigations) }
    }
  }

  test("clearing the connection revokes native commands") {
    val commands = DesktopCommands()
    var calls = 0
    assertFalse(commands.canNavigate)
    assertFalse(commands.canEdit)
    commands.bind({ calls++ }, { calls++ }, { calls++ }, { calls++ })
    assertTrue(commands.canFind)
    assertTrue(commands.canNavigate)
    assertTrue(commands.canEdit)
    commands.home()
    commands.settings()
    commands.edit()
    commands.find()
    assertEquals(4, calls)
    commands.clear()
    commands.home()
    commands.settings()
    commands.edit()
    commands.find()
    assertFalse(commands.canNavigate)
    assertFalse(commands.canEdit)
    assertFalse(commands.canFind)
    assertEquals(4, calls)
  }
}

private val dashboards =
  DashboardListState.Ready(
    listOf(DashboardSummary(null, "Overview"), DashboardSummary("upstairs", "Upstairs")),
  )
