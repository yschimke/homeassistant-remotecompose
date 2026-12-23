package ee.schimke.terrazzo.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.onNodeWithContentDescription
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The home chat's panel and its guided setup, as a person uses them. */
@OptIn(ExperimentalTestApi::class)
class HomeChatTest {
  private val agent = DashboardAgent(enabled = true, name = "Claude", chat = true, assist = true)

  @Test
  fun aStarterAsksAndTheReplyShows() = runComposeUiTest {
    val asked = mutableListOf<String>()
    val state = DashboardChatState { text, _, _, _, _ ->
      asked += text
      DashboardChatReply("Two lights are on.")
    }
    setContent { HomeChatPanel(agent, state, haCard = { _, _, _ -> }) }
    onNodeWithText(HOME_CHAT_STARTERS.first()).performClick()
    waitForIdle()
    onNodeWithText("Two lights are on.").assertExists()
    assertEquals(listOf(HOME_CHAT_STARTERS.first()), asked)
  }

  @Test
  fun resetAsksFirstThenEmptiesTheChat() = runComposeUiTest {
    val state = DashboardChatState { _, _, _, _, _ -> DashboardChatReply("Yes") }
    setContent { HomeChatPanel(agent, state, haCard = { _, _, _ -> }) }
    onNodeWithText("Reset").assertDoesNotExist()
    onNodeWithText(HOME_CHAT_STARTERS.first()).performClick()
    waitForIdle()
    onNodeWithText("Reset").performClick()
    onNodeWithText("Cancel").performClick()
    onNodeWithText("Yes").assertExists()
    onNodeWithText("Reset").performClick()
    onNodeWithText("Reset chat").performClick()
    waitForIdle()
    assertEquals(0, state.lines.size)
    onNodeWithText(HOME_CHAT_STARTERS.first()).assertExists()
  }

  @Test
  fun lockedControlsSaySoAndUnlockFromTheHeader() = runComposeUiTest {
    var unlocked by mutableStateOf(false)
    val state = DashboardChatState { _, _, _, _, _ -> DashboardChatReply("Yes") }
    setContent {
      HomeChatPanel(
        agent.copy(assist = true),
        state,
        haCard = { _, _, _ -> },
        lock = ControlsLock(unlocked) { unlocked = it },
      )
    }
    onNodeWithText("Controls are locked", substring = true).assertExists()
    onNodeWithContentDescription("Controls").performClick()
    waitForIdle()
    assertTrue(unlocked)
    onNodeWithText("Controls are locked", substring = true).assertDoesNotExist()
  }

  @Test
  fun offlineNothingIsSentAndTheNoteSaysSo() = runComposeUiTest {
    val asked = mutableListOf<String>()
    val state = DashboardChatState { text, _, _, _, _ ->
      asked += text
      DashboardChatReply("ok")
    }
    setContent {
      HomeChatPanel(agent, state, { _, _, _ -> }, note = "Reconnecting…", canSend = false)
    }
    onNodeWithText("Reconnecting…").assertExists()
    onNodeWithText(HOME_CHAT_STARTERS.first()).assertIsNotEnabled()
    assertEquals(emptyList(), asked)
  }

  @Test
  fun choosingAnAgentAsksForDeviceControlOnlyWhenItHasNone() = runComposeUiTest {
    val chosen = mutableListOf<Pair<String, Boolean>>()
    val agents =
      listOf(
        AgentOption(agentId = "conversation.claude", name = "Claude"),
        AgentOption(agentId = "conversation.gpt", name = "GPT", control = true),
      )
    setContent {
      AgentSetupGuide(
        AgentSetupStep.Choose(agents),
        "http://ha.local",
        onOpen = {},
        onChoose = { id, control -> chosen += id to control },
        onCheck = {},
      )
    }
    onNodeWithText("Use Claude").performClick()
    onNodeWithText("GPT").performClick()
    onNodeWithText("Use GPT").performClick()
    assertEquals(listOf("conversation.claude" to true, "conversation.gpt" to false), chosen)
  }

  @Test
  fun aProviderOpensItsHomeAssistantPage() = runComposeUiTest {
    val opened = mutableListOf<String>()
    setContent {
      AgentSetupGuide(
        AgentSetupStep.AddProvider,
        "http://ha.local",
        onOpen = { opened += it },
        onChoose = { _, _ -> },
        onCheck = {},
      )
    }
    onNodeWithText("Step 2 of 3: AI provider").assertExists()
    onNodeWithText("Claude").performClick()
    onNode(hasText("Add Claude") and hasClickAction()).performClick()
    assertEquals(listOf(addIntegrationUrl("http://ha.local", "anthropic")), opened)
  }
}
