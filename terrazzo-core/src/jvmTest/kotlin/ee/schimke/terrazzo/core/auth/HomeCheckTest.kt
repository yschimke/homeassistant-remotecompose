package ee.schimke.terrazzo.core.auth

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** An address is looked at before a sign-in goes there, and what is wrong with it is said. */
val HomeCheckTest by testSuite {
  for ((what, answer) in
    listOf(
      "Home Assistant" to
        """{"providers":[{"name":"Home Assistant Local","id":null,"type":"homeassistant"}]}""",
      "an older Home Assistant" to """[{"name":"Local","id":null,"type":"homeassistant"}]""",
    )) test("$what is accepted") { answering(HttpStatusCode.OK, answer) }

  for ((what, status, answer) in
    listOf(
      Triple("a router's page", HttpStatusCode.OK, "<html>Router</html>"),
      Triple("another server's JSON", HttpStatusCode.OK, """{"hello":"world"}"""),
      Triple("a server without that page", HttpStatusCode.NotFound, ""),
    )) test("$what isn't Home Assistant") {
    val e = assertFailsWith<HomeNotFoundException> { answering(status, answer) }
    assertEquals("localhost answers, but it isn't Home Assistant.", e.message)
  }

  test("a proxy that can't reach Home Assistant is told apart") {
    val e = assertFailsWith<HomeNotFoundException> { answering(HttpStatusCode.BadGateway, "nginx") }
    assertEquals("localhost answers, but Home Assistant behind it doesn't.", e.message)
  }

  test("an address nothing answers at is named") {
    val closed = java.net.ServerSocket(0).use { it.localPort }
    HttpClient(CIO).use { client ->
      val e =
        assertFailsWith<HomeNotFoundException> {
          HomeCheck.check(client, "http://127.0.0.1:$closed")
        }
      assertEquals(
        "Nothing answers at 127.0.0.1:$closed. Check the address, and that this device is on " +
          "your home network.",
        e.message,
      )
    }
  }
}

private fun answering(status: HttpStatusCode, body: String) = testApplication {
  routing { get("/auth/providers") { call.respondText(body, status = status) } }
  HomeCheck.check(createClient {}, "http://localhost/")
}
