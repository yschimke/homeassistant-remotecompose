@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.client.dashboard.DashboardChatStep
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.StartedAgentEdit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

val ChatDraftTest by testSuite {
  test("a card is new applied replaced or discarded as its session is") {
    val card = ChatDraftCard("s1", "d1", afterLine = 2)
    assertEquals(ChatDraftStatus.New, chatDraftStatus(card, session("d1")))
    assertEquals(ChatDraftStatus.New, chatDraftStatus(card, null))
    assertEquals(
      ChatDraftStatus.Applied,
      chatDraftStatus(
        card,
        session("d1")
          .copy(status = AgentEditSession.APPLIED, applied = AgentEditSession.Applied("d1")),
      ),
    )
    assertEquals(ChatDraftStatus.Replaced, chatDraftStatus(card, session("d1", "d2")))
    assertEquals(
      ChatDraftStatus.Discarded,
      chatDraftStatus(card, session("d1").copy(status = AgentEditSession.DISCARDED)),
    )
    // Undone: the session is open again, and its newest draft waits once more.
    assertEquals(
      ChatDraftStatus.New,
      chatDraftStatus(card, session("d1").copy(status = AgentEditSession.OPEN, applied = null)),
    )
  }

  test("apply reports the draft on screen as seen then applies that draft") {
    // A newer draft arrived meanwhile: the one on screen is still the one applied.
    val edits = Edits(session("d1", "d2"))
    applySeenDraft(edits, "s1", "d1")
    assertEquals(listOf("seen:s1:d1", "apply:s1:d1"), edits.calls)
  }

  test("a seen an older integration refuses still applies") {
    val edits =
      object : AgentEdits by Edits(session("d1")) {
        val calls = mutableListOf<String>()

        override suspend fun seen(sessionId: String, draftId: String) =
          throw IllegalStateException("unknown_command")

        override suspend fun apply(sessionId: String, draftId: String): AgentEditSession {
          calls += "apply:$draftId"
          return session("d1")
        }
      }
    applySeenDraft(edits, "s1", "d1")
    assertEquals(listOf("apply:d1"), edits.calls)
  }

  test("a draft shows in the thread and applies there then undoes") {
    runComposeUiTest {
      val edits = Edits(session("d1"))
      val applied = mutableListOf<Unit>()
      val state = chat(edits, applied)
      // Already current when it arrives with the reply: the draft's summary, steps, three actions.
      onNodeWithText("Read the dashboard").assertExists()
      onNodeWithText("Drafted a change").assertExists()
      onNodeWithText("Draft · Kitchen").assertExists()
      onNodeWithText("Apply").assertExists()
      onNodeWithText("Ask for changes").assertExists()
      onNodeWithText("Discard").assertExists()
      onNodeWithText("Apply it").assertExists()
      onNodeWithText("Make it smaller").assertExists()
      onNodeWithContentDescription("Preview of Kitchen").assertExists()

      onNodeWithText("Apply").performClick()
      waitUntil { onAllNodesWithText("Applied").fetchSemanticsNodes().isNotEmpty() }
      assertEquals(
        listOf("seen:s1:d1", "apply:s1:d1"),
        edits.calls.filter { "d1" in it }.takeLast(2),
      )
      assertEquals(1, applied.size)
      onNodeWithText("Apply").assertDoesNotExist()
      onAllNodesWithText("Undo").onFirst().performClick()
      waitUntil { edits.calls.contains("undo:s1") }
      waitUntil { onAllNodesWithText("Apply").fetchSemanticsNodes().isNotEmpty() }
      assertEquals(1, state.draftCards.size)
    }
  }

  test("while writes are withheld only the replies that dont write are suggested") {
    runComposeUiTest {
      val edits = Edits(session("d1"))
      chat(edits, mutableListOf(), writeBlockedReason = "Controls are locked.")
      onNodeWithText("Make it smaller").assertExists()
      onNodeWithText("Apply it").assertDoesNotExist()
      onNodeWithText("Apply").assertIsNotEnabled()
      // Applied elsewhere: still no Undo to suggest.
      edits.current.value =
        session("d1")
          .copy(status = AgentEditSession.APPLIED, applied = AgentEditSession.Applied("d1"))
      waitUntil { onAllNodesWithText("Applied").fetchSemanticsNodes().isNotEmpty() }
      onNodeWithText("Undo").assertIsNotEnabled()
      assertEquals(1, onAllNodesWithText("Undo").fetchSemanticsNodes().size)
      assertTrue(edits.calls.none { it.startsWith("apply") || it.startsWith("undo") })
    }
  }

  test("an apply by the agent redraws the dashboard once and an own apply once") {
    runComposeUiTest {
      val edits = Edits(session("d1"))
      val applied = mutableListOf<Unit>()
      chat(edits, applied)
      // The agent's apply_draft, seen through the watch.
      edits.current.value =
        session("d1")
          .copy(status = AgentEditSession.APPLIED, applied = AgentEditSession.Applied("d1"))
      waitUntil { applied.size == 1 }
      // Undone on another device: the dashboard changes back.
      edits.current.value = session("d1")
      waitUntil { applied.size == 2 }
      // This chat's own Apply: counted once, not again when the watch echoes it.
      onNodeWithText("Apply").performClick()
      waitUntil { onAllNodesWithText("Applied").fetchSemanticsNodes().isNotEmpty() }
      waitForIdle()
      assertEquals(3, applied.size)
    }
  }

  test("a draft the watch brings mid turn follows that turns reply and keeps its suggestions") {
    runComposeUiTest {
      val edits = Edits(session("d1"))
      val reply = kotlinx.coroutines.CompletableDeferred<DashboardChatReply>()
      var turns = 0
      val state = DashboardChatState { _, _, _, _, _ ->
        if (++turns == 1) DashboardChatReply("First.", sessionId = "s1", drafted = true)
        else reply.await()
      }
      setContent {
        DashboardChat(
          DashboardAgent(enabled = true, name = "Ollama", chat = true),
          state,
          screen = { ChatScreen() },
          onDraft = {},
          drafts = ChatDraftHost(edits, renderCard = { _, _ -> }),
        )
      }
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Message").performTextInput("Make it bigger")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { state.draftCards.size == 1 && !state.busy }
      // Ask for changes: the new draft arrives through the watch before the agent's reply does.
      onNodeWithText("Message").performTextInput("Now blue")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { state.busy }
      edits.current.value = session("d1", "d2")
      waitUntil { state.draftCards.size == 2 }
      reply.complete(DashboardChatReply("Made it blue.", sessionId = "s1", drafted = true))
      waitUntil { !state.busy }
      assertEquals(state.lines.size, state.draftCards.last().afterLine)
      val thread = chatThread(state, showSuggestions = true)
      assertTrue(thread.last() is ChatThreadItem.Suggestions)
      assertTrue(
        thread[thread.size - 3].let {
          it is ChatThreadItem.Line && it.line.text == "Made it blue."
        },
      )
      waitUntil { onAllNodesWithText("Make it smaller").fetchSemanticsNodes().isNotEmpty() }
    }
  }

  test("a new chat starts without the last chats draft cards") {
    val state = DashboardChatState { _, _, _, _, _ -> DashboardChatReply("") }
    state.sessionChanged(session("d1"))
    assertEquals(1, state.draftCards.size)
    state.startNew()
    assertTrue(state.draftCards.isEmpty())
    assertTrue(state.sessions.isEmpty())
  }

  test("a newer draft replaces the card and discard ends the session") {
    runComposeUiTest {
      val edits = Edits(session("d1"))
      val state = chat(edits, mutableListOf())
      edits.current.value = session("d1", "d2")
      waitUntil {
        onAllNodesWithText("Replaced by a newer draft").fetchSemanticsNodes().isNotEmpty()
      }
      assertEquals(listOf("d1", "d2"), state.draftCards.map { it.draftId })
      onNodeWithText("Discard").performClick()
      waitUntil { onAllNodesWithText("Discarded").fetchSemanticsNodes().isNotEmpty() }
      assertTrue("discard:s1" in edits.calls)
      assertEquals(null, state.sessionId)
    }
  }

  test("continue in claude names the session and carries no token") {
    val owner = "owner-capability-SECRET"
    val session =
      AgentEditSession(
        id = "s42",
        urlPath = "kitchen-dash",
        request = "Add a fan card",
        cloud = AgentEditSession.CloudLink("https://design.example", owner),
      )
    val prompt = continueInClaudePrompt(session.urlPath, session.id, "Add a fan & a 50% dimmer")
    val url = ClaudeHandOff.url(prompt)
    assertTrue(url.startsWith("claude://code/new?q="))
    val q = url.substringAfter("?q=")
    assertFalse(q.any { it == ' ' || it == '&' || it == '"' || it == '\n' || it == '?' })
    assertEquals(prompt, java.net.URLDecoder.decode(q, "UTF-8"))
    for (part in
      listOf(
        "kitchen-dash",
        "s42",
        "get_edit_session",
        "get_card_guide",
        "submit_draft",
        "Add a fan",
        "don't run actions",
      )) {
      assertTrue(part in prompt, part)
    }
    for (secret in listOf(owner, "SECRET", "token", "Bearer", "design.example")) {
      assertFalse(secret in url, secret)
      assertFalse(secret in prompt, secret)
    }
    assertEquals(
      "https://claude.ai/code/new?q=a%20b",
      ClaudeHandOff.url("a b", ClaudeHandOff.WEB_URL),
    )
  }

  test("a hand off with nothing asked asks first and never controls devices") {
    val prompt = continueInClaudePrompt("dashboard-security", sessionId = null, request = "  ")
    for (part in
      listOf(
        "\"dashboard-security\"",
        "get_dashboard",
        "get_card_guide",
        "submit_draft",
        "tell me to connect Home Assistant",
        "don't run actions or change any device's state",
        "Ask me what to change before drafting.",
      )) {
      assertTrue(part in prompt, part)
    }
    assertFalse("get_edit_session" in prompt)
    assertFalse("What I want" in prompt)
    assertTrue("https://claude.ai/customize/connectors" in prompt)
  }

  test("the connector address is added only for an internet address") {
    val prompt = continueInClaudePrompt(null, null, "Add a fan")
    assertEquals(
      "$prompt\n\nMy Home Assistant's Terrazzo MCP address: https://home.example/api/terrazzo/mcp",
      withConnectorAddress(prompt, "https://home.example/"),
    )
    assertEquals(prompt, withConnectorAddress(prompt, "http://192.168.1.5:8123"))
    assertEquals(prompt, withConnectorAddress(prompt, null))
  }

  test("the agents markdown is styled") {
    val text =
      chatMarkdown(
        "Done: **bigger** `tile` card, see [docs](https://example.com/x).\n- one\n* two\n3. three",
        Color.Blue,
        Color.Gray,
      )
    assertEquals(
      "Done: bigger tile card, see docs.\n• one\n• two\n3. three",
      text.text,
    )
    val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
    assertEquals("bigger", text.text.substring(bold.start, bold.end))
    val code = text.spanStyles.single { it.item.fontFamily == FontFamily.Monospace }
    assertEquals("tile", text.text.substring(code.start, code.end))
    val link = text.getLinkAnnotations(0, text.length).single()
    assertEquals("https://example.com/x", (link.item as LinkAnnotation.Url).url)
    assertEquals("docs", text.text.substring(link.start, link.end))
    // Unclosed markers and non-web links stay as written.
    assertEquals(
      "a ** b [x](javascript:y)",
      chatMarkdown("a ** b [x](javascript:y)", Color.Blue, Color.Gray).text,
    )
    val bare = chatMarkdown("Open https://my.home/x.", Color.Blue, Color.Gray)
    assertEquals(
      "https://my.home/x",
      (bare.getLinkAnnotations(0, bare.length).single().item as LinkAnnotation.Url).url,
    )
  }
}

