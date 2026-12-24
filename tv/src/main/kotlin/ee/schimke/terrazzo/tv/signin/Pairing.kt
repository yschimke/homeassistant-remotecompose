package ee.schimke.terrazzo.tv.signin

import ee.schimke.terrazzo.discovery.HaInstance
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Where signing in from a phone stands, for the TV to show. */
sealed interface PairingStage {
  /** Nobody has opened the page yet. */
  data object Waiting : PairingStage

  /** A phone has the page open. */
  data object Choosing : PairingStage

  /** The phone is on Home Assistant's own sign-in page at [home]. */
  data class SigningIn(val home: String) : PairingStage

  data object Done : PairingStage
}

/** What a request to the pairing page is answered with. */
sealed interface PairingAnswer {
  /** The page asking for the code shown on the TV; [wrong] when the one given wasn't it. */
  data class AskCode(val wrong: Boolean) : PairingAnswer

  /** The page to pick a home on, with what went wrong with the last one. */
  data class Choose(
    val code: String,
    val homes: List<HaInstance>,
    val typed: String = "",
    val problem: String? = null,
  ) : PairingAnswer

  /** On to Home Assistant's sign-in page. */
  data class SignIn(val url: String) : PairingAnswer

  data object Done : PairingAnswer
}

/** Why the address given can't be used; [message] is for the person. */
class PairingProblem(message: String) : Exception(message)

/**
 * Signing the TV in with a phone's browser: a TV has none, and a remote is no way to type a
 * password. The TV shows a QR code for a page it serves on the home network; the phone picks the
 * home there, signs in on Home Assistant's own page, and Home Assistant sends it back here with a
 * one-time code the TV swaps for its tokens. The password never reaches the TV.
 *
 * Home Assistant takes the page's own address as the `client_id`, since the redirect stays on the
 * same host and port (IndieAuth, which Home Assistant's authorize page follows).
 *
 * Only someone who can see the TV can start: every page but the last asks for the [code] on it. The
 * last, [callback], is let in by the unguessable `state` that a started sign-in carries.
 */
class Pairing(
  /** The homes found on the network. */
  private val homes: () -> List<HaInstance>,
  /** Checks an address the TV is about to use; throws [PairingProblem] when it can't. */
  private val check: suspend (home: String) -> Unit,
  private val random: SecureRandom = SecureRandom(),
  /** Swaps Home Assistant's one-time code for tokens and keeps them. */
  private val signIn: suspend (home: String, code: String, clientId: String) -> Unit,
) {
  private val _code = MutableStateFlow(newCode())

  /** The code on the TV: six digits, so it can be typed too. Replaced after wrong guesses. */
  val code: StateFlow<String> = _code.asStateFlow()

  private val _stage = MutableStateFlow<PairingStage>(PairingStage.Waiting)
  val stage: StateFlow<PairingStage> = _stage.asStateFlow()

  private class Started(val state: String, val home: String, val clientId: String)

  private var started: Started? = null
  private var wrong = 0

  /** `GET /`: the page the QR code opens. */
  @Synchronized
  fun open(code: String?): PairingAnswer {
    refuse(code)?.let {
      return it
    }
    _stage.update { if (it == PairingStage.Waiting) PairingStage.Choosing else it }
    return PairingAnswer.Choose(this.code.value, homes())
  }

  /** `GET /start`: sign in to [address], with this page at [origin] to come back to. */
  suspend fun start(code: String?, address: String?, origin: String): PairingAnswer {
    refuse(code)?.let {
      return it
    }
    val typed = address.orEmpty().trim()
    val home =
      try {
        homeAddress(typed).also { check(it) }
      } catch (e: PairingProblem) {
        return PairingAnswer.Choose(this.code.value, homes(), typed, e.message)
      }
    val clientId = "$origin/"
    val state = token()
    synchronized(this) { started = Started(state, home, clientId) }
    _stage.value = PairingStage.SigningIn(home)
    return PairingAnswer.SignIn(
      "$home/auth/authorize?response_type=code&client_id=${clientId.encoded()}" +
        "&redirect_uri=${"$origin/callback".encoded()}&state=$state",
    )
  }

  /** `GET /callback`: back from Home Assistant, with its one-time [homeCode] when it said yes. */
  suspend fun callback(state: String?, homeCode: String?): PairingAnswer {
    val mine =
      synchronized(this) {
        started?.takeIf { state != null && same(it.state, state) }?.also { started = null }
      } ?: return PairingAnswer.AskCode(wrong = false)
    val problem =
      if (homeCode.isNullOrEmpty()) "Home Assistant didn't sign you in. Try again."
      else
        try {
          signIn(mine.home, homeCode, mine.clientId)
          _stage.value = PairingStage.Done
          return PairingAnswer.Done
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          "The TV couldn't finish signing in. Try again."
        }
    _stage.value = PairingStage.Choosing
    return PairingAnswer.Choose(code.value, homes(), mine.home, problem)
  }

  /** The answer to a request without the TV's code, or null when it has it. */
  @Synchronized
  private fun refuse(given: String?): PairingAnswer? {
    val typed = given?.filterNot { it.isWhitespace() || it == '-' }.orEmpty()
    if (typed.isEmpty()) return PairingAnswer.AskCode(wrong = false)
    if (same(code.value, typed)) {
      wrong = 0
      return null
    }
    // A million codes and a handful of guesses at each: guessing gets nowhere.
    if (++wrong >= MAX_WRONG) {
      wrong = 0
      _code.value = newCode()
    }
    return PairingAnswer.AskCode(wrong = true)
  }

  private fun newCode(): String = random.nextInt(1_000_000).toString().padStart(6, '0')

  private fun token(): String =
    ByteArray(24).also(random::nextBytes).joinToString("") { "%02x".format(it) }

  private fun same(a: String, b: String) =
    MessageDigest.isEqual(a.encodeToByteArray(), b.encodeToByteArray())

  private fun String.encoded(): String = URLEncoder.encode(this, "UTF-8")

  private companion object {
    const val MAX_WRONG = 5
  }
}

/**
 * The address of the home as typed on the phone, as the app keeps it: `http://` when no scheme was
 * given, and only the scheme, host and port, so a pasted dashboard link works.
 */
internal fun homeAddress(typed: String): String {
  val text = typed.trim()
  if (text.isEmpty()) throw PairingProblem("Enter your Home Assistant's address.")
  val uri = runCatching { java.net.URI(if ("://" in text) text else "http://$text") }.getOrNull()
  val scheme = uri?.scheme?.lowercase()
  val host = uri?.host
  if (host.isNullOrEmpty() || (scheme != "http" && scheme != "https"))
    throw PairingProblem(
      "That isn't an address. Try something like http://homeassistant.local:8123.",
    )
  return if (uri.port == -1) "$scheme://$host" else "$scheme://$host:${uri.port}"
}
