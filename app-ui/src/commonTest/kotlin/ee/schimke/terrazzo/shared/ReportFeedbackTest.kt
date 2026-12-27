package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.http.Url
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val ReportFeedbackTest by testSuite {
  test("draft is an editable browser flow with only safe context") {
    val url = Url(feedbackIssueUrl("0.1.43", "Web (Wasm)"))
    assertEquals("https", url.protocol.name)
    assertEquals("github.com", url.host)
    assertEquals("/yschimke/homeassistant-remotecompose/issues/new", url.encodedPath)
    assertEquals(setOf("body"), url.parameters.names())
    val body = url.parameters["body"]!!
    assertTrue(body.contains("App version: 0.1.43"))
    assertTrue(body.contains("Platform: Web (Wasm)"))
    listOf(
        "Steps to reproduce (optional)",
        "Expected behavior",
        "Actual behavior",
        "PUBLIC",
        "credentials",
      )
      .forEach { assertTrue(body.contains(it), it) }
    assertFalse(body.contains("access_token="))
    assertFalse(body.contains("demo://"))
    assertFalse(body.contains("http://"))
    assertFalse(body.contains("https://"))
  }

  test("a connection log is included only when given, and trimmed from its oldest line") {
    val body = Url(feedbackIssueUrl("1", "Android", "first\nlast")).parameters["body"]!!
    assertTrue(body.contains("## Connection log\n```\nfirst\nlast\n```"), body)
    val long = (1..500).joinToString("\n") { "12:00:00.0 note line $it." }
    val url = feedbackIssueUrl("1", "Android", long)
    assertTrue(url.length <= 7_000, "${url.length}")
    val kept = Url(url).parameters["body"]!!
    assertTrue(kept.contains("line 500."))
    assertFalse(kept.contains("line 1."))
  }

  test("context cannot create additional query parameters") {
    val version = "dev + &token=secret#fragment\nUnicode: ü"
    val platform = "Desktop / test?"
    val url = Url(feedbackIssueUrl(version, platform))
    assertEquals(setOf("body"), url.parameters.names())
    assertEquals("", url.fragment)
    assertTrue(url.parameters["body"]!!.contains("App version: $version"))
    assertTrue(url.parameters["body"]!!.contains("Platform: $platform"))
  }
}
