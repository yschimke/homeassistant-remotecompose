package ee.schimke.ha.embed

import ee.schimke.ha.design.Sha256
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * How Home Assistant knows an app. Home Assistant registers no apps: the [clientId] is a web page
 * of the app's, shown to the person as who is asking, and Home Assistant sends its answer to
 * [redirectUri] only when that is on the same site or the page names it:
 * ```html
 * <link rel="redirect_uri" href="myapp://home-assistant">
 * ```
 */
data class AppIdentity(val clientId: String, val redirectUri: String)

/**
 * Shows a person Home Assistant's own sign-in page, so the app never sees a password, and brings
 * back where it ended. One for each platform: [HomePlatform.browser].
 */
interface SignInBrowser {
  /** The identity this browser signs in with, for an app that asked for [app]. */
  fun identity(app: AppIdentity): AppIdentity = app

  /**
   * Opens [url] and waits for the page that starts with [redirectUri], which it returns, or null
   * when the person came back without one.
   */
  suspend fun authorize(url: String, redirectUri: String): String?

  /**
   * An answer that arrived while the app wasn't running: the system may end it while the person is
   * in the browser. Given once.
   */
  suspend fun returned(): String? = null
}

/** Where the app is signed in. Its text leaves out the credential, so a log can't hold it. */
class HomeAccount
internal constructor(
  /** Where the person signed in. */
  val server: HomeAddress,
  /** Its address from anywhere, when Home Assistant has one. */
  val publicAddress: HomeAddress?,
  internal val refreshToken: String,
) {
  /** Where to look for it, best first: a secure address needs no trust in the network. */
  internal val addresses: List<HomeAddress>
    get() = listOfNotNull(publicAddress, server).distinct().sortedByDescending { it.isSecure }

  override fun toString(): String = "HomeAccount($server)"
}

/** Home Assistant ended the sign-in: the person has to do it again. */
class SignInExpiredException : IllegalStateException("Sign in to Home Assistant again")

/** A sign-in that didn't finish: [message] is for the person. */
class SignInException(message: String) : IllegalStateException(message)

/**
 * Signs an app in to a person's Home Assistant and keeps it signed in, by Home Assistant's own
 * OAuth with a code challenge (PKCE). The refresh token is the only thing kept, in [secrets].
 *
 * The Home Assistant companion app offers other apps no sign-in of its own, so each app asks for
 * itself, once.
 */
