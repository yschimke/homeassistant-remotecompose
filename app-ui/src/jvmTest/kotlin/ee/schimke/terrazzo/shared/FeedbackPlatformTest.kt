package ee.schimke.terrazzo.shared

import androidx.compose.ui.platform.UriHandler
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val FeedbackPlatformTest by testSuite {
  test("missing browser is reported without throwing or exposing exception details") {
    val unavailable =
      object : UriHandler {
        override fun openUri(uri: String) {
          error("No browser installed")
        }
      }
    assertFalse(openFeedbackUrl(feedbackIssueUrl("1.0.0", "Desktop"), unavailable))
  }

  test("opens exactly the reviewable draft through the host uri handler") {
    val opened = mutableListOf<String>()
    val handler =
      object : UriHandler {
        override fun openUri(uri: String) {
          opened.add(uri)
        }
      }
    val url = feedbackIssueUrl("1.0.0", "Desktop")
    assertTrue(openFeedbackUrl(url, handler))
    assertEquals(listOf(url), opened)
  }
}
