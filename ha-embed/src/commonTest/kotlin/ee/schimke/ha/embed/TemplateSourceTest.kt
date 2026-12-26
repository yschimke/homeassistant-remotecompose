package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.toList

private const val BUNDLED = """{"id":"test","version":"1"}"""

/** A template server, and the device's storage. */
private class FakeServer(var body: String, var status: HttpStatusCode = HttpStatusCode.OK) {
  val etags = mutableListOf<String?>()
  private val storage = InMemoryHomeStorage()
  private val http =
    HttpClient(
      mockHome { request ->
        etags += request.headers[HttpHeaders.IfNoneMatch]
        if (etags.last() == body.hashCode().toString()) respond("", HttpStatusCode.NotModified)
        else respond(body, status, headersOf(HttpHeaders.ETag, body.hashCode().toString()))
      },
    )

  suspend fun versions(): List<String?> =
    TemplateSource("test", BUNDLED, "https://example.com/t.json", http, storage)
      .templates()
      .toList()
      .map { it.version }
}

val TemplateSourceTest by testSuite {
  test("the app's own template shows first, then the server's, which is kept") {
    val fake = FakeServer("""{"id":"test","version":"2"}""")
    assertEquals(listOf<String?>("1", "2"), fake.versions())
    // The second start opens on the newer one, and the server has nothing to send.
    assertEquals(listOf<String?>("2"), fake.versions())
    assertEquals(null, fake.etags.first())
    assertEquals(fake.body.hashCode().toString(), fake.etags.last())
  }

  test("a newer one replaces the one kept") {
    val fake = FakeServer("""{"id":"test","version":"2"}""")
    fake.versions()
    fake.body = """{"id":"test","version":"3"}"""
    assertEquals(listOf<String?>("2", "3"), fake.versions())
  }

  for ((what, body) in
    mapOf(
      "one for a newer app" to """{"id":"test","schema":99,"version":"9"}""",
      "one for another app" to """{"id":"other","version":"9"}""",
      "a page that isn't one" to "<html>",
      "one that is too big" to """{"id":"test","version":"${"9".repeat(300_000)}"}""",
    )) {
    test("$what is passed over") { assertEquals(listOf<String?>("1"), FakeServer(body).versions()) }
  }

  test("a server that is down leaves the app's own") {
    assertEquals(
      listOf<String?>("1"),
      FakeServer("no", HttpStatusCode.ServiceUnavailable).versions(),
    )
  }
}