class HomeSignIn(
  app: AppIdentity,
  private val browser: SignInBrowser,
  private val secrets: SecretStore,
  private val http: HttpClient,
  private val clock: Clock = Clock.System,
) {
  private val identity = browser.identity(app)
  private val mutex = Mutex()
  private val current = MutableStateFlow<HomeAccount?>(null)
  private var access: Access? = null

  /** The home the app is signed in to, or null. [restore] reads it at start. */
  val account: StateFlow<HomeAccount?> = current.asStateFlow()

  private class Access(val token: String, val until: Instant)

  /** Reads the saved sign-in, or finishes one the system interrupted. Asks nothing of the home. */
  suspend fun restore() {
    browser.returned()?.let { answer ->
      val pending = secrets.read(PENDING)?.let { decode<Pending>(it) }
      if (pending != null) return finish(pending, answer)
    }
    val saved = secrets.read(ACCOUNT)?.let { decode<Saved>(it) } ?: return
    val server = HomeAddress.parse(saved.server) ?: return
    current.value =
      HomeAccount(server, saved.publicAddress?.let(HomeAddress::parse), saved.refreshToken)
  }

  /**
   * Asks the person to sign in to [server]. Returns false when they turned back.
   *
   * @throws SignInException when Home Assistant refuses or can't be reached.
   */
  suspend fun signIn(server: HomeAddress): Boolean {
    val pending = Pending(server.value, secret(), secret())
    // Kept, and not only held: the answer may come to a new process.
    secrets.write(PENDING, json.encodeToString(Pending.serializer(), pending))
    val url =
      URLBuilder("$server/auth/authorize")
        .apply {
          parameters.append("response_type", "code")
          parameters.append("client_id", identity.clientId)
          parameters.append("redirect_uri", identity.redirectUri)
          parameters.append("state", pending.state)
          parameters.append("code_challenge", challenge(pending.verifier))
          parameters.append("code_challenge_method", "S256")
        }
        .buildString()
    val answer = browser.authorize(url, identity.redirectUri) ?: return false
    finish(pending, answer)
    return true
  }

  private suspend fun finish(pending: Pending, answer: String) {
    val query = runCatching { Url(answer).parameters }.getOrNull()
    // Someone else's answer: a page can send the app any address it likes.
    if (query?.get("state") != pending.state) {
      throw SignInException("That sign-in wasn't started here. Try again.")
    }
    // Once only, whatever comes of it.
    secrets.write(PENDING, null)
    val code = query["code"] ?: throw SignInException("Home Assistant didn't allow the sign-in.")
    val server = HomeAddress.parse(pending.server) ?: throw SignInException("Try again.")
    val answered =
      try {
        token(server, "authorization_code", "code" to code, "code_verifier" to pending.verifier)
      } catch (e: SignInExpiredException) {
        throw SignInException("Home Assistant didn't accept the sign-in. Try again.")
      }
    val refresh =
      answered.refreshToken ?: throw SignInException("Home Assistant's answer wasn't complete.")
    mutex.withLock {
      save(HomeAccount(server, null, refresh))
      access = answered.access
    }
  }

  /**
   * A token for Home Assistant at [address], fetched anew when the last is about to end.
   *
   * @throws SignInExpiredException when Home Assistant no longer knows the sign-in, which is then
   *   forgotten. Any other failure leaves it.
   */
  suspend fun accessToken(address: HomeAddress? = null): String = mutex.withLock {
    val account = current.value ?: throw SignInExpiredException()
    access
      ?.takeIf { it.until - clock.now() > MARGIN }
      ?.let {
        return@withLock it.token
      }
    try {
      val answered =
        token(
          address ?: account.addresses.first(),
          "refresh_token",
          "refresh_token" to account.refreshToken,
        )
      // Home Assistant keeps a refresh token for its life today; keep a new one if it sends one.
      answered.refreshToken
        ?.takeIf { it != account.refreshToken }
        ?.let { save(HomeAccount(account.server, account.publicAddress, it)) }
      access = answered.access
      answered.access.token
    } catch (e: SignInExpiredException) {
      forget()
      throw e
    }
  }

  /** Drops the token in hand, so the next is fetched: for one Home Assistant refused. */
  suspend fun refuse(token: String) = mutex.withLock { if (access?.token == token) access = null }

  /** Keeps the home's address from anywhere, which only a connected client can ask for. */
  suspend fun learnPublicAddress(address: HomeAddress?) = mutex.withLock {
    val account = current.value ?: return@withLock
    if (address != null && address != account.publicAddress) {
      save(HomeAccount(account.server, address, account.refreshToken))
    }
  }

  /**
   * Signs out here, and in Home Assistant when it can be reached.
   *
   * Runs to its end even when cancelled: the screen that asked often goes as soon as the app is
   * signed out here, before Home Assistant has answered.
   */
  suspend fun signOut() = withContext(NonCancellable) { signOutEverywhere() }

  private suspend fun signOutEverywhere() {
    val account = mutex.withLock { current.value.also { forget() } } ?: return
    withTimeoutOrNull(REVOKE_TIMEOUT) {
      for (address in account.addresses) {
        try {
          val response =
            http.submitForm(
              "$address/auth/token",
              parameters {
                append("action", "revoke")
                append("token", account.refreshToken)
              },
            )
          if (response.status.isSuccess()) break
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // Signed out here all the same; the person's Home Assistant profile lists the rest.
        }
      }
    }
  }

  private suspend fun save(account: HomeAccount) {
    val saved = Saved(account.server.value, account.publicAddress?.value, account.refreshToken)
    secrets.write(ACCOUNT, json.encodeToString(Saved.serializer(), saved))
    current.value = account
  }

  private suspend fun forget() {
    withContext(NonCancellable) { secrets.write(ACCOUNT, null) }
    access = null
    current.value = null
  }

  private class Answer(val access: Access, val refreshToken: String?)

  private suspend fun token(
    server: HomeAddress,
    grant: String,
    vararg extra: Pair<String, String>,
  ): Answer {
    val response =
      http.submitForm(
        "$server/auth/token",
        parameters {
          append("grant_type", grant)
          append("client_id", identity.clientId)
          extra.forEach { (name, value) -> append(name, value) }
        },
      )
    val body = runCatching {
      json.parseToJsonElement(response.bodyAsText()) as JsonObject
    }
      .getOrNull()
    fun text(name: String) = (body?.get(name) as? JsonPrimitive)?.contentOrNull
    if (!response.status.isSuccess()) {
      // Only Home Assistant's own refusal ends a sign-in: a proxy's error page says nothing of it.
      if (response.status.value in REFUSALS && text("error") in REFUSED) {
        throw SignInExpiredException()
      }
      throw SignInException("Home Assistant can't sign you in right now.")
    }
    val access =
      text("access_token")?.takeIf { it.isNotBlank() }
        ?: throw SignInException("There is no Home Assistant at $server.")
    val seconds = (body?.get("expires_in") as? JsonPrimitive)?.longOrNull ?: 0
    return Answer(Access(access, clock.now() + seconds.seconds), text("refresh_token"))
  }

  @Serializable private class Pending(val server: String, val state: String, val verifier: String)

  @Serializable
  private class Saved(
    val server: String,
    val publicAddress: String? = null,
    val refreshToken: String,
  )

  private inline fun <reified T> decode(text: String): T? = runCatching {
    json.decodeFromString<T>(text)
  }
    .getOrNull()

  internal companion object {
    private const val ACCOUNT = "account"
    private const val PENDING = "pending"
    private val MARGIN = 1.minutes
    private val REVOKE_TIMEOUT = 5.seconds
    private val REFUSALS = listOf(400, 401, 403)
    private val REFUSED = listOf("invalid_grant", "invalid_request", "access_denied")
    private val json = Json { ignoreUnknownKeys = true }

    /** 244 random bits from the platform's secure source, in characters a URL can hold. */
    @OptIn(ExperimentalUuidApi::class)
    private fun secret(): String = Uuid.random().toHexString() + Uuid.random().toHexString()

    /** The verifier's SHA-256 in URL-safe base 64, without padding (RFC 7636). */
    internal fun challenge(verifier: String): String =
      Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode(Sha256.hex(verifier.encodeToByteArray()).hexToByteArray())
  }
}
