@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.agent.AgentPresence
import ee.schimke.ha.client.agent.AgentRelayState
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardConflictException
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.StartedAgentEdit
import ee.schimke.ha.client.dashboard.openingRequest
import ee.schimke.ha.model.CardKey
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

val AgentEditScreenTest by testSuite {
  testFixture {
    object {
      val pumpDraft =
        AgentEditSession(
          id = "s1",
          urlPath = "garden",
          baseline = draftConfig,
          drafts =
            listOf(
              AgentEditSession.Draft("d1", "Pump tile", at = 1.0, config = draftConfig),
              AgentEditSession.Draft("d2", "Pump first", at = 2.0, config = draftConfig),
            ),
          agent = AgentEditSession.Activity("Draft submitted", seenAt = 2.0),
          serverTime = 3_600.0,
        )
    }
  } asContextForEach
    {
      test("a new session needs nothing typed and previews the dashboard as it is") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits().apply { baseline = draftConfig }
          val shared = mutableListOf<String>()
          show(edits, shared)
          onNodeWithText("No sessions on Garden yet.").assertExists()
          onNodeWithText("New session").performClick()
          waitUntil { edits.current.value != null }
          assertEquals(
            "start:garden:Work on the Garden dashboard with me. Start with any comments I've left on " +
              "the preview; if there are none yet, say hello and follow my comments as they come.:null",
            edits.calls.single(),
          )
          // Straight into the preview: the dashboard as it is, every card open to a comment.
          waitUntil {
            onAllNodesWithText("card:tile:\"switch.pump\"").fetchSemanticsNodes().isNotEmpty()
          }
          onNodeWithText("Comment").performClick()
          onNodeWithText("Tell the agent what to change").performTextInput("Bigger")
          onNodeWithText("Send").performClick()
          waitUntil { edits.calls.any { it.startsWith("note:") } }
          assertEquals("note:Bigger@switch.pump (view 1, section 1, card 1)", edits.calls.last())
          // Handing it over by hand is in the menu, not on the screen.
          onNodeWithText("Copy request for an MCP agent").assertDoesNotExist()
          onNodeWithContentDescription("More for this draft").performClick()
          onNodeWithText("Copy request for an MCP agent").assertExists()
        }
      }

      test("a section opens straight into its session") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits().apply { baseline = draftConfig }
          show(edits, mutableListOf(), startScope = EditScope.section(0, 0, "Pumps"))
          waitUntil { edits.current.value != null }
          assertEquals(
            "start:garden:Work on the Pumps section of the Garden dashboard with me. Start with any " +
              "comments I've left on the preview; if there are none yet, say hello and follow my " +
              "comments as they come.:Pumps",
            edits.calls.single(),
          )
          waitUntil { onAllNodesWithText("Pumps").fetchSemanticsNodes().isNotEmpty() }
          onNodeWithText("card:tile:\"switch.pump\"").assertExists()
        }
      }

      test("the list shows open and recent sessions") {
        runComposeUiTest {
          val edits =
            AgentEditScreenFakeEdits(
              listOf(
                AgentEditSession(
                  id = "open",
                  scope = EditScope.section(0, 1, "Garage"),
                  drafts = listOf(AgentEditSession.Draft("d1")),
                ),
                AgentEditSession(id = "done", status = AgentEditSession.APPLIED),
              ),
            )
          show(edits, mutableListOf())
          waitUntil { onAllNodesWithText("Garage").fetchSemanticsNodes().isNotEmpty() }
          onNodeWithText("Ready for you to review").assertExists()
          // Finished sessions fold away until asked for.
          onNodeWithText("Applied").assertDoesNotExist()
          onNodeWithText("Show finished (1)").performClick()
          onNodeWithText("Applied").assertExists()
          onNodeWithText("Garage").performClick()
          waitUntil {
            onAllNodesWithText("Tell the agent what to change").fetchSemanticsNodes().isNotEmpty()
          }
        }
      }

      test("each row says where what how old and shows the draft") {
        runComposeUiTest {
          val now = kotlin.time.Clock.System.now().toEpochMilliseconds() / 1000.0
          val card =
            Json.parseToJsonElement("""{"type":"tile","entity":"switch.pump"}""").jsonObject
          val edits =
            AgentEditScreenFakeEdits(
              listOf(
                AgentEditSession(
                  id = "lights",
                  scope = EditScope.section(0, 1, "Security"),
                  createdAt = now - 3_600,
                  drafts =
                    listOf(AgentEditSession.Draft("d1", "Door sensors as tiles", at = now - 720)),
                  where =
                    AgentEditSession.Where(
                      whole = false,
                      view = "Home",
                      sections = listOf("Security"),
                    ),
                  preview = AgentEditSession.Preview(0, 1, "Security", listOf(card)),
                  agent =
                    AgentEditSession.Activity(
                      "Draft submitted",
                      client =
                        AgentEditSession.Client(AgentEditSession.Client.HARNESS, "claude-code"),
                    ),
                ),
                AgentEditSession(
                  id = "whole",
                  createdAt = now - 30 * 3_600,
                  notes =
                    listOf(AgentEditSession.Note("Make the cameras bigger", at = now - 30 * 3_600)),
                  where = AgentEditSession.Where(whole = true, sections = emptyList(), changed = 0),
                ),
              ),
            )
          show(edits, mutableListOf())
          waitUntil {
            onAllNodesWithText("Door sensors as tiles").fetchSemanticsNodes().isNotEmpty()
          }
          onNodeWithText("Just this section · Home view").assertExists()
          onNodeWithText("Ready for you to review · 12 min ago").assertExists()
          onNodeWithContentDescription("Preview of Security").assertExists()
          onNodeWithText("Harness: claude-code · unknown model").assertExists()
          onNodeWithText("No agent yet").assertExists()
          // A session with no draft yet: what the person asked, and that it waits on the agent.
          onNodeWithText("Whole dashboard").assertExists()
          onNodeWithText("Make the cameras bigger").assertExists()
          onNodeWithText("Waiting for the agent · Yesterday").assertExists()
        }
      }

      test("rows end open sessions and clear finished ones") {
        runComposeUiTest {
          val edits =
            AgentEditScreenFakeEdits(
              listOf(
                AgentEditSession(id = "open", scope = EditScope.section(0, 0, "Garage")),
                AgentEditSession(id = "applied", status = AgentEditSession.APPLIED),
                AgentEditSession(id = "gone", status = AgentEditSession.DISCARDED),
              ),
            )
          edits.current.value = edits.listed.first()
          show(edits, mutableListOf())
          waitUntil { onAllNodesWithText("Garage").fetchSemanticsNodes().isNotEmpty() }
          onNodeWithContentDescription("Session options for Garage").performClick()
          onNodeWithText("Discard").performClick()
          waitUntil { edits.calls.contains("discard") }
          onNodeWithText("Clear finished").performClick()
          waitUntil { edits.calls.count { it.startsWith("close:") } == 2 }
          assertEquals(
            listOf("close:applied", "close:gone"),
            edits.calls.filter { it.startsWith("close:") },
          )
          waitUntil { onAllNodesWithText("Show finished (2)").fetchSemanticsNodes().isEmpty() }
        }
      }

      test("the list says which agent and model") {
        fun with(client: AgentEditSession.Client?) =
          AgentEditSession(id = "a", agent = AgentEditSession.Activity("Waiting", client = client))
        assertEquals(
          "HA agent: OpenAI · gpt-4.1",
          sessionAgent(
            with(
              AgentEditSession.Client(
                AgentEditSession.Client.HOME_ASSISTANT,
                "OpenAI",
                model = "gpt-4.1",
              ),
            ),
          ),
        )
        assertEquals(
          "HA agent: Ollama · unknown model",
          sessionAgent(
            with(AgentEditSession.Client(AgentEditSession.Client.HOME_ASSISTANT, "Ollama")),
          ),
        )
        assertEquals(
          "Harness: MCP client · unknown model",
          sessionAgent(with(AgentEditSession.Client())),
        )
        assertEquals("Agent · unknown model", sessionAgent(with(null)))
      }

      test("the list says plainly where and what") {
        val whole =
          AgentEditSession(
            id = "w",
            where = AgentEditSession.Where(true, "Home", listOf("Lights", "Climate"), changed = 5),
          )
        assertEquals(
          "Whole dashboard · changes Lights, Climate +3 more · Home view",
          sessionPlace(whole),
        )
        assertEquals(
          "Just this section",
          sessionPlace(AgentEditSession(id = "s", scope = EditScope.section(0, 2, null))),
        )
        // A section session without a label is titled by position: the place names its heading.
        assertEquals(
          "Lights section",
          sessionPlace(
            AgentEditSession(
              id = "h",
              scope = EditScope.section(0, 2, null),
              where = AgentEditSession.Where(false, null, listOf("Lights")),
            ),
          ),
        )
        val standard = EditScope.section(0, 0, "Garage").openingRequest("Home")
        assertEquals(
          "Nothing asked for yet",
          sessionWhat(
            AgentEditSession(
              id = "o",
              request = standard,
              scope = EditScope.section(0, 0, "Garage"),
            ),
            "Home",
          ),
        )
        assertEquals(
          "Discarded",
          sessionLine(AgentEditSession(id = "d", status = AgentEditSession.DISCARDED)),
        )
        assertEquals(null, sessionAge(0.0, 1_000))
        assertEquals("3 h ago", sessionAge(1_000.0, (1_000 + 3 * 3_600 + 5) * 1000L))
      }

      test("a directly signed in agent talks live") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits()
          show(edits, mutableListOf(), width = 400)
          onNodeWithText("New session").performClick()
          waitUntil { edits.current.value != null }
          edits.current.value =
            edits.current.value!!.copy(
              drafts =
                listOf(AgentEditSession.Draft("d1", summary = "Pump tile", config = draftConfig)),
              messages = listOf(AgentEditSession.Message("Full width?", at = 5.0, seq = 1)),
              agent = AgentEditSession.Activity("Waiting for feedback", seenAt = 100.0),
              serverTime = 110.0,
            )
          waitUntil {
            onAllNodesWithText("Your agent: Full width?").fetchSemanticsNodes().isNotEmpty()
          }
          onNodeWithText("Ask for changes").performClick()
          waitUntil { onAllNodesWithText("Full width?").fetchSemanticsNodes().isNotEmpty() }
          onNodeWithText("Agent · Waiting for feedback").assertExists()
          onNodeWithText("Give your agent this code").assertDoesNotExist()
        }
      }

      test("a draft is previewed and applied") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits()
          show(edits, mutableListOf())
          onNodeWithText("New session").performClick()
          waitUntil { edits.current.value != null }
          // The agent submits a draft: it is drawn with the dashboard's own card renderer.
          edits.current.value =
            edits.current.value!!.copy(
              drafts = listOf(AgentEditSession.Draft("d1", "Pump tile", config = draftConfig)),
            )
          waitUntil { onAllNodesWithText("Pump tile").fetchSemanticsNodes().isNotEmpty() }
          onNodeWithText("card:tile:\"switch.pump\"").assertExists()
          onNodeWithText("Apply").performClick()
          waitUntil {
            onAllNodesWithText("Done: your dashboard uses it.").fetchSemanticsNodes().isNotEmpty()
          }
          assertEquals("apply:d1", edits.calls.last())
          onNodeWithText("Undo").performClick()
          waitUntil { edits.calls.last() == "undo" }
        }
      }

      test("a draft on screen is reported seen so the agent may apply it when asked") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits().apply { baseline = draftConfig }
          show(edits, mutableListOf())
          onNodeWithText("New session").performClick()
          waitUntil { edits.current.value != null }
          // The dashboard as it is, with no draft yet, is nothing to apply.
          mainClock.advanceTimeBy(DRAFT_SEEN_AFTER_MS * 2)
          assertTrue(edits.seen.isEmpty(), edits.seen.toString())
          edits.current.value =
            edits.current.value!!.copy(
              drafts = listOf(AgentEditSession.Draft("d1", "Pump tile", config = draftConfig)),
            )
          waitUntil { onAllNodesWithText("Pump tile").fetchSemanticsNodes().isNotEmpty() }
          waitUntil { edits.seen.isNotEmpty() }
          assertEquals(listOf("s1:d1"), edits.seen)
        }
      }

      test("a refused apply says why") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits()
          edits.current.value =
            AgentEditSession(
              id = "s1",
              drafts = listOf(AgentEditSession.Draft("d1", "Pump tile", config = draftConfig)),
            )
          edits.applyFailure =
            DashboardConflictException("This dashboard changed in Home Assistant.")
          show(edits, mutableListOf())
          onNodeWithText("New session").performClick()
          showTools()
          onNodeWithText("Apply").performClick()
          waitUntil {
            onAllNodesWithText("This dashboard changed in Home Assistant.")
              .fetchSemanticsNodes()
              .isNotEmpty()
          }
        }
      }

      test("refusals read as what the person can do") {
        assertEquals(
          "Only a Home Assistant administrator can apply or undo a draft.",
          agentEditFailure(
            HaCommandException("terrazzo/edit/apply", "unauthorized", "Unauthorized"),
          ),
        )
        assertEquals(
          "Update the Terrazzo integration in the Marketplace to ask an agent.",
          agentEditFailure(HaCommandException("terrazzo/edit/start", "unknown_command", "Unknown")),
        )
      }

      test("a draft is drawn as a dashboard") {
        assertEquals(null, previewDashboard(null))
        assertEquals(1, previewDashboard(draftConfig)?.views?.size)
      }

      test("read only mode reviews but never applies") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits()
          edits.current.value =
            AgentEditSession(
              id = "s1",
              drafts = listOf(AgentEditSession.Draft("d1", "Pump tile", config = draftConfig)),
            )
          show(edits, mutableListOf(), writeBlockedReason = "Read-only mode is on.")
          onNodeWithText("New session").performClick()
          showTools()
          onNodeWithText("Apply").assertIsNotEnabled()
          onNodeWithText("Read-only mode is on. Drafts can be reviewed but not applied.")
            .assertExists()
          onNodeWithText("card:tile:\"switch.pump\"").assertExists()
        }
      }

      test("scopes match by section") {
        assertEquals(true, null sameAs EditScope())
        assertEquals(true, EditScope.section(0, 1, "A") sameAs EditScope.section(0, 1, "B"))
        assertEquals(false, EditScope.section(0, 1, "A") sameAs null)
      }

      test("a short window keeps back and the conversation in reach") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits().apply { baseline = draftConfig }
          // A landscape phone with the keyboard up: less height than a toolbar and the
          // conversation.
          setContent {
            Box(Modifier.size(width = 640.dp, height = 200.dp)) {
              AgentEditScreen(
                edits = edits,
                urlPath = "garden",
                title = "Garden",
                snapshot = HaSnapshot(),
                onBack = {},
                onApplied = {},
                startScope = EditScope(),
              ) { _, card ->
                Text("card:${card.type}")
              }
            }
          }
          waitUntil {
            onAllNodesWithText("Tell the agent what to change").fetchSemanticsNodes().isNotEmpty()
          }
          for (node in
            listOf(
              onNodeWithContentDescription("Back"),
              onNodeWithText("Tell the agent what to change"),
              onNodeWithText("Send"),
            )) {
            node.performScrollTo().assertIsDisplayed()
            val bounds = node.getBoundsInRoot()
            assertTrue(bounds.bottom <= 200.dp, "${bounds.bottom} is past the window")
          }
          // A long message scrolls within the field, which stays two lines tall: all of it fits.
          val field = onNodeWithText("Tell the agent what to change")
          field.performTextInput(
            "Make the last field easy to reach\nKeep the reading clear\nKeep Send reachable",
          )
          field.performScrollTo()
          val bounds = field.getBoundsInRoot()
          assertTrue(
            bounds.bottom - bounds.top < 80.dp,
            "the field grew to ${bounds.bottom - bounds.top}",
          )
          assertTrue(bounds.bottom <= 200.dp, "${bounds.bottom} is past the window")
        }
      }

      test("a section reopens its home assistant only session") {
        runComposeUiTest {
          val earlier =
            AgentEditSession(
              id = "ha-only",
              urlPath = "garden",
              request = "Pumps",
              baseline = draftConfig,
              scope = EditScope.section(0, 0, "Pumps"),
            )
          val edits = AgentEditScreenFakeEdits(listOf(earlier), openHidesUnrelayed = true)
          show(edits, mutableListOf(), startScope = EditScope.section(0, 0, "Pumps"))
          waitUntil { edits.current.value != null }
          assertEquals("ha-only", edits.current.value!!.id)
          assertTrue(edits.calls.none { it.startsWith("start:") }, "no second session")
        }
      }

      test("a section scope resolves named views") {
        val dashboard =
          previewDashboard(
            Json.parseToJsonElement(
                """{"views":[{"path":"home","type":"sections","sections":[]},
              {"path":"garden","type":"sections","sections":[]},{"type":"sections"}]}""",
              )
              .jsonObject,
          )!!
        fun key(path: String?) = CardKey("d", path, sectionIndex = 0, cardIndex = 0, type = "tile")
        val garden = EditScope.section(1, 0, "Pumps")
        assertTrue(sameView(key("garden"), garden, dashboard))
        assertFalse(sameView(key("home"), garden, dashboard), "section 0 of another named view")
        assertTrue(sameView(key("view-2"), EditScope.section(2, 0, "X"), dashboard))
      }

      test("an agent joined through home assistant is shown over an empty relay") {
        val relay = AgentRelayState(version = 1, kind = "dashboard", title = "t")
        val direct =
          relay.copy(agent = AgentPresence(joined = true, connected = true, name = "Agent"))
        assertEquals(direct, shownLive(relay, direct))
        assertEquals(relay, shownLive(relay, null))
        val relayJoined = relay.copy(agent = AgentPresence(joined = true, name = "Claude"))
        assertEquals(relayJoined, shownLive(relayJoined, direct))
        assertEquals(direct, shownLive(null, direct))
      }

      test("in a compact height apply stays in reach") {
        runComposeUiTest {
          val edits =
            AgentEditScreenFakeEdits().apply {
              current.value =
                AgentEditSession(
                  id = "s1",
                  urlPath = "garden",
                  baseline = draftConfig,
                  messages = (1..8).map { AgentEditSession.Message("Reply $it about the layout.") },
                  drafts = listOf(AgentEditSession.Draft("d1", "Pump first", config = draftConfig)),
                )
            }
          // A landscape phone with the keyboard open: the header can fill the window.
          setContent {
            Box(Modifier.size(600.dp, 200.dp)) {
              AgentEditScreen(
                edits = edits,
                urlPath = "garden",
                title = "Garden",
                snapshot = HaSnapshot(),
                onBack = {},
                onApplied = {},
                initialSessionId = "s1",
              ) { _, card ->
                Text("card:${card.type}")
              }
            }
          }
          showTools()
          onNodeWithText("Apply").assertIsDisplayed()
        }
      }

      test("the dashboard agent is named and apply stays in reach in a long conversation") {
        runComposeUiTest {
          val said =
            (1..8).map { i ->
              AgentEditSession.Message(
                "Reply $i: a longer answer about the layout of this dashboard.",
              )
            }
          val edits =
            AgentEditScreenFakeEdits().apply {
              current.value =
                AgentEditSession(
                  id = "s1",
                  urlPath = "garden",
                  baseline = draftConfig,
                  messages = said,
                  drafts = listOf(AgentEditSession.Draft("d1", "Pump first", config = draftConfig)),
                  agent = AgentEditSession.Activity("Waiting for you", seenAt = 100.0),
                  serverTime = 101.0,
                )
            }
          setContent {
            Box(Modifier.size(400.dp, 800.dp)) {
              AgentEditScreen(
                edits = edits,
                urlPath = "garden",
                title = "Garden",
                snapshot = HaSnapshot(),
                onBack = {},
                onApplied = {},
                initialSessionId = "s1",
                dashboardAgent = DashboardAgent(true, "conversation.ollama", "Ollama"),
              ) { _, card ->
                Text("card:${card.type}")
              }
            }
          }
          showTools()
          // However long the conversation, Apply isn't scrolled away with it.
          onNodeWithText("Apply").assertIsDisplayed()
          onNodeWithText("Ask for changes").performClick()
          waitUntil {
            onAllNodesWithText("Ollama · Waiting for you").fetchSemanticsNodes().isNotEmpty()
          }
          // The agent is named in its status and its messages.
          onNodeWithText("Ollama · Waiting for you").assertExists()
          assertTrue(onAllNodesWithText("Ollama").fetchSemanticsNodes().isNotEmpty())
        }
      }

      test("a draft opens as the dashboard alone and a button toggles the review tools") {
        runComposeUiTest {
          review(AgentEditScreenFakeEdits().apply { current.value = pumpDraft })
          waitUntil { shownAgentEditScreen(hasText("card:tile")) }
          // As the dashboard will look: no bar, summary, actions, or room taken from it.
          for (gone in
            listOf("Garden", "Pump first", "Apply", "Ask for changes", "Comment")) onNodeWithText(
              gone,
            )
            .assertDoesNotExist()
          onNodeWithContentDescription("Back").assertDoesNotExist()
          showTools()
          onNodeWithText("Pump first").assertIsDisplayed()
          onNodeWithText("Apply").assertIsDisplayed()
          onNodeWithContentDescription("Back").assertIsDisplayed()
          onNodeWithContentDescription("Full screen preview").performClick()
          waitUntil { shownAgentEditScreen(hasContentDescription("Show review tools")) }
          onNodeWithText("Apply").assertDoesNotExist()
        }
      }

      test("the hosts own layout draws the draft until a card is picked") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits().apply { current.value = pumpDraft }
          setContent {
            Box(Modifier.size(400.dp, 800.dp)) {
              AgentEditScreen(
                edits = edits,
                urlPath = "garden",
                title = "Garden",
                snapshot = HaSnapshot(),
                onBack = {},
                onApplied = {},
                initialSessionId = "s1",
                renderDashboard = { dashboard, _, _ ->
                  Text("phone layout, ${dashboard.views.size} view")
                },
              ) { _, card ->
                Text("card:${card.type}")
              }
            }
          }
          waitUntil { shownAgentEditScreen(hasText("phone layout, 1 view")) }
          showTools()
          onNodeWithText("phone layout, 1 view").assertIsDisplayed()
          onNodeWithText("Pump first").assertIsDisplayed()
          // Only this screen's own layout has a Comment button on each card.
          onNodeWithText("Ask for changes").performClick()
          waitUntil { shownAgentEditScreen(hasText("Pick a card to comment on")) }
          onNodeWithText("Pick a card to comment on").performClick()
          waitUntil { shownAgentEditScreen(hasText("Comment")) }
          onNodeWithText("phone layout, 1 view").assertDoesNotExist()
          onNodeWithText("Cancel").performClick()
          waitUntil { shownAgentEditScreen(hasText("phone layout, 1 view")) }
        }
      }

      test("a draft that cannot be drawn keeps the review tools") {
        runComposeUiTest {
          val broken = Json.parseToJsonElement("""{"views":7}""").jsonObject
          review(
            AgentEditScreenFakeEdits().apply {
              current.value =
                pumpDraft.copy(
                  drafts = listOf(AgentEditSession.Draft("d1", "Odd", config = broken)),
                )
            },
          )
          waitUntil { shownAgentEditScreen(hasText("Ask for changes")) }
          onNodeWithContentDescription("Show review tools").assertDoesNotExist()
        }
      }

      test("a draft is one preview with only its summary and two actions") {
        runComposeUiTest {
          review(AgentEditScreenFakeEdits().apply { current.value = pumpDraft })
          showTools()
          // One thing scrolls: the preview, its summary with it.
          onAllNodes(hasScrollAction()).assertCountEquals(1)
          onNodeWithText("Pump first").assert(hasAnyAncestor(hasScrollAction()))
          for (gone in
            listOf(
              "Comment",
              "Draft 1",
              "Copy request for an MCP agent",
              "Tell the agent what to change",
            )) onNodeWithText(gone).assertDoesNotExist()
          onNodeWithText("Ask for changes").assertIsDisplayed()
          onNodeWithText("Apply").assertIsDisplayed()
          // An earlier draft is in the menu, and says it is one.
          onNodeWithContentDescription("More for this draft").performClick()
          onNodeWithText("Show draft 1").performClick()
          onNodeWithText("An older draft: 1 of 2").assertExists()
          onNodeWithText("Show the latest").performClick()
          onNodeWithText("Pump first").assertExists()
        }
      }

      test("changes are asked for over the preview and about a card") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits().apply { current.value = pumpDraft }
          review(edits)
          showTools()
          onNodeWithText("Ask for changes").performClick()
          waitUntil {
            onAllNodesWithText("Pick a card to comment on").fetchSemanticsNodes().isNotEmpty()
          }
          // What is half written is still there after picking the card.
          onNodeWithText("Tell the agent what to change").performTextInput("Bigger")
          onNodeWithText("Pick a card to comment on").performClick()
          waitUntil { onAllNodesWithText("Comment").fetchSemanticsNodes().isNotEmpty() }
          onNodeWithText("Comment").performClick()
          waitUntil { onAllNodesWithText("Send").fetchSemanticsNodes().isNotEmpty() }
          onNodeWithText("Send").performClick()
          waitUntil { edits.calls.any { it.startsWith("note:") } }
          assertEquals("note:Bigger@switch.pump (view 1, section 1, card 1)", edits.calls.last())
          waitUntil { onAllNodesWithText("Apply").fetchSemanticsNodes().isNotEmpty() }
        }
      }

      test("a wide window keeps the conversation beside the preview") {
        runComposeUiTest {
          review(AgentEditScreenFakeEdits().apply { current.value = pumpDraft }, width = 1000)
          showTools()
          onNodeWithText("Tell the agent what to change").assertIsDisplayed()
          onNodeWithText("Ask for changes").assertDoesNotExist()
        }
      }

      test("discarding a draft asks first and goes back") {
        runComposeUiTest {
          val edits = AgentEditScreenFakeEdits().apply { current.value = pumpDraft }
          var back = 0
          review(edits) { back++ }
          showTools()
          onNodeWithContentDescription("More for this draft").performClick()
          onNodeWithText("Discard").performClick()
          onNodeWithText("Keep it").performClick()
          assertTrue(edits.calls.isEmpty(), edits.calls.toString())
          onNodeWithContentDescription("More for this draft").performClick()
          onNodeWithText("Discard").performClick()
          onNodeWithText("Discard").performClick()
          waitUntil { back == 1 }
          assertEquals(listOf("discard"), edits.calls)
        }
      }

      test("the summary is left out of what the agent is shown") {
        val drawn = androidx.compose.ui.graphics.ImageBitmap(100, 400)
        assertEquals(300, drawn.belowTop(100).height)
        assertEquals(400, drawn.belowTop(0).height)
        // Nearly all of it: better the summary too than no draft at all.
        assertEquals(400, drawn.belowTop(390).height)
      }
    }
}

