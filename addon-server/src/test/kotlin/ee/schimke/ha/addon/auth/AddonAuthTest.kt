package ee.schimke.ha.addon.auth

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.addon.bridge.HaSupervisorBridge
import ee.schimke.ha.addon.configure
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.runBlocking

val AddonAuthTest by testSuite {
  testFixture {
    object {
      // Never started: the routes under test only read its (empty) state cache.
      val bridge = HaSupervisorBridge("http://ha.invalid", "supervisor-token")

      /**
       * Boots the real add-on module. testApplication's in-memory engine reports a fixed TCP peer
       * address; [peerIsIngress] decides whether that peer is configured as the supervisor ingress
       * proxy, which is how ingress vs direct-port traffic differ on the wire.
       */
      fun authApp(peerIsIngress: Boolean, block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
          application {
            configure(bridge) {
              trustedProxyAddresses =
                if (peerIsIngress) setOf(TEST_PEER) else setOf(SUPERVISOR_INGRESS_ADDRESS)
              tokenValidator = validator
            }
          }
          block()
        }

      fun closeBridge() = runBlocking { bridge.close() }
    }
  }
    .closeWith { closeBridge() }
    .asContextForEach {
      test("ingress proxy needs no token") {
        authApp(peerIsIngress = true) {
          val response =
            client.get("/v1/snapshot") { header("X-Ingress-Path", "/api/hassio_ingress/abc") }
          assertEquals(HttpStatusCode.OK, response.status)
          assertTrue(response.bodyAsText().contains("\"states\""))
        }
      }

      test("direct request without token is rejected") {
        authApp(peerIsIngress = false) {
          val response = client.get("/v1/snapshot")
          assertEquals(HttpStatusCode.Unauthorized, response.status)
          assertTrue(response.headers[HttpHeaders.WWWAuthenticate]!!.startsWith("Bearer"))
          // The route never ran: no snapshot leaked alongside the 401.
          assertEquals("""{"error":"missing bearer token"}""", response.bodyAsText())
        }
      }

      test("ingress header alone does not authenticate") {
        authApp(peerIsIngress = false) {
          // X-Ingress-Path / X-Forwarded-For are client-controlled on the direct port.
          val response =
            client.get("/v1/snapshot") {
              header("X-Ingress-Path", "/api/hassio_ingress/abc")
              header("X-Forwarded-For", SUPERVISOR_INGRESS_ADDRESS)
            }
          assertEquals(HttpStatusCode.Unauthorized, response.status)
        }
      }

      test("direct request with valid token is accepted") {
        authApp(peerIsIngress = false) {
          val response = client.get("/v1/snapshot") { bearerAuth("good-token") }
          assertEquals(HttpStatusCode.OK, response.status)
        }
      }

      test("direct request with invalid token is rejected") {
        authApp(peerIsIngress = false) {
          val response = client.get("/v1/snapshot") { bearerAuth("stolen-or-made-up") }
          assertEquals(HttpStatusCode.Unauthorized, response.status)
          // Not a bearer scheme at all.
          assertEquals(
            HttpStatusCode.Unauthorized,
            client
              .get("/v1/snapshot") { header(HttpHeaders.Authorization, "Basic Z29vZC10b2tlbg==") }
              .status,
          )
        }
      }

      test("health probes stay public") {
        authApp(peerIsIngress = false) {
          assertEquals(HttpStatusCode.OK, client.get("/healthz").status)
          assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/readyz").status)
        }
      }

      test("unavailable validator fails closed") {
        testApplication {
          application {
            configure(bridge) {
              trustedProxyAddresses = emptySet()
              tokenValidator = TokenValidator { TokenCheck.Unavailable }
            }
          }
          val response = client.get("/v1/snapshot") { bearerAuth("good-token") }
          assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        }
      }

      test("stream without token is refused before upgrade") {
        authApp(peerIsIngress = false) {
          val ws = createClient { install(WebSockets) }
          assertFailsWith<Exception> { ws.webSocket("/v1/stream") { incoming.receive() } }
        }
      }

      test("stream with valid token connects") {
        authApp(peerIsIngress = false) {
          val ws = createClient { install(WebSockets) }
          ws.webSocket("/v1/stream", request = { bearerAuth("good-token") }) {
            val first = incoming.receive() as Frame.Text
            assertEquals("""{"type":"ready"}""", first.readText())
          }
        }
      }

      test("stream through ingress connects") {
        authApp(peerIsIngress = true) {
          val ws = createClient { install(WebSockets) }
          ws.webSocket("/v1/stream") {
            val first = incoming.receive() as Frame.Text
            assertEquals("""{"type":"ready"}""", first.readText())
          }
        }
      }

      test("parses bearer headers") {
        assertEquals("abc", bearerToken("Bearer abc"))
        assertEquals("abc", bearerToken("bearer   abc"))
        assertEquals(null, bearerToken("Bearer "))
        assertEquals(null, bearerToken("Basic abc"))
        assertEquals(null, bearerToken(null))
        assertEquals(SUPERVISOR_INGRESS_ADDRESS, normalizeAddress("::ffff:172.30.32.2"))
      }

      test("ha token validator asks core with the callers token") { execution ->
        execution.testScope.run {
          val seen = mutableListOf<String?>()
          val http =
            HttpClient(
              MockEngine { request ->
                seen += request.headers[HttpHeaders.Authorization]
                assertEquals("http://homeassistant:8123/api/", request.url.toString())
                when (request.headers[HttpHeaders.Authorization]) {
                  "Bearer good-token" ->
                    respond("""{"message":"API running."}""", HttpStatusCode.OK, JSON)
                  "Bearer boom" -> respond("", HttpStatusCode.BadGateway)
                  else ->
                    respond("""{"message":"401: Unauthorized"}""", HttpStatusCode.Unauthorized)
                }
              },
            )
          val validator = HaTokenValidator(http) { "http://homeassistant:8123" }
          assertEquals(TokenCheck.Valid, validator.validate("good-token"))
          assertEquals(TokenCheck.Invalid, validator.validate("bad-token"))
          assertEquals(TokenCheck.Unavailable, validator.validate("boom"))
          assertEquals<List<String?>>(
            listOf("Bearer good-token", "Bearer bad-token", "Bearer boom"),
            seen,
          )
          assertEquals(
            TokenCheck.Unavailable,
            HaTokenValidator(http) { null }.validate("good-token"),
          )
        }
      }

      test("caches only positive results for the ttl") { execution ->
        execution.testScope.run {
          val time = TestTimeSource()
          var calls = 0
          val cached =
            CachingTokenValidator(
              TokenValidator {
                calls++
                if (it == "good-token") TokenCheck.Valid else TokenCheck.Invalid
              },
              ttl = 60.seconds,
              timeSource = time,
            )
          assertEquals(TokenCheck.Valid, cached.validate("good-token"))
          assertEquals(TokenCheck.Valid, cached.validate("good-token"))
          assertEquals(1, calls)
          assertEquals(TokenCheck.Invalid, cached.validate("bad-token"))
          assertEquals(TokenCheck.Invalid, cached.validate("bad-token"))
          assertEquals(3, calls)
          time += 61.seconds
          assertEquals(TokenCheck.Valid, cached.validate("good-token"))
          assertEquals(4, calls)
        }
      }

      test("discovers core url from supervisor") { execution ->
        execution.testScope.run {
          fun supervisor(body: String) =
            HttpClient(
              MockEngine { request ->
                assertEquals("http://supervisor/core/info", request.url.toString())
                assertEquals("Bearer supervisor-token", request.headers[HttpHeaders.Authorization])
                respond(body, HttpStatusCode.OK, JSON)
              },
            )
          val plain = supervisor("""{"result":"ok","data":{"port":8124,"ssl":false}}""")
          assertEquals("http://homeassistant:8124", SupervisorCoreUrl(plain, "supervisor-token")())
          val tls = supervisor("""{"result":"ok","data":{"port":8123,"ssl":true}}""")
          assertEquals(null, SupervisorCoreUrl(tls, "supervisor-token")())
        }
      }
    }
}

/** The peer address testApplication's in-memory engine reports for every call. */
private const val TEST_PEER = "localhost"

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

private val validTokens = setOf("good-token")

private val validator = TokenValidator {
  if (it in validTokens) TokenCheck.Valid else TokenCheck.Invalid
}
