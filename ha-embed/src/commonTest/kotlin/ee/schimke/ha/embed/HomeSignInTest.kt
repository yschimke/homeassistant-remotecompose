package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.Url
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

private val app = AppIdentity("https://example.com/app/", "myapp://home-assistant")
private val home = HomeAddress.parse("https://home.example.com")!!

/** Home Assistant's `/auth/token`, and a browser that says yes. */
private class Fake(var status: HttpStatusCode = HttpStatusCode.OK, var refusal: String? = null) :
  SignInBrowser, Clock {
  val asked = mutableListOf<Parameters>()
  val opened = mutableListOf<Url>()
  var time = Instant.fromEpochSeconds(1_800_000_000)
  var answer: (Url) -> String? = {
    "myapp://home-assistant?code=abc&state=${it.parameters["state"]}"
  }
  var late: String? = null
  var beforeAnswer: suspend () -> Unit = {}
  val secrets = InMemorySecretStore()
  private val http =
    HttpClient(
      mockHome { request ->
        beforeAnswer()
        asked += (request.body as FormDataContent).formData
        val body =
          refusal?.let { """{"error":"$it"}""" }
            ?: """{"access_token":"t${asked.size}","refresh_token":"r","expires_in":1800}"""
        respond(if (status == HttpStatusCode.BadGateway) "<html>" else body, status)
      },
    )

  fun signIn() = HomeSignIn(app, this, secrets, http, this)

  override fun now() = time

  override suspend fun authorize(url: String, redirectUri: String): String? {
    opened += Url(url)
    return answer(Url(url))
  }

  override suspend fun returned(): String? = late.also { late = null }
}

val HomeSignInTest by testSuite {
  test("a sign-in proves who started it and is kept") {
    val fake = Fake()
    val signIn = fake.signIn()
    assertTrue(signIn.signIn(home))
    val page = fake.opened.single()
    assertEquals("home.example.com", page.host)
    assertEquals(app.clientId, page.parameters["client_id"])
    val exchange = fake.asked.single()
    assertEquals("abc", exchange["code"])
    assertEquals(
      page.parameters["code_challenge"],
      HomeSignIn.challenge(exchange["code_verifier"]!!),
    )
    assertEquals("t1", signIn.accessToken())

    val later = fake.signIn().apply { restore() }
    assertEquals(home, later.account.value?.server)
  }

  // RFC 7636, appendix B.
  test("the challenge is the standard's") {
    assertEquals(
      "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
      HomeSignIn.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
    )
  }

  test("a token is fetched again when it is about to end") {
    val fake = Fake()
    val signIn = fake.signIn().apply { signIn(home) }
    assertEquals("t1", signIn.accessToken())
    fake.time += 29.minutes + 30.minutes
    assertEquals("t2", signIn.accessToken())
    assertEquals("refresh_token", fake.asked.last()["grant_type"])
  }

  test("an answer that was started elsewhere is refused") {
    val fake = Fake().apply { answer = { "myapp://home-assistant?code=abc&state=other" } }
    assertFailsWith<SignInException> { fake.signIn().signIn(home) }
    assertTrue(fake.asked.isEmpty())
  }

  test("turning back leaves the app signed out") {
    val fake = Fake().apply { answer = { null } }
    val signIn = fake.signIn()
    assertFalse(signIn.signIn(home))
    assertNull(signIn.account.value)
  }

  test("an answer to an app that was closed meanwhile finishes the sign-in") {
    val fake = Fake().apply { answer = { null } }
    fake.signIn().signIn(home)
    val state = fake.opened.single().parameters["state"]
    fake.late = "myapp://home-assistant?code=abc&state=$state"
    val restarted = fake.signIn().apply { restore() }
    assertEquals(home, restarted.account.value?.server)
  }

  test("a refusal by Home Assistant signs out") {
    val fake = Fake()
    val signIn = fake.signIn().apply { signIn(home) }
    fake.time += 60.minutes
    fake.status = HttpStatusCode.BadRequest
    fake.refusal = "invalid_grant"
    assertFailsWith<SignInExpiredException> { signIn.accessToken() }
    assertNull(signIn.account.value)
    assertNull(fake.signIn().apply { restore() }.account.value)
  }

  test("a proxy's error page doesn't") {
    val fake = Fake()
    val signIn = fake.signIn().apply { signIn(home) }
    fake.time += 60.minutes
    fake.status = HttpStatusCode.BadGateway
    assertFailsWith<SignInException> { signIn.accessToken() }
    assertEquals(home, signIn.account.value?.server)
  }

  test("signing out forgets the token here and there") {
    val fake = Fake()
    val signIn = fake.signIn().apply { signIn(home) }
    signIn.signOut()
    assertEquals("revoke", fake.asked.last()["action"])
    assertNull(fake.signIn().apply { restore() }.account.value)
  }

  test("signing out reaches Home Assistant when the screen that asked has gone") {
    val fake = Fake()
    val signIn = fake.signIn().apply { signIn(home) }
    val screen = launch(start = CoroutineStart.LAZY) { signIn.signOut() }
    fake.beforeAnswer = {
      screen.cancel()
      yield()
    }
    screen.join()
    assertEquals("revoke", fake.asked.last()["action"])
  }

  test("a home's public address is tried before its local one") {
    val fake = Fake()
    val signIn = fake.signIn()
    signIn.signIn(HomeAddress.parse("http://10.0.0.2:8123")!!)
    signIn.learnPublicAddress(home)
    assertEquals(
      listOf("https://home.example.com", "http://10.0.0.2:8123"),
      fake.signIn().apply { restore() }.account.value?.addresses?.map { it.value },
    )
  }
}
