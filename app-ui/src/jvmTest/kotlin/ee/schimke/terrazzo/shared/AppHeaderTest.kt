package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.terrazzo.dashboard.DashboardSwitcher
import ee.schimke.terrazzo.dashboard.TopBarOverflowMenu
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val AppHeaderTest by testSuite {
  test("setup checks both paths without assuming a client signed in") {
    runComposeUiTest {
      var enabled by mutableStateOf(false)
      var admin by mutableStateOf(true)
      var copied = ""
      var started = false
      setContent {
        DashboardAgentSetup(
          agent = DashboardAgent.Off,
          mcpEnabled = enabled,
          admin = admin,
          endpoint = "https://ha.local/api/terrazzo/mcp",
          onConfigure = {},
          onProvider = {},
          onCopy = { copied = it },
          onCheck = { enabled = true },
          checking = false,
          failed = false,
          onStart = { started = true },
          onDismiss = {},
        )
      }
      onNodeWithText("Manage providers").assertExists()
      onNodeWithText("External app").performClick()
      onNodeWithText("MCP server off").assertExists()
      onNodeWithText("Open sessions").assertDoesNotExist()
      onNodeWithText("Check setup again").performClick()
      onNodeWithText("MCP server enabled").assertExists()
      onNodeWithText("Copy MCP address").performClick()
      assertEquals("https://ha.local/api/terrazzo/mcp", copied)
      onNodeWithText("Open sessions").performClick()
      assertTrue(started)
      admin = false
      onNodeWithText("Configure Terrazzo").assertDoesNotExist()
      onNodeWithText("HA chat").performClick()
      onNodeWithText("Manage providers").assertDoesNotExist()
    }
  }

  test("header carries settings and full screen") {
    runComposeUiTest {
      var settings by mutableStateOf(false)
      var fullScreen by mutableStateOf(false)
      setContent {
        Row {
          HeaderActions(
            onSettings = { settings = true },
            isFullScreen = fullScreen,
            onToggleFullScreen = { fullScreen = !fullScreen },
          )
        }
      }
      onNodeWithContentDescription("Settings").performClick()
      assertEquals(true, settings)
      onNodeWithContentDescription("Full screen").performClick()
      assertEquals(true, fullScreen)
      onNodeWithContentDescription("Exit full screen").assertExists()
    }
  }

  test("a host without full screen shows only settings") {
    runComposeUiTest {
      setContent { Row { HeaderActions(onSettings = {}, isFullScreen = false, null) } }
      onNodeWithContentDescription("Settings").assertExists()
      onNodeWithContentDescription("Full screen").assertDoesNotExist()
    }
  }

  test("card style is chosen in settings") {
    runComposeUiTest {
      var style by mutableStateOf("classic")
      setContent {
        AppChromeTheme(style, dark = false, host = null) {
          Text("page:${MaterialTheme.colorScheme.surface.toArgb()}")
          CardStyleSetting(style) { style = it }
        }
      }
      // Classic draws the chrome in Home Assistant's default page color, not Material's lavender.
      onNodeWithText("page:${0xFFFAFAFA.toInt()}").assertExists()
      onNodeWithContentDescription("Card style: Classic").performClick()
      onNodeWithText("LCD").performClick()
      assertEquals("lcd", style)
      onNodeWithContentDescription("Card style: LCD").assertExists()
      // The chrome follows the card style: the LCD page sits between its card and outline greens.
      onNodeWithText("page:${0xFFFAFAFA.toInt()}").assertDoesNotExist()
    }
  }

  test("a chosen card style is kept across launches") {
    val file = Files.createTempDirectory("terrazzo").resolve("settings.properties").toFile()
    assertEquals("classic", storedCardStyle(FileAppStorage(file)))
    FileAppStorage(file).set(CARD_STYLE_KEY, "braun")
    assertEquals("braun", storedCardStyle(FileAppStorage(file)))
    // A style no longer offered falls back rather than drawing in an unknown look.
    FileAppStorage(file).set(CARD_STYLE_KEY, "retired")
    assertEquals("classic", storedCardStyle(FileAppStorage(file)))
    assertEquals("classic", storedCardStyle(null))
    // The desktop app starts in Home Assistant's own look.
    assertEquals("home-assistant", storedCardStyle(null, "home-assistant"))
  }

  test("less frequent dashboard actions are in more options") {
    runComposeUiTest {
      var opened by mutableStateOf("")
      setContent {
        Row {
          DashboardMoreMenu(
            onEdit = { opened = "edit" },
            onAskAgent = null,
            onCustomize = { opened = "customize" },
          )
        }
      }
      onNodeWithText("Customize").assertDoesNotExist()
      onNodeWithContentDescription("More options").performClick()
      onNodeWithText("Ask your agent").assertDoesNotExist()
      onNodeWithText("Customize").performClick()
      assertEquals("customize", opened)
    }
  }

  test("editing is one entry and the chat leads only without the ask button") {
    runComposeUiTest {
      var opened by mutableStateOf("")
      var askButtonShown by mutableStateOf(true)
      setContent {
        Row {
          DashboardMoreMenu(
            onEdit = { opened = "edit" },
            onAskAgent = if (askButtonShown) null else ({ opened = "chat" }),
            onCustomize = null,
            askAgentLabel = "Chat with your agent",
          )
        }
      }
      onNodeWithContentDescription("More options").performClick()
      // The dashboard's "Ask <agent>" button is the one way in to the agent.
      onNodeWithText("Chat with your agent").assertDoesNotExist()
      onNodeWithText("Edit by hand").assertDoesNotExist()
      onNodeWithText("New dashboard").assertDoesNotExist()
      onNodeWithText("Edit dashboard").performClick()
      assertEquals("edit", opened)

      askButtonShown = false
      onNodeWithContentDescription("More options").performClick()
      val chat = onNodeWithText("Chat with your agent").fetchSemanticsNode().boundsInRoot.top
      val edit = onNodeWithText("Edit dashboard").fetchSemanticsNode().boundsInRoot.top
      assertTrue(chat < edit, "without the Ask button, the chat with the agent comes first")
      onNodeWithText("Chat with your agent").performClick()
      assertEquals("chat", opened)
    }
  }

  test("new dashboard ends the dashboard switcher") {
    runComposeUiTest {
      var made = false
      var switched: String? = null
      setContent {
        DashboardSwitcher(
          listOf(
            DashboardSummary(urlPath = "home", title = "Home"),
            DashboardSummary(urlPath = "security", title = "Security"),
          ),
          currentUrlPath = "home",
          onSwitch = { switched = it },
          onNewDashboard = { made = true },
        )
      }
      onNodeWithContentDescription("Switch dashboard", useUnmergedTree = true).performClick()
      val last = onNodeWithText("Security").fetchSemanticsNode().boundsInRoot.top
      val new = onNodeWithText("New dashboard").fetchSemanticsNode().boundsInRoot.top
      assertTrue(last < new, "New dashboard comes after the dashboards")
      onNodeWithText("New dashboard").performClick()
      assertTrue(made)
      assertEquals(null, switched)
    }
  }

  test("a single dashboard still offers new dashboard") {
    runComposeUiTest {
      var made = false
      setContent {
        DashboardSwitcher(
          listOf(DashboardSummary(urlPath = "home", title = "Home")),
          currentUrlPath = "home",
          onSwitch = {},
          onNewDashboard = { made = true },
        )
      }
      onNodeWithContentDescription("Switch dashboard", useUnmergedTree = true).performClick()
      onNodeWithText("New dashboard").performClick()
      assertTrue(made)
    }
  }

  test("the overflow menu has one entry per job") {
    runComposeUiTest {
      var opened by mutableStateOf("")
      setContent {
        Row {
          TopBarOverflowMenu(
            onOpenSettings = { opened = "settings" },
            onOpenWidgets = { opened = "widgets" },
            onSignOut = { opened = "signout" },
            onEditDashboard = { opened = "edit" },
            onOpenRoom = { opened = "room" },
          )
        }
      }
      onNodeWithContentDescription("More options").performClick()
      val labels = listOf("This room", "Edit dashboard", "Manage widgets", "Settings", "Sign out")
      val tops = labels.map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
      assertEquals(tops.sorted(), tops, "in the order $labels")
      listOf("Chat with your agent", "Edit by hand", "New dashboard").forEach {
        onNodeWithText(it).assertDoesNotExist()
      }
      onNodeWithText("Edit dashboard").performClick()
      assertEquals("edit", opened)
    }
  }

  test("the overflow menu says when a widget is not showing its design") {
    runComposeUiTest {
      setContent {
        TopBarOverflowMenu(
          onOpenSettings = {},
          onOpenWidgets = {},
          onSignOut = {},
          widgetsWithoutDesign = 1,
        )
      }
      onNodeWithContentDescription("More options, a widget needs attention").performClick()
      onNodeWithText("1 isn't showing its design", substring = true, useUnmergedTree = true)
        .assertExists()
    }
  }

  test("a missing dashboard can still switch to the only other") {
    runComposeUiTest {
      var switched: String? = "unset"
      setContent {
        DashboardSwitcher(
          listOf(DashboardSummary(urlPath = "wall-panel", title = "Wall panel")),
          currentUrlPath = "deleted",
          onSwitch = { switched = it },
        )
      }
      onNodeWithContentDescription("Switch dashboard", useUnmergedTree = true).performClick()
      onNodeWithText("Wall panel").performClick()
      assertEquals("wall-panel", switched)
    }
  }
}
