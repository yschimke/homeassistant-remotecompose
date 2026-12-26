@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.model.View
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation

/** The home chat beside the dashboards of a desktop window or a web page. */
@Suppress("DEPRECATION")
val HomeChatPaneTest by testSuite {
  test("one chat goes with the person from dashboard to dashboard") {
    runDesktopComposeUiTest(width = 1300, height = 900) {
      val turns = mutableListOf<HomeTurn>()
      val window = show {
        turns += it
        DashboardChatReply("Reply ${turns.size}", conversationId = "c1")
      }
      onNodeWithContentDescription("Ask Claude").performClick()
      onNodeWithText("Can see this dashboard").assertExists()
      type("What's on?")
      onNodeWithText("Reply 1").assertExists()

      window.over = ChatOver("climate", ChatScreen("Upstairs", listOf("climate.hall")))
      waitForIdle()
      type("And here?")
      onNodeWithText("Reply 1").assertExists()
      onNodeWithText("Reply 2").assertExists()
      assertEquals(listOf<String?>(null, "climate"), turns.map { it.over?.urlPath })
      assertEquals(listOf("climate.hall"), turns.last().over?.screen?.entityIds)
      assertEquals("c1", turns.last().conversationId)
      assertEquals(listOf("What's on?", "Reply 1"), turns.last().history.map { it.text })
      assertTrue(turns.none { it.spoken })
    }
  }

  test("escape closes it and a reply that lands then is marked") {
    runDesktopComposeUiTest(width = 1300, height = 900) {
      val reply = CompletableDeferred<DashboardChatReply>()
      show { reply.await() }
      val button = onNodeWithContentDescription("Ask Claude")
      button.performClick()
      onNodeWithText("Message").performTextInput("Is it warm?")
      onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
      waitForIdle()
      onNodeWithText("Thinking…").assertExists()
      onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
      waitForIdle()
      onNodeWithText("Is it warm?").assertDoesNotExist()
      button.assert(hasStateDescription("Closed"))
      reply.complete(DashboardChatReply("21 degrees."))
      waitForIdle()
      button.assert(hasStateDescription("New reply"))
      button.performClick()
      onNodeWithText("21 degrees.").assertExists()
      button.assert(hasStateDescription("Open"))
    }
  }

  test("escape stops talking before it closes the chat") {
    runDesktopComposeUiTest(width = 1300, height = 900) {
      val listens =
        object : SpeechEngine {
          override suspend fun listen(onPartial: (String) -> Unit): String? = awaitCancellation()

          override suspend fun speak(text: String) = Unit
        }
      show(listens) { DashboardChatReply("ok") }
      onNodeWithContentDescription("Ask Claude").performClick()
      onNodeWithContentDescription("Talk").performClick()
      waitForIdle()
      onNodeWithText("Listening…").assertExists()
      onRoot().performKeyInput { pressKey(Key.Escape) }
      waitForIdle()
      onNodeWithText("Listening…").assertDoesNotExist()
      onNode(hasSetTextAction()).assertExists()
      onRoot().performKeyInput { pressKey(Key.Escape) }
      waitForIdle()
      onNodeWithText("Can see this dashboard").assertDoesNotExist()
    }
  }

  test("a dashboard that is still loading has no view, not the last one's") {
    val shown = ShownView()
    val upstairs = View(title = "Upstairs")
    shown.show(null, upstairs)
    assertEquals(upstairs, shown.on(null))
    assertEquals(null, shown.on("garden"))
  }

  test("out of sight it stops listening") {
    runComposeUiTest {
      var visible by mutableStateOf(true)
      var voice: VoiceConversation? = null
      setContent {
        val scope = rememberCoroutineScope()
        voice =
          androidx.compose.runtime.remember {
            VoiceConversation(
              scope,
              object : SpeechEngine {
                override suspend fun listen(onPartial: (String) -> Unit): String? =
                  awaitCancellation()

                override suspend fun speak(text: String) = Unit
              },
            ) {
              null
            }
          }
        QuietWhileHidden(voice, visible)
      }
      voice!!.talk()
      waitForIdle()
      assertEquals(VoicePhase.Listening, voice!!.phase)
      visible = false
      waitForIdle()
      assertEquals(VoicePhase.Off, voice!!.phase)
    }
  }

  test("with no dashboard open it is about the home alone") {
    runDesktopComposeUiTest(width = 1300, height = 900) {
      val turns = mutableListOf<HomeTurn>()
      val window = show {
        turns += it
        DashboardChatReply("Yes")
      }
      window.over = null
      onNodeWithContentDescription("Ask Claude").performClick()
      onNodeWithText("Can see this dashboard").assertDoesNotExist()
      onNodeWithText(HOME_CHAT_STARTERS.first()).performClick()
      waitForIdle()
      assertEquals(null, turns.single().over)
    }
  }

  test("enter sends and shift enter starts a line") {
    runComposeUiTest {
      val said = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, _, _ ->
        said += text
        DashboardChatReply("ok")
      }
      setContent { HomeChatPanel(agent, state, { _, _, _ -> }) }
      val box = onNode(hasSetTextAction())
      box.performTextInput("one")
      box.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
      assertEquals(emptyList(), said)
      box.performTextInput("two")
      box.performKeyInput { pressKey(Key.Enter) }
      waitForIdle()
      assertEquals(listOf("one\ntwo"), said)
      assertEquals("", state.typed)
    }
  }

  test("a failure can be tried again in its place") {
    runComposeUiTest {
      var works = false
      val state = DashboardChatState { _, _, _, _, _ ->
        if (works) DashboardChatReply("Two lights are on.") else error("no route")
      }
      setContent { HomeChatPanel(agent, state, { _, _, _ -> }) }
      onNodeWithText(HOME_CHAT_STARTERS.first()).performClick()
      waitForIdle()
      works = true
      onNodeWithText("Try again").performClick()
      waitForIdle()
      onNodeWithText("Try again").assertDoesNotExist()
      assertEquals(
        listOf(HOME_CHAT_STARTERS.first(), "Two lights are on."),
        state.lines.map { it.text },
      )
    }
  }

  test("talking shows the words and typing instead takes the cursor") {
    runComposeUiTest {
      val state = DashboardChatState { _, _, _, _, _ -> DashboardChatReply("ok") }
      setContent {
        val scope = rememberCoroutineScope()
        val voice =
          androidx.compose.runtime.remember {
            VoiceConversation(
              scope,
              object : SpeechEngine {
                override suspend fun listen(onPartial: (String) -> Unit): String? {
                  onPartial("turn off the")
                  awaitCancellation()
                }

                override suspend fun speak(text: String) = Unit
              },
            ) {
              null
            }
          }
        HomeChatPanel(agent, state, { _, _, _ -> }, voice = voice)
      }
      onNodeWithContentDescription("Talk").performClick()
      onNodeWithText("Listening…").assertExists()
      onNodeWithText("turn off the").assertExists()
      onNodeWithContentDescription("Type instead").performClick()
      waitForIdle()
      onNodeWithText("Listening…").assertDoesNotExist()
      onNode(hasSetTextAction()).assertIsFocused()
    }
  }

  test("a voice that needs setting up links to where") {
    runComposeUiTest {
      val opened = mutableListOf<String>()
      val state = DashboardChatState { _, _, _, _, _ -> DashboardChatReply("ok") }
      setContent {
        val scope = rememberCoroutineScope()
        val voice =
          androidx.compose.runtime.remember {
            VoiceConversation(
              scope,
              object : SpeechEngine {
                override suspend fun listen(onPartial: (String) -> Unit): String? =
                  throw SpeechUnavailable("Choose an engine.", "/config/voice")

                override suspend fun speak(text: String) = Unit
              },
            ) {
              null
            }
          }
        HomeChatPanel(agent, state, { _, _, _ -> }, voice = voice, onOpenSettings = opened::add)
      }
      onNodeWithContentDescription("Talk").performClick()
      onNodeWithText("Choose an engine.").assertExists()
      onNodeWithText("Open voice settings").performClick()
      assertEquals(listOf("/config/voice"), opened)
    }
  }

  test("a long wait says it is still working") {
    assertEquals("Thinking…", workingText(3))
    assertEquals("Still working on it…", workingText(12))
    assertTrue("reply will be here" in workingText(45))
    assertEquals("Still working on it…", workingText(45, short = true))
  }
}

