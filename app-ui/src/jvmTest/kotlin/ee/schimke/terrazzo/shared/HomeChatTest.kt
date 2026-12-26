@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.AgentAdvice
import ee.schimke.ha.client.dashboard.AgentChoice
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.model.EntityState
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The home chat's panel and its guided setup, as a person uses them. */
@Suppress("DEPRECATION")
val HomeChatTest by testSuite {
  test("a starter asks and the reply shows") {
    runComposeUiTest {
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
  }

  test("a long press copies a message as it reads") {
    runComposeUiTest {
      var copied: AnnotatedString? = null
      val clipboard =
        object : ClipboardManager {
          override fun getText() = copied

          override fun setText(annotatedString: AnnotatedString) {
            copied = annotatedString
          }
        }
      val state = DashboardChatState { _, _, _, _, _ ->
        DashboardChatReply("The **hall** light is on.", error = true)
      }
      setContent {
        CompositionLocalProvider(LocalClipboardManager provides clipboard) {
          HomeChatPanel(agent, state, haCard = { _, _, _ -> })
        }
      }
      val asked = HOME_CHAT_STARTERS.first()
      onNodeWithText(asked).performClick()
      waitForIdle()
      for (said in listOf("The hall light is on.", asked)) {
        onNodeWithText(said).performTouchInput { longClick() }
        onNodeWithText("Copy").performClick()
        waitForIdle()
        assertEquals(said, copied?.text)
        onNodeWithText("Copy").assertDoesNotExist()
      }
    }
  }

  test("reset asks first then empties the chat") {
    runComposeUiTest {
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
  }

  test("locked controls say so and unlock from the header") {
    runComposeUiTest {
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
  }

  test("over a dashboard the prompts stay at hand") {
    runComposeUiTest {
      val asked = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, _, _ ->
        asked += text
        DashboardChatReply("Done")
      }
      val prompts = listOf("What's on here?", "How warm is it?")
      setContent {
        HomeChatPanel(agent, state, { _, _, _ -> }, prompts = prompts, overDashboard = true)
      }
      onNodeWithText("Can see this dashboard").assertExists()
      onNodeWithText(prompts[0]).performClick()
      waitForIdle()
      onNodeWithText(prompts[1]).performClick()
      waitForIdle()
      assertEquals(prompts, asked)
    }
  }

  test("prompts follow what is on screen") {
    fun entity(id: String, state: String, deviceClass: String? = null) =
      EntityState(
        id,
        state,
        JsonObject(deviceClass?.let { mapOf("device_class" to JsonPrimitive(it)) }.orEmpty()),
      )
    val screen =
      listOf(
        entity("light.hall", "on"),
        entity("binary_sensor.back", "off", "door"),
        entity("sensor.hall", "20", "temperature"),
      )
    val asks = listOf("What's on here?", "Is everything here closed?", "How warm is it?")
    assertEquals(listOf("Turn off the lights here") + asks, quickPrompts(screen, unlocked = true))
    // Locked, nothing is offered that the lock would refuse.
    assertEquals(asks + "Sum this up for me", quickPrompts(screen, unlocked = false))
    assertEquals(HOME_CHAT_STARTERS, quickPrompts(emptyList(), unlocked = true))
  }

  test("offline nothing is sent and the note says so") {
    runComposeUiTest {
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
  }

  test("choosing an agent asks only for what it lacks") {
    runComposeUiTest {
      val chosen = mutableListOf<AgentChoice>()
      val agents =
        listOf(
          AgentOption(
            agentId = "conversation.claude",
            name = "Claude",
            shortAnswers = true,
            stronger = "Claude Opus 5.6",
          ),
          AgentOption(agentId = "conversation.gpt", name = "GPT", control = true),
        )
      setContent {
        AgentSetupGuide(
          AgentSetupStep.Choose(agents),
          "http://ha.local",
          onOpen = {},
          onChoose = { chosen += it },
          onCheck = {},
        )
      }
      onNodeWithText("Use Claude").performClick()
      onNodeWithText("Allow longer answers").performClick()
      onNodeWithText("Use Claude Opus 5.6 for harder requests").performClick()
      onNodeWithText("Use Claude").performClick()
      onNodeWithText("GPT").performClick()
      onNodeWithText("Allow longer answers").assertDoesNotExist()
      onNodeWithText("Use GPT").performClick()
      assertEquals(
        listOf(
          AgentChoice("conversation.claude", control = true, longerAnswers = true, stronger = true),
          AgentChoice("conversation.claude", control = true, stronger = false),
          AgentChoice("conversation.gpt"),
        ),
        chosen,
      )
    }
  }

  test("advice is a button that opens its page or makes the change") {
    runComposeUiTest {
      val opened = mutableListOf<String>()
      val fixed = mutableListOf<String>()
      val longer =
        AgentAdvice("Replies are short.", label = "Allow longer answers", fix = "longer_answers")
      val automations =
        AgentAdvice(
          "Made there.",
          label = "Open Automations",
          path = "/config/automation/dashboard",
        )
      val replies =
        mutableListOf(
          DashboardChatReply("Cut off.", error = true, advice = longer),
          DashboardChatReply("I can't make automations.", advice = automations),
          DashboardChatReply("Not for you.", advice = AgentAdvice("Ask an administrator.")),
        )
      val state = DashboardChatState { _, _, _, _, _ -> replies.removeAt(0) }
      setContent {
        HomeChatPanel(
          agent.copy(advice = longer),
          state,
          haCard = { _, _, _ -> },
          prompts = listOf("Ask"),
          overDashboard = true,
          advice = AdviceHost(open = { opened += it }, fix = { fixed += it }),
        )
      }
      // Flagged before anything is said.
      onNodeWithText("Replies are short.").assertExists()
      onNodeWithText("Allow longer answers").performClick()
      waitForIdle()
      assertEquals(emptyList(), state.lines.toList())

      onNode(hasText("Ask") and hasClickAction()).performClick()
      onNodeWithText("Allow longer answers").performClick()
      onNodeWithText("That's set up. Ask me again.").assertExists()
      onNodeWithText("Allow longer answers").assertDoesNotExist()
      assertEquals(listOf("longer_answers", "longer_answers"), fixed)

      onNode(hasText("Ask") and hasClickAction()).performClick()
      onNodeWithText("Open Automations").performClick()
      assertEquals(listOf("/config/automation/dashboard"), opened)
      onNode(hasText("Ask") and hasClickAction()).performClick()
      onNodeWithText("Not for you.").assertExists()
    }
  }

  test("a provider opens its home assistant page") {
    runComposeUiTest {
      val opened = mutableListOf<String>()
      setContent {
        AgentSetupGuide(
          AgentSetupStep.AddProvider,
          "http://ha.local",
          onOpen = { opened += it },
          onChoose = {},
          onCheck = {},
        )
      }
      onNodeWithText("Step 2 of 3: AI provider").assertExists()
      onNodeWithText("Claude").performClick()
      onNode(hasText("Add Claude") and hasClickAction()).performClick()
      assertEquals(listOf(addIntegrationUrl("http://ha.local", "anthropic")), opened)
    }
  }
}

private val agent = DashboardAgent(enabled = true, name = "Claude", chat = true, assist = true)
