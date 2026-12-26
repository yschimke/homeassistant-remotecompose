@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.dashboard

import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.StartedAgentEdit
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

val DraftInboxTest by testSuite {
  test("it gathers every dashboards drafts and new dashboards") {
    val edits =
      DraftInboxFakeEdits(
        mutableMapOf(
          "dashboard-security" to listOf(session("security", "dashboard-security", 20.0)),
          // The default dashboard is asked for though the list doesn't name it.
          null to listOf(session("overview", null, 40.0)),
        ),
        building = listOf(home, AgentEditSession("empty", scope = EditScope.newDashboard("Soon"))),
        refused = setOf("gone"),
      )
    // Newest first; a session with no draft yet isn't one, and one refusal hides nothing else.
    assertEquals(
      listOf("overview", "home", "security"),
      loadDraftInbox(edits, dashboards).map { it.id },
    )
  }

  test("it fails only when nothing answers") {
    val edits =
      DraftInboxFakeEdits(
        mutableMapOf(),
        refused = setOf(null, "dashboard-security", "gone", "new"),
      )
    assertFailsWith<HaCommandException> { loadDraftInbox(edits, dashboards) }
  }

  test("it opens and discards drafts and sets aside those the agent has") {
    runComposeUiTest {
      val asked =
        session("asked", null, 10.0)
          .copy(notes = listOf(AgentEditSession.Note("Bigger cameras", at = 11.0)))
      val edits =
        DraftInboxFakeEdits(
          mutableMapOf(
            "dashboard-security" to listOf(session("security", "dashboard-security", 20.0)),
            null to listOf(asked),
          ),
          building = listOf(home),
        )
      val opened = mutableListOf<String>()
      setContent {
        val inbox = rememberDraftInbox(edits, dashboards)!!
        DraftInboxButton(inbox) {}
        DraftInboxScreen(inbox, HaSnapshot(), onOpen = { opened += it.id }, onBack = {}) { _, card
          ->
          Text(card.type)
        }
      }
      waitUntil { onAllNodesWithText("Security").fetchSemanticsNodes().isNotEmpty() }
      onNodeWithContentDescription("2 drafts to review").assertExists()
      onNodeWithText("Waiting for the agent").assertExists()
      onNodeWithText("You asked: Bigger cameras").assertExists()
      // A dashboard that doesn't exist yet is listed like any other, and says so.
      onNodeWithText("Home").performClick()
      assertEquals(listOf("home"), opened)
      onNodeWithText("New dashboard", substring = true).assertExists()
      onNodeWithContentDescription("Options for the Security draft").performClick()
      onNodeWithText("Discard").performClick()
      onNodeWithText("Discard this draft?").assertExists()
      onNodeWithText("Discard").performClick()
      waitUntil { onAllNodesWithText("Security").fetchSemanticsNodes().isEmpty() }
      assertEquals(listOf("security"), edits.discarded)
    }
  }
}

/** Sessions by dashboard, as Home Assistant lists them. */
private class DraftInboxFakeEdits(
  val byPath: MutableMap<String?, List<AgentEditSession>>,
  val building: List<AgentEditSession> = emptyList(),
  val refused: Set<String?> = emptySet(),
) : AgentEdits {
  val discarded = mutableListOf<String>()

  override suspend fun open(urlPath: String?): List<AgentEditSession> {
    if (urlPath in refused) throw HaCommandException("terrazzo/edit/list", "refused", "No.")
    return byPath[urlPath].orEmpty().filter { it.id !in discarded }
  }

  override suspend fun newDashboards(): List<AgentEditSession> {
    if ("new" in refused) throw HaCommandException("terrazzo/edit/list", "refused", "No.")
    return building
  }

  override suspend fun discard(sessionId: String): AgentEditSession {
    discarded += sessionId
    return AgentEditSession(sessionId, status = AgentEditSession.DISCARDED)
  }

  override suspend fun start(
    urlPath: String?,
    request: String,
    scope: EditScope?,
  ): StartedAgentEdit = error("unused")

  override suspend fun get(sessionId: String): AgentEditSession = error("unused")

  override suspend fun resume(sessionId: String): StartedAgentEdit = error("unused")

  override fun watch(sessionId: String): Flow<AgentEditSession> = emptyFlow()

  override suspend fun note(sessionId: String, text: String, target: String?) = error("unused")

  override suspend fun apply(sessionId: String, draftId: String) = error("unused")

  override suspend fun undo(sessionId: String) = error("unused")
}

private fun session(id: String, path: String?, at: Double, summary: String = "Changed $id") =
  AgentEditSession(
    id = id,
    urlPath = path,
    drafts = listOf(AgentEditSession.Draft("$id-1", summary, at = at)),
  )

private val dashboards =
  listOf(DashboardSummary("dashboard-security", "Security"), DashboardSummary("gone", "Gone"))

private val home =
  session("home", "dashboard-home", 30.0).copy(scope = EditScope.newDashboard("Home"))
