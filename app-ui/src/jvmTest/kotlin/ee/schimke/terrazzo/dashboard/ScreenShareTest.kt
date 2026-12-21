package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.StartedAgentEdit
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.shared.isPrivateInScreenshots
import ee.schimke.terrazzo.shared.screenshotSize
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Showing the agent the screen (docs/architecture/screen-share.md): nothing is captured without the
 * person's tap, Don't share sends nothing, the image is at most 1800px on its long side, and an
 * alarm panel's keypad is blanked in it.
 */
@OptIn(ExperimentalTestApi::class)
class ScreenShareTest {

  private val draft =
    Json.parseToJsonElement(
        """{"views":[{"type":"sections","sections":[{"type":"grid","cards":[
          {"type":"tile","entity":"cover.garage_door"},
          {"type":"alarm-panel","entity":"alarm_control_panel.home"}]}]}]}""",
      )
      .jsonObject

  private class Edits(session: AgentEditSession) : AgentEdits {
    val current = MutableStateFlow<AgentEditSession?>(session)
    val shared = mutableListOf<Pair<String?, ByteArray>>()
    val declined = mutableListOf<String>()

    override suspend fun start(urlPath: String?, request: String, scope: EditScope?) =
      StartedAgentEdit(current.value!!, "")

    override suspend fun open(urlPath: String?) = listOfNotNull(current.value)

    override suspend fun get(sessionId: String) = current.value!!

    override suspend fun resume(sessionId: String) = StartedAgentEdit(current.value!!, "")

    override fun watch(sessionId: String): Flow<AgentEditSession> = current.filterNotNull()

    override suspend fun note(sessionId: String, text: String, target: String?) = current.value!!

    override suspend fun discard(sessionId: String) = current.value!!

    override suspend fun apply(sessionId: String, draftId: String) = current.value!!

    override suspend fun undo(sessionId: String) = current.value!!

    override suspend fun shareScreen(
      sessionId: String,
      png: ByteArray,
      requestId: String?,
    ): String {
      shared += requestId to png
      answer(requestId, AgentEditSession.ScreenShare.SHARED)
      return requestId ?: "unasked"
    }

    override suspend fun declineScreen(sessionId: String, requestId: String) {
      declined += requestId
      answer(requestId, AgentEditSession.ScreenShare.DECLINED)
    }

    private fun answer(requestId: String?, status: String) {
      val session = current.value!!
      current.value =
        session.copy(
          screenShares =
            session.screenShares.map { if (it.id == requestId) it.copy(status = status) else it },
        )
    }
  }

  private fun session(
    kind: String = AgentEditSession.Client.HARNESS,
    request: AgentEditSession.ScreenShare? = null,
  ) =
    AgentEditSession(
      id = "s1",
      urlPath = "garden",
      drafts = listOf(AgentEditSession.Draft("d1", "Garage", config = draft)),
      agent =
        AgentEditSession.Activity(
          status = "Drafting",
          client = AgentEditSession.Client(kind = kind, name = "Claude Code"),
        ),
      screenShares = listOfNotNull(request),
    )

  private val request =
    AgentEditSession.ScreenShare(
      id = "r1",
      reason = "Check how the garage card draws",
      status = AgentEditSession.ScreenShare.PENDING,
      requested = true,
    )

  private fun ComposeUiTest.show(edits: Edits) = setContent {
    AgentEditScreen(
      edits = edits,
      urlPath = "garden",
      title = "Garden",
      snapshot = HaSnapshot(),
      onBack = {},
      onApplied = {},
      initialSessionId = "s1",
    ) { _, card ->
      // A loud stand-in for each card: an alarm panel is solid red, a tile solid blue.
      val colour = if (card.type == "alarm-panel") Color.Red else Color.Blue
      Box(Modifier.fillMaxWidth().height(120.dp).background(colour)) { Text(card.type) }
    }
  }