/** Home Assistant's edit sessions, held in memory; [calls] in the order they came. */
private class Edits(session: AgentEditSession) : AgentEdits {
  val current = MutableStateFlow<AgentEditSession?>(session)
  val calls = mutableListOf<String>()

  override suspend fun start(urlPath: String?, request: String, scope: EditScope?) = error("unused")

  override suspend fun open(urlPath: String?) = listOfNotNull(current.value)

  override suspend fun get(sessionId: String) = current.value!!

  override suspend fun resume(sessionId: String) = StartedAgentEdit(current.value!!, "")

  override fun watch(sessionId: String): Flow<AgentEditSession> = current.filterNotNull()

  override suspend fun note(sessionId: String, text: String, target: String?) = current.value!!

  override suspend fun discard(sessionId: String): AgentEditSession {
    calls += "discard:$sessionId"
    return current.value!!.copy(status = AgentEditSession.DISCARDED).also { current.value = it }
  }

  override suspend fun apply(sessionId: String, draftId: String): AgentEditSession {
    calls += "apply:$sessionId:$draftId"
    return current.value!!
      .copy(status = AgentEditSession.APPLIED, applied = AgentEditSession.Applied(draftId))
      .also { current.value = it }
  }

  override suspend fun undo(sessionId: String): AgentEditSession {
    calls += "undo:$sessionId"
    return current.value!!.copy(status = AgentEditSession.OPEN, applied = null).also {
      current.value = it
    }
  }

