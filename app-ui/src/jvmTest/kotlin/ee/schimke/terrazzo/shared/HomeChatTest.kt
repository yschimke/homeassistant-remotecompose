package ee.schimke.terrazzo.shared

import androidx.compose.ui.test.*
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import kotlin.test.Test
import kotlin.test.assertEquals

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
    onNodeWithText("Add Claude").performClick()
    assertEquals(listOf(addIntegrationUrl("http://ha.local", "anthropic")), opened)
  }
}