  @Test
  fun the_agents_request_captures_nothing_until_the_person_taps_share() = runComposeUiTest {
    val edits = Edits(session(request = request))
    show(edits)
    onNodeWithText("Claude Code asks to see your screen").assertIsDisplayed()
    onNodeWithText("Check how the garage card draws").assertIsDisplayed()
    waitForIdle()
    assertTrue(edits.shared.isEmpty(), "nothing is captured before the tap")

    onNodeWithText("Share screen").performClick()
    waitUntil(timeoutMillis = 5_000) { edits.shared.isNotEmpty() }
    val (requestId, png) = edits.shared.single()
    assertEquals("r1", requestId)
    val image = ImageIO.read(ByteArrayInputStream(png))
    assertTrue(maxOf(image.width, image.height) <= 1800, "${image.width}x${image.height}")
    // The tile is in the picture; the alarm panel's red, its keypad, is not.
    var blue = 0
    var red = 0
    for (x in 0 until image.width) for (y in 0 until image.height) {
      val rgb = image.getRGB(x, y)
      val (r, g, b) = Triple(rgb shr 16 and 0xff, rgb shr 8 and 0xff, rgb and 0xff)
      if (b > 200 && r < 40 && g < 40) blue++
      if (r > 200 && g < 40 && b < 40) red++
    }
    assertTrue(blue > 0, "the shared screen shows the dashboard's cards")
    assertEquals(0, red, "an alarm panel is blanked in a shared screen")
    // What the agent would have seen, for a look by eye.
    File("build/screen-share-example.png").writeBytes(png)
    waitForIdle()
    onAllNodesWithText("Claude Code asks to see your screen").assertCountEquals(0)
  }

  @Test
  fun a_request_that_expired_while_shown_captures_nothing() = runComposeUiTest {
    // Expires a moment after it was read, and no update says so.
    val edits =
      Edits(session(request = request.copy(expiresAt = 1_000.5)).copy(serverTime = 1_000.0))
    show(edits)
    onNodeWithText("Share screen").assertIsDisplayed()
    Thread.sleep(1_000)
    onNodeWithText("Share screen").performClick()
    waitForIdle()
    onNodeWithText("That request has expired. Ask the agent to ask again.").assertIsDisplayed()
    assertTrue(edits.shared.isEmpty(), "nothing is captured for an expired request")
  }

  @Test
  fun dont_share_sends_nothing() = runComposeUiTest {
    val edits = Edits(session(request = request))
    show(edits)
    onNodeWithText("Don't share").performClick()
    waitUntil(timeoutMillis = 5_000) { edits.declined.isNotEmpty() }
    assertEquals(listOf("r1"), edits.declined)
    assertTrue(edits.shared.isEmpty())
    waitForIdle()
    onAllNodesWithText("Share screen").assertCountEquals(0)
  }

  @Test
  fun show_the_agent_shares_unasked_with_an_outside_agent_only() = runComposeUiTest {
    val edits = Edits(session())
    show(edits)
    onNodeWithText(SHOW_THE_AGENT).performClick()
    waitUntil(timeoutMillis = 5_000) { edits.shared.isNotEmpty() }
    assertEquals(null, edits.shared.single().first)
  }

  @Test
  fun home_assistants_own_agent_is_not_offered_the_screen() = runComposeUiTest {
    show(Edits(session(kind = AgentEditSession.Client.HOME_ASSISTANT)))
    waitForIdle()
    onAllNodesWithText(SHOW_THE_AGENT).assertCountEquals(0)
  }

  @Test
  fun an_expired_request_is_not_shown() {
    val expired = session(request = request.copy(expiresAt = 100.0)).copy(serverTime = 200.0)
    assertEquals(null, expired.pendingScreenRequest())
    val fresh = session(request = request.copy(expiresAt = 100.0)).copy(serverTime = 50.0)
    assertEquals("r1", fresh.pendingScreenRequest()?.id)
    // No update comes when it expires: the time since the reply ages it.
    assertEquals("r1", fresh.pendingScreenRequest(elapsedSeconds = 49.0)?.id)
    assertEquals(null, fresh.pendingScreenRequest(elapsedSeconds = 50.0))
  }

  @Test
  fun screenshots_fit_1800px_on_their_long_side() {
    assertEquals(810 to 1800, screenshotSize(1080, 2400).let { it.width to it.height })
    assertEquals(1800 to 1125, screenshotSize(2560, 1600).let { it.width to it.height })
    assertEquals(1080 to 1800, screenshotSize(1080, 1800).let { it.width to it.height })
  }

  @Test
  fun alarm_panels_and_locks_are_private() {
    fun card(json: String) =
      Json.parseToJsonElement(json).jsonObject.let {
        CardConfig(it["type"].toString().trim('"'), it)
      }
    assertTrue(
      card("""{"type":"alarm-panel","entity":"alarm_control_panel.home"}""")
        .isPrivateInScreenshots(),
    )
    assertTrue(card("""{"type":"tile","entity":"lock.front_door"}""").isPrivateInScreenshots())
    assertTrue(
      card("""{"type":"vertical-stack","cards":[{"type":"entities","entities":["lock.back"]}]}""")
        .isPrivateInScreenshots(),
    )
    assertFalse(card("""{"type":"tile","entity":"cover.garage_door"}""").isPrivateInScreenshots())
  }
}