/** One session in memory; the test publishes its changes as the integration would. */
private class AgentEditScreenFakeEdits(
  val listed: List<AgentEditSession> = emptyList(),
  /** As the relay's open(): only sessions it relays, not Home Assistant's alone. */
  val openHidesUnrelayed: Boolean = false,
) : AgentEdits {
  val current = MutableStateFlow<AgentEditSession?>(null)
  val calls = mutableListOf<String>()
  /** The drafts this screen told Home Assistant the person was shown. */
  val seen = mutableListOf<String>()
  var applyFailure: Exception? = null
  var baseline: kotlinx.serialization.json.JsonObject? = null

  override suspend fun start(
    urlPath: String?,
    request: String,
    scope: EditScope?,
  ): StartedAgentEdit {
    calls += "start:$urlPath:$request:${scope?.label}"
    val session =
      current.value
        ?: AgentEditSession(
          id = "s1",
          urlPath = urlPath,
          request = request,
          baseline = baseline,
          scope = scope,
        )
    current.value = session
    return StartedAgentEdit(session, "")
  }

  override suspend fun open(urlPath: String?) =
    if (openHidesUnrelayed) emptyList() else listed.filter { it.isOpen }

  override suspend fun recent(urlPath: String?) = listed.filter { it.id !in closed }

  val closed = mutableSetOf<String>()

  override suspend fun close(sessionId: String): AgentEditSession {
    calls += "close:$sessionId"
    closed += sessionId
    return listed.first { it.id == sessionId }
  }

  override suspend fun prompt(sessionId: String) =
    "Connect to /api/terrazzo/mcp, session $sessionId"

  override suspend fun get(sessionId: String) = current.value!!

  override suspend fun resume(sessionId: String) = StartedAgentEdit(current.value!!, "")

  override fun watch(sessionId: String): Flow<AgentEditSession> =
    current.filterNotNull().let { flow ->
      if (current.value == null)
        listed.firstOrNull { it.id == sessionId }?.let { current.value = it }
      flow
    }

  override suspend fun note(sessionId: String, text: String, target: String?): AgentEditSession {
    calls += "note:$text" + (target?.let { "@$it" } ?: "")
    return current.value!!.copy(notes = listOf(AgentEditSession.Note(text, target = target))).also {
      current.value = it
    }
  }

  override suspend fun discard(sessionId: String): AgentEditSession {
    calls += "discard"
    return current.value!!.copy(status = AgentEditSession.DISCARDED).also { current.value = it }
  }

  override suspend fun apply(sessionId: String, draftId: String): AgentEditSession {
    calls += "apply:$draftId"
    applyFailure?.let { throw it }
    return current.value!!
      .copy(status = AgentEditSession.APPLIED, applied = AgentEditSession.Applied(draftId))
      .also { current.value = it }
  }

  override suspend fun undo(sessionId: String): AgentEditSession {
    calls += "undo"
    return current.value!!.copy(status = AgentEditSession.OPEN, applied = null).also {
      current.value = it
    }
  }

  override suspend fun seen(sessionId: String, draftId: String) {
    seen += "$sessionId:$draftId"
  }
}

