@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.StartedAgentEdit
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.Section
import ee.schimke.ha.model.View
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val DashboardChatTest by testSuite {
  test("the views entities are named once in screen order when home assistant has them") {
    assertEquals(listOf("light.kitchen", "sensor.temp"), viewEntityIds(view, snapshot))
    assertEquals(
      ChatScreen("Kitchen", listOf("light.kitchen", "sensor.temp")),
      ChatScreen.of(view, snapshot),
    )
    assertEquals(ChatScreen(), ChatScreen.of(null, snapshot))
  }

  test("a turn carries the conversation and the drafts session on") {
    runComposeUiTest {
      val asked = mutableListOf<List<Any?>>()
      val drafts = mutableListOf<String>()
      val state = DashboardChatState { text, viewTitle, entityIds, conversationId, sessionId ->
        asked += listOf(text, viewTitle, entityIds, conversationId, sessionId)
        if (asked.size == 1) DashboardChatReply("Turned it off.", conversationId = "c1")
        else DashboardChatReply("Drafted.", conversationId = "c1", sessionId = "s1", drafted = true)
      }
      val agent = DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true)
      setContent {
        DashboardChat(
          agent,
          state,
          screen = { ChatScreen.of(view, snapshot) },
          onDraft = { drafts += it },
        )
      }
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Ask Ollama to switch what you see here, or to change this dashboard.")
        .assertExists()
      onNodeWithText("Message").performTextInput("Turn the light off")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { onAllNodesWithText("Turned it off.").fetchSemanticsNodes().isNotEmpty() }
      assertEquals(
        listOf("Turn the light off", "Kitchen", listOf("light.kitchen", "sensor.temp"), null, null),
        asked.single(),
      )
      onNodeWithText("Message").performTextInput("Make it bigger")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { drafts.isNotEmpty() }
      assertEquals("c1", asked[1][3])
      assertEquals(listOf("s1"), drafts)
      assertEquals("s1", state.sessionId)
      onNodeWithText("Drafted.").assertExists()
    }
  }

  test("a failure is said in the chat") {
    runComposeUiTest {
      val state = DashboardChatState { _, _, _, _, _ -> error("offline") }
      setContent {
        DashboardChat(
          DashboardAgent(enabled = true, chat = true, assist = false),
          state,
          screen = { ChatScreen() },
          onDraft = {},
        )
      }
      onNodeWithText("Ask Your agent").performClick()
      onNodeWithText("turn on Assist", substring = true).assertExists()
      onNodeWithText("Message").performTextInput("Hi")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { state.lines.size == 2 }
      assertTrue(state.lines.last().error)
      onNodeWithText("Couldn't reach Home Assistant: offline").assertExists()
    }
  }

  test("cards the agent shows are drawn under its words and a button answers it") {
    runComposeUiTest {
      // What `terrazzo/assist` answers after show_controls, plus a button of the agent's own.
      val surface =
        Json.parseToJsonElement(
            """
          {"surfaceId": "controls-1", "messages": [
            {"createSurface": {"surfaceId": "controls-1"}},
            {"updateComponents": {"surfaceId": "controls-1", "components": [
              {"id": "root", "component": "Column", "children": ["title", "card0", "more"]},
              {"id": "title", "component": "Text", "text": "Heating", "variant": "h5"},
              {"id": "card0", "component": "HaCard",
               "card": {"type": "thermostat", "entity": "climate.hall"}, "slots": ["climate.hall"]},
              {"id": "more", "component": "Button", "label": "Warmer",
               "action": {"event": {"name": "warmer", "context": {"by": 1}}}},
              {"id": "stray", "component": "Unknown"}]}}]}
          """,
          )
          .jsonObject
      val asked = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, _, _ ->
        asked += text
        if (asked.size == 1) DashboardChatReply("It's heating.", ui = listOf(surface))
        else DashboardChatReply("Up a degree.")
      }
      val drawn = mutableListOf<Pair<JsonObject, List<String>>>()
      setContent {
        DashboardChat(
          DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true),
          state,
          screen = { ChatScreen() },
          onDraft = {},
          haCard = { card, slots, modifier ->
            drawn += card to slots
            PlainChatCard(card, slots, modifier)
          },
        )
      }
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Message").performTextInput("Is the hall warm?")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { onAllNodesWithText("Heating").fetchSemanticsNodes().isNotEmpty() }
      onNodeWithText("It's heating.").assertExists()
      onNodeWithContentDescription("thermostat card for climate.hall").assertExists()
      val (card, slots) = drawn.last()
      assertEquals("climate.hall", card["entity"]!!.jsonPrimitive.content)
      assertEquals(listOf("climate.hall"), slots)
      onNodeWithText("Warmer").performClick()
      waitUntil { asked.size == 2 }
      // A tap reaches the agent as the person's words: the button's label, with its context.
      assertEquals("Warmer (by: 1)", asked[1])
    }
  }

  test("a basic catalog form answers with what the person picked") {
    runComposeUiTest {
      // What show_ui answers (home-assistant/test/chat_basic_ui_test.py): a choice and a button.
      val surface =
        Json.parseToJsonElement(
            """
          {"surfaceId": "ui-1", "messages": [
            {"createSurface": {"surfaceId": "ui-1",
              "catalogId": "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
            {"updateComponents": {"surfaceId": "ui-1", "components": [
              {"id": "root", "component": "Column", "children": ["q", "rooms", "guests", "go"]},
              {"id": "q", "component": "Text", "text": "Which room?", "variant": "h5"},
              {"id": "rooms", "component": "ChoicePicker", "value": {"path": "/room"},
               "options": [{"label": "Kitchen", "value": "kitchen"}, {"label": "Hall", "value": "hall"}]},
              {"id": "guests", "component": "TextField", "label": "Guests", "variant": "number",
               "value": {"path": "/guests"}},
              {"id": "go_label", "component": "Text", "text": "Show it"},
              {"id": "go", "component": "Button", "child": "go_label",
               "checks": [{"condition": {"call": "required", "args": {"value": {"path": "/room"}}},
                           "message": "Pick a room"}],
               "action": {"event": {"name": "pick",
                 "context": {"room": {"path": "/room"}, "guests": {"path": "/guests"}}}}}]}},
            {"updateDataModel": {"surfaceId": "ui-1", "path": "/", "value": {"room": [], "guests": ""}}}]}
          """,
          )
          .jsonObject
      val asked = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, _, _ ->
        asked += text
        if (asked.size == 1) DashboardChatReply("Pick one.", ui = listOf(surface))
        else DashboardChatReply("Here's the hall.")
      }
      setContent {
        DashboardChat(
          DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true),
          state,
          screen = { ChatScreen() },
          onDraft = {},
        )
      }
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Message").performTextInput("Show me a room")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { onAllNodesWithText("Which room?").fetchSemanticsNodes().isNotEmpty() }
      // Its check fails until a room is picked: the button can't send an empty answer.
      onNodeWithText("Show it").assertIsNotEnabled()
      onNodeWithText("Hall").performClick()
      onNodeWithText("Guests").performTextInput("2")
      onNodeWithText("Show it").assertIsEnabled().performClick()
      waitUntil { asked.size == 2 }
      // The form's values reach the agent in the person's message, not as a service call.
      assertEquals("Show it (room: hall, guests: 2)", asked[1])
    }
  }

  test("a form keeps what the person picked when the chat is shown again") {
    runComposeUiTest {
      // What show_ui answers (home-assistant/test/chat_basic_ui_test.py): a choice and a button.
      val surface =
        Json.parseToJsonElement(
            """
          {"surfaceId": "ui-1", "messages": [
            {"createSurface": {"surfaceId": "ui-1",
              "catalogId": "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
            {"updateComponents": {"surfaceId": "ui-1", "components": [
              {"id": "root", "component": "Column", "children": ["q", "rooms", "guests", "go"]},
              {"id": "q", "component": "Text", "text": "Which room?", "variant": "h5"},
              {"id": "rooms", "component": "ChoicePicker", "value": {"path": "/room"},
               "options": [{"label": "Kitchen", "value": "kitchen"}, {"label": "Hall", "value": "hall"}]},
              {"id": "guests", "component": "TextField", "label": "Guests", "variant": "number",
               "value": {"path": "/guests"}},
              {"id": "go_label", "component": "Text", "text": "Show it"},
              {"id": "go", "component": "Button", "child": "go_label",
               "checks": [{"condition": {"call": "required", "args": {"value": {"path": "/room"}}},
                           "message": "Pick a room"}],
               "action": {"event": {"name": "pick",
                 "context": {"room": {"path": "/room"}, "guests": {"path": "/guests"}}}}}]}},
            {"updateDataModel": {"surfaceId": "ui-1", "path": "/", "value": {"room": [], "guests": ""}}}]}
          """,
          )
          .jsonObject
      val asked = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, _, _ ->
        asked += text
        if (asked.size == 1) DashboardChatReply("Pick one.", ui = listOf(surface))
        else DashboardChatReply("Here's the hall.")
      }
      var shown by mutableStateOf(true)
      setContent {
        if (shown)
          DashboardChat(
            DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true),
            state,
            screen = { ChatScreen() },
            onDraft = {},
          )
      }
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Message").performTextInput("Show me a room")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { onAllNodesWithText("Which room?").fetchSemanticsNodes().isNotEmpty() }
      onNodeWithText("Hall").performClick()
      // The chat leaves the screen and comes back: the form still holds the room they picked.
      shown = false
      waitForIdle()
      shown = true
      waitForIdle()
      if (onAllNodesWithText("Which room?").fetchSemanticsNodes().isEmpty())
        onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Show it").assertIsEnabled().performClick()
      waitUntil { asked.size == 2 }
      assertEquals("Show it (room: hall)", asked[1])
    }
  }

  test("a modals button trigger opens the dialog and sends nothing") {
    runComposeUiTest {
      val surface =
        Json.parseToJsonElement(
            """
          {"surfaceId": "ui-2", "messages": [
            {"createSurface": {"surfaceId": "ui-2",
              "catalogId": "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
            {"updateComponents": {"surfaceId": "ui-2", "components": [
              {"id": "root", "component": "Modal", "trigger": "more", "content": "details"},
              {"id": "more_label", "component": "Text", "text": "More"},
              {"id": "more", "component": "Button", "child": "more_label",
               "action": {"event": {"name": "more"}}},
              {"id": "details", "component": "Text", "text": "Filter due in May"}]}}]}
          """,
          )
          .jsonObject
      val asked = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, _, _ ->
        asked += text
        DashboardChatReply("Here.", ui = listOf(surface))
      }
      setContent {
        DashboardChat(
          DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true),
          state,
          screen = { ChatScreen() },
          onDraft = {},
        )
      }
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithText("Message").performTextInput("Tell me more")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { onAllNodesWithText("More").fetchSemanticsNodes().isNotEmpty() }
      onNodeWithText("More").performClick()
      // The tap opens the dialog: the trigger's own event isn't sent as a message.
      onNodeWithText("Filter due in May").assertExists()
      assertEquals(listOf("Tell me more"), asked)
    }
  }

  test("earlier chats are in the chats menu") {
    runComposeUiTest {
      var sessionsOpened = false
      setContent {
        DashboardChat(
          DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true),
          DashboardChatState { _, _, _, _, _ -> error("unused") },
          screen = { ChatScreen() },
          onDraft = {},
          onOpenSessions = { sessionsOpened = true },
        )
      }
      onNodeWithText("Earlier chats").assertDoesNotExist()
      onNodeWithText("Ask Ollama").performClick()
      onNodeWithContentDescription("More chat options").performClick()
      onNodeWithText("Earlier chats").performClick()
      assertTrue(sessionsOpened)
    }
  }

  test("no session that needs the person asks afresh") {
    assertNull(chatResumeFor(emptyList()))
    // Started but untouched, building another dashboard, or closed: nothing to pick back up.
    assertNull(
      chatResumeFor(
        listOf(
          session("idle"),
          session("new", agentListening = true, scope = EditScope.newDashboard("Garage")),
          session("gone", notes = listOf(AgentEditSession.Note("hi")), status = "discarded"),
        ),
      ),
    )
  }

  test("a session in use is resumed") {
    assertEquals(
      ChatResume.Resume("s1"),
      chatResumeFor(listOf(session("idle"), session("s1", agentListening = true))),
    )
    assertEquals(
      ChatResume.Resume("s2"),
      chatResumeFor(listOf(session("s2", notes = listOf(AgentEditSession.Note("bigger"))))),
    )
  }

  test("a submitted draft is reviewed and the newest session wins") {
    val draft = AgentEditSession.Draft("d1", summary = "Cameras first")
    // Newest first: the newest session that needs the person decides the button.
    assertEquals(
      ChatResume.ReviewDraft("s3", "d1"),
      chatResumeFor(
        listOf(session("s3", drafts = listOf(draft)), session("s1", agentListening = true)),
      ),
    )
    assertEquals(
      ChatResume.Resume("s1"),
      chatResumeFor(
        listOf(session("s1", agentListening = true), session("s3", drafts = listOf(draft))),
      ),
    )
  }

  test("the button follows the dashboards live sessions") {
    runComposeUiTest {
      val edits = Sessions()
      val resumed = mutableListOf<ChatResume>()
      setContent {
        DashboardChat(
          agent,
          DashboardChatState { _, _, _, _, _ -> error("unused") },
          screen = { ChatScreen() },
          onDraft = {},
          resume = rememberChatResume(edits, "security", pollMillis = 50),
          onResume = { resumed += it },
        )
      }
      onNodeWithText("Ask Ollama").assertExists()

      // An agent joins a session on this dashboard: the button picks it back up.
      edits.open = listOf(session("s1", agentListening = true))
      waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText("Resume").fetchSemanticsNodes().isNotEmpty()
      }
      onNodeWithText("Ask Ollama").assertDoesNotExist()

      // It submits a draft: the button opens it for review.
      edits.open = listOf(session("s1", drafts = listOf(AgentEditSession.Draft("d1"))))
      waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText("Review draft").fetchSemanticsNodes().isNotEmpty()
      }
      onNodeWithText("Review draft").performClick()
      assertEquals(listOf<ChatResume>(ChatResume.ReviewDraft("s1", "d1")), resumed)

      // Applied or discarded elsewhere: back to asking afresh.
      edits.open = emptyList()
      waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText("Ask Ollama").fetchSemanticsNodes().isNotEmpty()
      }
    }
  }

  test("beside resume a new chat and earlier chats stay reachable") {
    runComposeUiTest {
      var sessionsOpened = false
      setContent {
        DashboardChat(
          agent,
          DashboardChatState { _, _, _, _, _ -> error("unused") },
          screen = { ChatScreen() },
          onDraft = {},
          onOpenSessions = { sessionsOpened = true },
          resume = ChatResume.Resume("s1"),
        )
      }
      onNodeWithText("Resume").assertExists()
      onNodeWithContentDescription("New chat with Ollama").performClick()
      onNodeWithText("Message").assertExists()
      onNodeWithContentDescription("More chat options").performClick()
      onNodeWithText("Earlier chats").performClick()
      assertTrue(sessionsOpened)
    }
  }

  test("switching dashboard or losing home assistant falls back to ask") {
    runComposeUiTest {
      val edits = Sessions()
      edits.open = listOf(session("s1", agentListening = true))
      var urlPath by mutableStateOf<String?>("security")
      setContent {
        DashboardChat(
          agent,
          DashboardChatState { _, _, _, _, _ -> error("unused") },
          screen = { ChatScreen() },
          onDraft = {},
          resume = rememberChatResume(edits, urlPath, pollMillis = 50),
        )
      }
      waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText("Resume").fetchSemanticsNodes().isNotEmpty()
      }
      // Another dashboard, with no sessions: its button asks afresh at once.
      edits.failing = true
      urlPath = "garage"
      waitForIdle()
      onNodeWithText("Resume").assertDoesNotExist()
      onNodeWithText("Ask Ollama").assertExists()
      // Back on the first while Home Assistant can't be asked: nothing stale is offered.
      urlPath = "security"
      waitForIdle()
      onNodeWithText("Ask Ollama").assertExists()
      edits.failing = false
      waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText("Resume").fetchSemanticsNodes().isNotEmpty()
      }
      edits.failing = true
      waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithText("Ask Ollama").fetchSemanticsNodes().isNotEmpty()
      }
    }
  }

  test("a draft after new chat goes to a new session") {
    runComposeUiTest {
      val asked = mutableListOf<List<Any?>>()
      val drafts = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, conversationId, sessionId ->
        asked += listOf(text, conversationId, sessionId)
        DashboardChatReply("Drafted.", conversationId = "c2", sessionId = "s2", drafted = true)
      }
      // The old chat: its conversation, and the session drawn in place on the dashboard.
      state.lines +=
        ee.schimke.ha.client.dashboard.DashboardChatLine(fromPerson = true, text = "old")
      state.showSession("s1")
      setContent {
        DashboardChat(
          agent,
          state,
          screen = { ChatScreen() },
          onDraft = { drafts += it },
          resume = ChatResume.ReviewDraft("s1", "d1"),
        )
      }
      onNodeWithContentDescription("New chat with Ollama").performClick()
      onNodeWithText("old").assertDoesNotExist()
      // The dashboard still shows s1 in place; that doesn't make it the new chat's.
      state.showSession("s1")
      onNodeWithText("Message").performTextInput("A garage view")
      onNodeWithContentDescription("Send").performClick()
      waitUntil { drafts.isNotEmpty() }
      assertEquals(listOf<Any?>("A garage view", null, null), asked.single())
      assertEquals(listOf("s2"), drafts)
      assertEquals("s2", state.sessionId)
      // Once the new chat has its session, the one shown in place is followed again.
      state.showSession("s3")
      assertEquals("s3", state.sessionId)
    }
  }

  test("a reply still on its way after new chat is dropped") {
    kotlinx.coroutines.test.runTest {
      val answer = kotlinx.coroutines.CompletableDeferred<DashboardChatReply>()
      val asked = mutableListOf<List<Any?>>()
      val drafts = mutableListOf<String>()
      val state = DashboardChatState { text, _, _, conversationId, sessionId ->
        asked += listOf(text, conversationId, sessionId)
        if (asked.size == 1) answer.await()
        else DashboardChatReply("New one.", conversationId = "c2", sessionId = "s2", drafted = true)
      }
      val old = launch { state.send("Old ask", ChatScreen(), onDraft = { drafts += it }) }
      kotlinx.coroutines.yield()
      assertTrue(state.busy)
      state.startNew()
      assertTrue(!state.busy, "the new chat can be used at once")
      // The old session's reply lands after the new chat started: it changes nothing.
      answer.complete(
        DashboardChatReply("Old reply.", conversationId = "c1", sessionId = "s1", drafted = true),
      )
      old.join()
      assertTrue(state.lines.isEmpty())
      assertNull(state.conversationId)
      assertNull(state.sessionId)
      assertTrue(drafts.isEmpty())
      state.send("New ask", ChatScreen(), onDraft = { drafts += it })
      assertEquals(listOf<Any?>("New ask", null, null), asked[1])
      assertEquals(listOf("s2"), drafts)
      assertEquals("c2", state.conversationId)
    }
  }
}

