package ee.schimke.ha.addon.routes

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.addon.auth.TokenCheck
import ee.schimke.ha.addon.auth.TokenValidator
import ee.schimke.ha.addon.bridge.HaSupervisorBridge
import ee.schimke.ha.addon.configure
import ee.schimke.ha.client.AddonCapabilities
import ee.schimke.ha.client.AddonClient
import ee.schimke.ha.client.AddonInfo
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** `/v1/info` answers what this build serves, and the library client reads it. */
val InfoRouteTest by testSuite {
  testFixture {
    object {
      val bridge = HaSupervisorBridge("http://ha.invalid", "supervisor-token")

      fun app(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
          configure(bridge, version = "0.1.99") {
            trustedProxyAddresses = emptySet()
            tokenValidator = TokenValidator {
              if (it == "good-token") TokenCheck.Valid else TokenCheck.Invalid
            }
          }
        }
        block()
      }

      fun closeBridge() = runBlocking { bridge.close() }
    }
  }
    .closeWith { closeBridge() }
    .asContextForEach {
      test("answers what this build serves") {
        app {
          val info = AddonClient("http://localhost", "good-token", engine = client.engine).info()
          assertEquals(
            AddonInfo(
              protocol = 1,
              minClient = 1,
              version = "0.1.99",
              capabilities = AddonCapabilities(dashboards = 1, snapshot = 1, stream = 1),
            ),
            info,
          )
        }
      }

      test("writes min client and leaves out what it does not serve") {
        app {
          val body = client.get("/v1/info") { bearerAuth("good-token") }.bodyAsText()
          assertTrue("\"min_client\":1" in body, body)
          // The card endpoint answers 501 in this build: it is left out, not offered as null.
          assertFalse("cards" in body, body)
        }
      }

      test("needs a token like every other route") {
        app {
          assertEquals(HttpStatusCode.Unauthorized, client.get("/v1/info").status)
        }
      }
    }
}
