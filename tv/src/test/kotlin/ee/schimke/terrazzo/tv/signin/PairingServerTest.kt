package ee.schimke.terrazzo.tv.signin

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.discovery.HaInstance
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val PairingServerTest by testSuite {
  testFixture {
    object {
      val pairing =
        Pairing(
          homes = { listOf(HaInstance("<b>Home</b>", "http://ha.lan:8123")) },
          check = {},
          signIn = { _, _, _ -> },
        )

      fun served(test: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { pairingRoutes(pairing) { "http://192.168.1.20:40000" } }
        test()
      }
    }
  }
    .asContextForEach {
      test("the qr codes page lists the homes found") {
        served {
          val page = client.get("/?code=${pairing.code.value}")
          assertEquals(HttpStatusCode.OK, page.status)
          assertEquals("no-store", page.headers[HttpHeaders.CacheControl])
          assertEquals("no-referrer", page.headers["Referrer-Policy"])
          val html = page.bodyAsText()
          assertContains(html, "http://ha.lan:8123")
          // A device on the network names itself, so its name is text and nothing more.
          assertContains(html, "&lt;b&gt;Home&lt;/b&gt;")
          assertFalse("<b>Home" in html)
        }
      }

      test("a wrong code says nothing about the home") {
        served {
          val wrong = if (pairing.code.value == "000000") "000001" else "000000"
          val page = client.get("/?code=$wrong")
          assertEquals(HttpStatusCode.Forbidden, page.status)
          assertFalse("ha.lan" in page.bodyAsText())
        }
      }

      test("starting goes to home assistants own page") {
        served {
          val phone = createClient { followRedirects = false }
          val answer = phone.get("/start?code=${pairing.code.value}&home=ha.lan:8123")
          assertEquals(HttpStatusCode.Found, answer.status)
          assertTrue(
            answer.headers[HttpHeaders.Location]!!.startsWith("http://ha.lan:8123/auth/authorize?"),
          )
        }
      }

      test("what was typed comes back as text") {
        served {
          val typed = "%22%3E%3Cscript%3Ex"
          val html = client.get("/start?code=${pairing.code.value}&home=$typed").bodyAsText()
          assertFalse("<script" in html)
        }
      }
    }
}
