@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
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
    commands.bind({ calls++ }, { calls++ }, { calls++ })
    assertTrue(commands.canNavigate)
    assertTrue(commands.canEdit)
    commands.home()
    commands.settings()
    commands.edit()
    assertEquals(3, calls)
    commands.clear()
    commands.home()
    commands.settings()
    commands.edit()
    assertFalse(commands.canNavigate)
    assertFalse(commands.canEdit)
    assertEquals(3, calls)
  }
}

private val dashboards =
  DashboardListState.Ready(
    listOf(DashboardSummary(null, "Overview"), DashboardSummary("upstairs", "Upstairs")),
  )