  override suspend fun seen(sessionId: String, draftId: String) {
    calls += "seen:$sessionId:$draftId"
  }
}

private fun config(heading: String, entity: String): JsonObject =
  Json.parseToJsonElement(
      """{"views":[{"title":"Home","sections":[{"cards":[
          {"type":"heading","heading":"$heading"},{"type":"tile","entity":"$entity"}]}]}]}""",
    )
    .jsonObject

private val baseline = config("Kitchen", "light.kitchen")

private fun session(vararg drafts: String) =
  AgentEditSession(
    id = "s1",
    urlPath = "home",
    request = "Make the kitchen nicer",
    baseline = baseline,
    drafts =
      drafts.map {
        AgentEditSession.Draft(it, summary = "Draft $it", config = config("Kitchen", "light.$it"))
      },
  )

private fun ComposeUiTest.chat(
  edits: Edits,
  applied: MutableList<Unit>,
  writeBlockedReason: String? = null,
): DashboardChatState {
  val state = DashboardChatState { _, _, _, _, _ ->
    DashboardChatReply(
      "I made **the kitchen** bigger.",
      conversationId = "c1",
      sessionId = "s1",
      drafted = true,
      steps = listOf(DashboardChatStep("get_dashboard"), DashboardChatStep("submit_draft")),
    )
  }
  setContent {
    DashboardChat(
      DashboardAgent(enabled = true, name = "Ollama", chat = true),
      state,
      screen = { ChatScreen() },
      onDraft = {},
      drafts =
        ChatDraftHost(
          edits,
          renderCard = { _, card -> Text("card:${card.raw["entity"]}") },
          writeBlockedReason = writeBlockedReason,
          onApplied = { applied += Unit },
        ),
    )
  }
  onNodeWithText("Ask Ollama").performClick()
  onNodeWithText("Message").performTextInput("Make it bigger")
  onNodeWithContentDescription("Send").performClick()
  waitUntil { onAllNodesWithText("Draft d1").fetchSemanticsNodes().isNotEmpty() }
  return state
}
