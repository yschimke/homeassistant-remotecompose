package ee.schimke.terrazzo.tv.signin

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.discovery.HaInstance
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

private const val TV = "http://192.168.1.20:40000"
private const val HOME = "http://homeassistant.local:8123"

val PairingTest by testSuite {
  testFixture {
    object {
      val signedIn = mutableListOf<Triple<String, String, String>>()

      var refuse = false

      val pairing =
        Pairing(
          homes = { listOf(HaInstance("Home", HOME)) },
          check = { if ("nowhere" in it) throw PairingProblem("The TV can't reach it.") },
          signIn = { home, code, client ->
            if (refuse) error("refused")
            signedIn += Triple(home, code, client)
          },
        )

      val code
        get() = pairing.code.value

      suspend fun started(address: String = HOME): String {
        val url = assertIs<PairingAnswer.SignIn>(pairing.start(code, address, TV)).url
        return url.substringAfter("&state=")
      }
    }
  } asContextForEach
    {
      test("a phone signs the tv in") { execution ->
        execution.testScope.run {
          assertEquals(PairingStage.Waiting, pairing.stage.value)
          val choose = assertIs<PairingAnswer.Choose>(pairing.open(code))
          assertEquals(HOME, choose.homes.single().baseUrl)
          assertEquals(PairingStage.Choosing, pairing.stage.value)

          val url = assertIs<PairingAnswer.SignIn>(pairing.start(code, HOME, TV)).url
          assertEquals(PairingStage.SigningIn(HOME), pairing.stage.value)
          assertEquals(
            "$HOME/auth/authorize?response_type=code" +
              "&client_id=http%3A%2F%2F192.168.1.20%3A40000%2F" +
              "&redirect_uri=http%3A%2F%2F192.168.1.20%3A40000%2Fcallback",
            url.substringBefore("&state="),
          )

          assertEquals(
            PairingAnswer.Done,
            pairing.callback(url.substringAfter("&state="), "one-time"),
          )
          assertEquals(PairingStage.Done, pairing.stage.value)
          assertEquals(listOf(Triple(HOME, "one-time", "$TV/")), signedIn)
        }
      }

      test("nothing happens without the code on the tv") { execution ->
        execution.testScope.run {
          assertEquals(PairingAnswer.AskCode(wrong = false), pairing.open(null))
          val wrong = if (code == "000000") "000001" else "000000"
          assertEquals(PairingAnswer.AskCode(wrong = true), pairing.open(wrong))
          assertEquals(PairingAnswer.AskCode(wrong = true), pairing.start(wrong, HOME, TV))
          assertEquals(PairingStage.Waiting, pairing.stage.value)
        }
      }

      test("the code may be typed as it is shown") {
        assertIs<PairingAnswer.Choose>(pairing.open(" ${code.take(3)} ${code.drop(3)} "))
      }

      test("guessing renews the code") {
        val first = code
        val wrong = if (first == "000000") "000001" else "000000"
        repeat(4) { pairing.open(wrong) }
        assertEquals(first, code)
        pairing.open(wrong)
        assertNotEquals(first, code)
      }

      test("a sign in the tv did not start is refused") { execution ->
        execution.testScope.run {
          assertEquals(PairingAnswer.AskCode(wrong = false), pairing.callback("made-up", "code"))
          assertEquals(PairingAnswer.AskCode(wrong = false), pairing.callback(null, "code"))
          val state = started()
          pairing.callback(state, "one-time")
          assertEquals(PairingAnswer.AskCode(wrong = false), pairing.callback(state, "again"))
          assertEquals(1, signedIn.size)
        }
      }

      test("what went wrong is told on the phone") { execution ->
        execution.testScope.run {
          val unreachable = assertIs<PairingAnswer.Choose>(pairing.start(code, "nowhere.lan", TV))
          assertEquals("The TV can't reach it.", unreachable.problem)
          assertEquals("nowhere.lan", unreachable.typed)

          val declined = assertIs<PairingAnswer.Choose>(pairing.callback(started(), null))
          assertEquals("Home Assistant didn't sign you in. Try again.", declined.problem)

          refuse = true
          val failed = assertIs<PairingAnswer.Choose>(pairing.callback(started(), "one-time"))
          assertEquals("The TV couldn't finish signing in. Try again.", failed.problem)
          assertEquals(PairingStage.Choosing, pairing.stage.value)
        }
      }

      test("an address is read as people type it") {
        assertEquals("http://homeassistant.local:8123", homeAddress(" homeassistant.local:8123 "))
        assertEquals("http://192.168.1.5:8123", homeAddress("192.168.1.5:8123/lovelace/0?edit=1"))
        assertEquals("https://ha.example", homeAddress("HTTPS://ha.example/"))
        for (bad in
          listOf("", "ftp://ha.example", "javascript://x", "http://", "my home")) assertFailsWith<
          PairingProblem,
        >(
          bad,
        ) {
          homeAddress(bad)
        }
      }
    }
}