private val draftConfig =
  Json.parseToJsonElement(
      """{"views":[{"type":"sections","sections":[{"type":"grid",
          "cards":[{"type":"tile","entity":"switch.pump"}]}]}]}""",
    )
    .jsonObject

/** A session opened on its draft shows only that: the floating button brings the rest. */
private fun ComposeUiTest.showTools() {
  waitUntil { shownAgentEditScreen(hasContentDescription("Show review tools")) }
  onNodeWithContentDescription("Show review tools").performClick()
  waitUntil { shownAgentEditScreen(hasContentDescription("Full screen preview")) }
}

private fun ComposeUiTest.shownAgentEditScreen(matcher: SemanticsMatcher) =
  onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

private fun ComposeUiTest.show(
  edits: AgentEditScreenFakeEdits,
  shared: MutableList<String>,
  writeBlockedReason: String? = null,
  startScope: EditScope? = null,
  width: Int = 1_000,
) = setContent {
  Box(Modifier.size(width.dp, 800.dp)) {
    AgentEditScreen(
      edits = edits,
      urlPath = "garden",
      title = "Garden",
      snapshot = HaSnapshot(),
      onBack = {},
      onApplied = {},
      writeBlockedReason = writeBlockedReason,
      startScope = startScope,
    ) { _, card ->
      Text("card:${card.type}:${card.raw["entity"]}")
    }
  }
}

private fun ComposeUiTest.review(
  edits: AgentEditScreenFakeEdits,
  width: Int = 400,
  onBack: () -> Unit = {},
) = setContent {
  Box(Modifier.size(width.dp, 800.dp)) {
    AgentEditScreen(
      edits = edits,
      urlPath = "garden",
      title = "Garden",
      snapshot = HaSnapshot(),
      onBack = onBack,
      onApplied = {},
      initialSessionId = "s1",
    ) { _, card ->
      Text("card:${card.type}")
    }
  }
}
