package ee.schimke.terrazzo.dashboard

import androidx.compose.ui.test.*
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class DraftLinkTest {

  /** Edits that only answer `get`, with [answer]. */
  private fun edits(answer: () -> AgentEditSession): AgentEdits {
    val handler = InvocationHandler { _, method, _ ->
      when (method.name) {
        "get" -> answer()
        "hashCode" -> 1
        "equals" -> false
        else -> method.name
      }
    }
    return Proxy.newProxyInstance(
      AgentEdits::class.java.classLoader,
      arrayOf(AgentEdits::class.java),
      handler,
    ) as AgentEdits
  }

  @Test
  fun onlyADraftLinkNamesASession() {
    val home = "https%3A%2F%2Fhome.example%3A8123"
    assertEquals("aB3_-x", DraftLink.sessionId("https://ha.coo.ee/drafts/aB3_-x"))
    assertEquals("aB3_-x", DraftLink.sessionId("HTTPS://HA.COO.EE/drafts/aB3_-x/#$home"))
    for (other in
      listOf(
        null,
        "",
        "http://ha.coo.ee/drafts/abc",
        "https://ha.coo.ee.evil.example/drafts/abc",
        "https://evil.example/drafts/abc",
        "https://ha.coo.ee/drafts/",
        "https://ha.coo.ee/drafts/a/b",
        "https://ha.coo.ee/drafts/a%2Fb",
        "https://ha.coo.ee/designs/try/main",
      )) assertNull(DraftLink.sessionId(other), "$other")
  }

  @Test
  fun aLinkWaitsForTheHomeThenOpensItsSession() = runComposeUiTest {
    var tries = 0
    var opened: AgentEditSession? = null
    val edits = edits {
      if (tries++ == 0) throw IllegalStateException("not connected")
      AgentEditSession(id = "s1", urlPath = "garden")
    }
    setContent { OpenDraftLink(edits, "s1", onFound = { opened = it }, onBack = {}) }
    waitUntil(timeoutMillis = 5_000) { opened != null }
    assertEquals("garden", opened?.urlPath)
  }

  @Test
  fun aLinkToAnotherHomesDraftSaysSoAndGoesBack() = runComposeUiTest {
    var back = 0
    val edits = edits { throw HaCommandException("terrazzo/edit/get", "not_found", "No session") }
    setContent { OpenDraftLink(edits, "s1", onFound = {}, onBack = { back++ }) }
    waitUntil {
      onAllNodesWithText("isn't in the home", substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    onNodeWithContentDescription("Back").performClick()
    assertEquals(1, back)
  }
}