/** The dashboard's open sessions, as Home Assistant holds them now. */
private class Sessions : AgentEdits {
  var open = listOf<AgentEditSession>()
  var failing = false

  override suspend fun start(urlPath: String?, request: String, scope: EditScope?) = error("unused")

  override suspend fun open(urlPath: String?): List<AgentEditSession> {
    if (failing) error("offline")
    return open.filter { it.urlPath == urlPath }
  }

  override suspend fun get(sessionId: String) = open.first { it.id == sessionId }

  override suspend fun resume(sessionId: String) = StartedAgentEdit(get(sessionId), "")

  override fun watch(sessionId: String) = kotlinx.coroutines.flow.emptyFlow<AgentEditSession>()

  override suspend fun note(sessionId: String, text: String, target: String?) = error("unused")

  override suspend fun discard(sessionId: String) = error("unused")

  override suspend fun apply(sessionId: String, draftId: String) = error("unused")

  override suspend fun undo(sessionId: String) = error("unused")
}

private fun card(json: String) =
  Json.parseToJsonElement(json).jsonObject.let { CardConfig(it["type"].toString().trim('"'), it) }

private val view =
  View(
    title = "Kitchen",
    cards = listOf(card("""{"type":"tile","entity":"light.kitchen"}""")),
    sections =
      listOf(
        Section(
          cards =
            listOf(
              card(
                """{"type":"entities","entities":["sensor.temp","light.kitchen","sensor.gone"]}""",
              ),
            ),
        ),
      ),
  )

private val snapshot =
  HaSnapshot(
    states =
      mapOf(
        "light.kitchen" to EntityState("light.kitchen", "on"),
        "sensor.temp" to EntityState("sensor.temp", "21"),
      ),
  )

private val agent = DashboardAgent(enabled = true, name = "Ollama", chat = true, assist = true)

private fun session(
  id: String,
  drafts: List<AgentEditSession.Draft> = emptyList(),
  agentListening: Boolean = false,
  notes: List<AgentEditSession.Note> = emptyList(),
  status: String = AgentEditSession.OPEN,
  scope: EditScope? = null,
) =
  AgentEditSession(
    id = id,
    urlPath = "security",
    status = status,
    drafts = drafts,
    agentListening = agentListening,
    notes = notes,
    scope = scope,
  )
