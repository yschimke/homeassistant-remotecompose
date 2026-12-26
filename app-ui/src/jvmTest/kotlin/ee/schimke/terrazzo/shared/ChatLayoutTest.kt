@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Where the open chat sits: the whole of a phone, docked or floating on a wider screen. */
val ChatLayoutTest by testSuite {
  test("on a wide screen the chat docks beside the dashboard which narrows") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 1400, height = 900) {
      showChatChatLayout(chat())
      val full = onNodeWithTag("dashboard").getBoundsInRoot()
      onNodeWithText("Ask Ollama").performClick()
      // Docked: a full-height pane on the right, the dashboard beside it, not under it.
      val pane = onNodeWithContentDescription("Close the chat").getBoundsInRoot()
      val narrowed = onNodeWithTag("dashboard").getBoundsInRoot()
      assertTrue(narrowed.right < full.right, "the dashboard makes room: $narrowed vs $full")
      assertTrue(pane.left >= narrowed.right, "the chat is beside it: $pane")
      onNodeWithContentDescription("Float the chat").assertExists()
      onNodeWithText("Message").assertExists()

      // Floating: over the full-width dashboard, a tall panel, not a little window.
      onNodeWithContentDescription("Float the chat").performClick()
      assertEquals(full, onNodeWithTag("dashboard").getBoundsInRoot())
      onNodeWithContentDescription("Dock the chat").assertExists()
      val message = onNodeWithText("Message").getBoundsInRoot()
      val close = onNodeWithContentDescription("Close the chat").getBoundsInRoot()
      assertTrue(
        message.bottom - close.top > 700.dp,
        "the floating chat is tall: $close to $message",
      )
    }
  }

  test("what the person typed stays when the chat moves") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 1400, height = 900) {
      showChatChatLayout(chat())
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Message").performTextInput("Turn on the")
      onNodeWithContentDescription("Float the chat").performClick()
      onNodeWithText("Turn on the").assertExists()
    }
  }

  test("a reply on its way still arrives when the chat moves or closes") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 1400, height = 900) {
      val reply = CompletableDeferred<DashboardChatReply>()
      lateinit var state: DashboardChatState
      showChatChatLayout {
        rememberDashboardChat("connection", "home") { _, _, _, _, _, _ -> reply.await() }
          .also { state = it }
      }
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Message").performTextInput("Turn on the hall")
      onNodeWithContentDescription("Send").performClick()
      // The panel leaves composition twice while Home Assistant is still answering.
      onNodeWithContentDescription("Float the chat").performClick()
      onNodeWithContentDescription("Close the chat").performClick()
      reply.complete(DashboardChatReply("The hall is on."))
      waitForIdle()
      assertEquals("The hall is on.", state.lines.last().text)
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("The hall is on.").assertExists()
    }
  }

  test("a turned phone keeps the chat open and the words typed") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 400, height = 800) {
      // StateRestorationTester isn't on desktop: the activity's saved state, by hand.
      var registry by mutableStateOf(SaveableStateRegistry(null) { true })
      var alive by mutableStateOf(true)
      lateinit var state: DashboardChatState
      setContent {
        CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
          if (alive) {
            state =
              rememberDashboardChat("connection", "home") { _, _, _, _, _, _ ->
                DashboardChatReply("ok")
              }
          }
        }
      }
      state.open = true
      state.typed = "Turn on the"
      waitForIdle()
      val before = state
      // The activity is recreated: the state is new, its open flag and composer text restored.
      val saved = registry.performSave()
      alive = false
      waitForIdle()
      registry = SaveableStateRegistry(saved) { true }
      alive = true
      waitForIdle()
      assertTrue(state !== before, "a fresh state after recreation")
      assertTrue(state.open)
      assertEquals("Turn on the", state.typed)
    }
  }

  test("a hidden chat holds no pane") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 1400, height = 900) {
      val state = chat().apply { open = true }
      var shown by mutableStateOf(true)
      setContent {
        DashboardWithChat(
          state,
          docked = true,
          shown = shown,
          content = { modifier -> Box(modifier.testTag("dashboard")) { Text("Lights") } },
        ) { modifier, inPane, _ ->
          if (shown)
            DashboardChat(agent, state, { ChatScreen() }, {}, modifier = modifier, docked = inPane)
        }
      }
      val docked = onNodeWithTag("dashboard").getBoundsInRoot()
      // Customizing hides the chat: the dashboard takes the whole width, with no empty pane.
      shown = false
      waitForIdle()
      val full = onNodeWithTag("dashboard").getBoundsInRoot()
      assertTrue(full.right > docked.right, "the dashboard widens: $full vs $docked")
      assertEquals(onRoot().getBoundsInRoot().right, full.right)
    }
  }

  test("on a phone the chat is the screen and cannot dock") {
    @Suppress("DEPRECATION")
    runDesktopComposeUiTest(width = 400, height = 800) {
      showChatChatLayout(chat())
      onNodeWithText("Ask Ollama").performClick()
      val root = onRoot().getBoundsInRoot()
      val close = onNodeWithContentDescription("Close the chat").getBoundsInRoot()
      val message = onNodeWithText("Message").getBoundsInRoot()
      // Across the screen (less the margins and Send) and down to its foot.
      assertTrue(message.width > root.width - 120.dp, "full width: $message in $root")
      assertTrue(message.bottom > 700.dp && close.top < 60.dp, "full height: $close to $message")
      onNodeWithContentDescription("Dock the chat").assertDoesNotExist()
      onNodeWithContentDescription("Float the chat").assertDoesNotExist()
    }
  }

  test("a web or desktop chat card asks before opening the garage and runs the rest") {
    runComposeUiTest {
      val ran = mutableListOf<String>()
      val connection =
        AppConnection(
          ee.schimke.ha.client.HaConfig("http://127.0.0.1:9", ""),
          hostedAction = { payload ->
            ran += payload
            true
          },
        )
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "cover.garage" to
                EntityState(
                  "cover.garage",
                  "closed",
                  JsonObject(
                    mapOf(
                      "friendly_name" to JsonPrimitive("Garage door"),
                      "device_class" to JsonPrimitive("garage"),
                    ),
                  ),
                ),
              "light.kitchen" to EntityState("light.kitchen", "off"),
            ),
        )
      lateinit var cards: ChatCards
      setContent {
        cards = rememberChatCards(connection, snapshot)
        cards.Prompts()
      }
      // A light runs as a dashboard tap does.
      runOnIdle { cards.tap(togglePayload("light.kitchen")) }
      waitUntil { ran.size == 1 }
      assertTrue("light.kitchen" in ran.single())
      // The garage door waits on the person: nothing ran until they say Run.
      runOnIdle { cards.tap(togglePayload("cover.garage")) }
      onNodeWithText("Run this on Garage door?").assertExists()
      assertEquals(1, ran.size)
      onNodeWithText("Cancel").performClick()
      onNodeWithText("Run this on Garage door?").assertDoesNotExist()
      assertEquals(1, ran.size)
      runOnIdle { cards.tap(togglePayload("cover.garage")) }
      onNodeWithText(HIGH_RISK_RUN).performClick()
      waitUntil { ran.size == 2 }
      assertTrue("cover.garage" in ran.last())
    }
  }

  test("lock and alarm cards only show") {
    assertTrue(chatSlotsReadOnly(listOf("lock.front_door")))
    assertTrue(chatSlotsReadOnly(listOf("light.hall", "alarm_control_panel.home")))
    assertTrue(!chatSlotsReadOnly(listOf("light.hall", "cover.garage")))
    assertEquals(
      HaAction.Toggle("light.hall"),
      chatCardAction(togglePayload("light.hall")),
    )
  }
}

private val agent = DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true)

private fun ComposeUiTest.showChatChatLayout(
  state: DashboardChatState,
  startDocked: Boolean = true,
) = showChatChatLayout(startDocked) { state }

private fun ComposeUiTest.showChatChatLayout(
  startDocked: Boolean = true,
  rememberState: @Composable () -> DashboardChatState,
) {
  setContent {
    val state = rememberState()
    var docked by remember { mutableStateOf(startDocked) }
    DashboardWithChat(
      state,
      docked,
      content = { modifier -> Box(modifier.testTag("dashboard")) { Text("Lights") } },
    ) { modifier, inPane, canDock ->
      DashboardChat(
        agent,
        state,
        screen = { ChatScreen() },
        onDraft = {},
        modifier = modifier,
        docked = inPane,
        onDockedChange = if (canDock) ({ docked = it }) else null,
      )
    }
  }
}

private fun chat() = DashboardChatState { _, _, _, _, _ -> DashboardChatReply("ok") }