private val agent =
  DashboardAgent(enabled = true, name = "Claude", chat = true, assist = true, homeChat = true)

/** What the window shows behind the chat. */
private class Window {
  var over by mutableStateOf<ChatOver?>(ChatOver(null, ChatScreen("Home", listOf("light.hall"))))
}

private fun ComposeUiTest.show(
  speech: SpeechEngine? = null,
  assist: suspend (HomeTurn) -> DashboardChatReply,
): Window {
  val window = Window()
  setContent {
    val scope = rememberCoroutineScope()
    val chat =
      androidx.compose.runtime.remember {
        WindowHomeChat(scope, mutableStateOf(false), mutableStateOf(""), assist).also {
          it.over = { window.over }
        }
      }
    val voice =
      androidx.compose.runtime.remember {
        speech?.let { VoiceConversation(scope, it, chat::say) }
      }
    Column {
      AskAgentButton(agent, chat)
      DashboardWithChat(
        chat.state,
        docked = true,
        content = { modifier -> Box(modifier.testTag("dashboard")) { Text("Lights") } },
      ) { modifier, docked, _ ->
        HomeChatPane(
          agent,
          chat,
          { _, _, _ -> },
          modifier,
          docked,
          onDockedChange = null,
          prompts = window.over?.let { listOf("What's on here?") },
          connected = true,
          voice = voice,
          advice = null,
          onOpenDraft = {},
          onOpenSettings = {},
        )
      }
    }
  }
  return window
}

private fun ComposeUiTest.type(text: String) {
  onNodeWithText("Message").performTextInput(text)
  onNodeWithContentDescription("Send").performClick()
  waitForIdle()
}
