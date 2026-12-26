package ee.schimke.terrazzo.core.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.network.HttpEngineFactory
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.session.HaReauthRequiredException
import ee.schimke.terrazzo.core.session.isRefreshTokenRejected
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.isSuccess
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.openid.appauth.AppAuthConfiguration
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues
import net.openid.appauth.TokenResponse
import net.openid.appauth.connectivity.ConnectionBuilder

/**
 * OAuth flow against a Home Assistant instance.
 *
 * HA speaks IndieAuth-flavored OAuth 2.0:
 * - `client_id` is a URL that hosts a `<link rel="redirect_uri">` whitelisting the app's custom
 *   scheme. HA fetches it server-side so the URL has to be reachable from the HA process, not the
 *   app. See [CLIENT_ID] for the current (integration-local) value.
 * - `redirect_uri` is `rcha://auth-callback` (declared in manifest, handled by
 *   `net.openid.appauth.RedirectUriReceiverActivity`).
 * - Authorization endpoint: `{baseUrl}/auth/authorize`
 * - Token endpoint: `{baseUrl}/auth/token` (grant_type = `authorization_code` for the initial
 *   exchange, `refresh_token` for rotation).
 * - No PKCE — HA doesn't support it yet (community.home-assistant.io thread 838269). AppAuth still
 *   launches the auth URL in a Custom Tab, intercepts via the manifest intent filter, and exchanges
 *   the code for tokens over plain HTTPS form-POST.
 *
 * Scoped to the graph — one `AuthorizationService` per process. The refresh token is handed to
 * [TokenVault] for persistence; the access token is returned to the caller and held in memory for
 * the WebSocket connection lifetime.
 *
 * Refresh path: [refreshAccessToken] bypasses AppAuth and posts the `grant_type=refresh_token` form
 * directly through Ktor on top of the shared [HttpEngineFactory] OkHttp engine. That means
 * `RemoteUrlInterceptor` + `LanConnectionPolicyInterceptor` see the request and can rewrite a
 * LAN-only base URL to the instance's public URL when the device is away from home. AppAuth's
 * `performTokenRequest` runs on its own `HttpURLConnection` and can't be re-routed without a
 * heavier `ConnectionBuilder` bridge — initial sign-in still uses that path, but the user is
 * usually on the LAN they just typed the URL for, so it's not a blocker.
 */
@SingleIn(AppScope::class)
@Inject
class HaAuthService(context: Context, httpEngineFactory: HttpEngineFactory) {

  // Allow HTTP for the integration Docker container. AppAuth's
  // default ConnectionBuilder rejects non-HTTPS endpoints at the
  // token-exchange step; HA on 10.0.2.2:8124 is plain HTTP.
  //
  // Built on first use, not with the graph: AppAuth lists the device's browsers as it is
  // constructed, and that can throw (a browser package reporting no signatures, an AppAuth bug some
  // devices and the compose-preview simulator hit). Constructed eagerly, that crashed the first
  // frame; now only a browser sign-in fails, as [BrowserSignInUnavailableException].
  private val lanPolicy by lazy { LanConnectionPolicy(context) }

  private val appAuthLazy: Lazy<Result<AuthorizationService>> = lazy {
    runCatching {
      AuthorizationService(
        context,
        AppAuthConfiguration.Builder()
          .setConnectionBuilder(PolicyConnectionBuilder(lanPolicy))
          .build(),
      )
    }
      .onFailure { Log.w(TAG, "AppAuth unavailable: browser sign-in is off", it) }
  }

  private val appAuthResult: Result<AuthorizationService>
    get() = appAuthLazy.value

  private val appAuth: AuthorizationService
    get() = appAuthResult.getOrElse { throw BrowserSignInUnavailableException(it) }

  /**
   * Whether a browser sign-in can start on this device (see [BrowserSignInUnavailableException]).
   */
  val browserSignInAvailable: Boolean
    get() = appAuthResult.isSuccess

  // Shares the engine (and its interceptor chain) with HaClient /
  // AddonClient so token refresh participates in the same URL-rewrite
  // + LAN-policy gating. Cheap — Ktor reuses the OkHttp dispatcher /
  // connection pool from the engine.
  private val httpClient: HttpClient = HttpClient(httpEngineFactory.engine)

  /**
   * AppAuth's Custom Tab intent for [request]; with no browser to open it in (AppAuth's
   * `ActivityNotFoundException`), a [BrowserSignInUnavailableException].
   */
  private fun authorizationIntent(request: AuthorizationRequest): Intent =
    try {
      appAuth.getAuthorizationRequestIntent(request)
    } catch (e: android.content.ActivityNotFoundException) {
      throw BrowserSignInUnavailableException(e)
    }

  fun close() {
    if (appAuthLazy.isInitialized()) appAuthResult.getOrNull()?.dispose()
    httpClient.close()
  }

  /**
   * Build the pending-intent payload an Activity uses to launch the sign-in flow. Caller invokes
   * `startActivityForResult(intent, REQ_CODE)`; AppAuth fills the result extras so
   * `AuthorizationResponse.fromIntent(data)` works.
   */
  fun prepareAuthIntent(baseUrl: String): Intent {
    val config =
      AuthorizationServiceConfiguration(
        Uri.parse("$baseUrl/auth/authorize"),
        Uri.parse("$baseUrl/auth/token"),
      )
    val request =
      AuthorizationRequest.Builder(
          config,
          CLIENT_ID,
          ResponseTypeValues.CODE,
          Uri.parse(REDIRECT_URI),
        )
        .build()
    return authorizationIntent(request)
  }

  /**
   * The same Custom Tab sign-in for a card design server ([designServerUrl], e.g.
   * `https://ha.coo.ee/designs/v1`): its `/my/oauth/authorize` signs the browser in with GitHub and
   * redirects to [REDIRECT_URI] with a code, which [exchangeCode] turns into the server's device
   * token (the access token). AppAuth adds PKCE (S256) and `state`, which the server requires.
   */
  fun prepareDesignSignInIntent(designServerUrl: String): Intent {
    val origin = designServerUrl.trim().trimEnd('/').removeSuffix("/designs/v1")
    val config =
      AuthorizationServiceConfiguration(
        Uri.parse("$origin/my/oauth/authorize"),
        Uri.parse("$origin/my/oauth/token"),
      )
    val request =
      AuthorizationRequest.Builder(
          config,
          DESIGN_CLIENT_ID,
          ResponseTypeValues.CODE,
          Uri.parse(REDIRECT_URI),
        )
        .build()
    return authorizationIntent(request)
  }

  /**
   * Exchange the authorization code for an access + refresh token. Call after the redirect intent
   * lands in the Activity.
   */
  suspend fun exchangeCode(response: AuthorizationResponse): TokenResponse =
    suspendCancellableCoroutine { cont ->
      val tokenRequest = response.createTokenExchangeRequest()
      appAuth.performTokenRequest(tokenRequest) { tokens, ex ->
        when {
          tokens != null -> cont.resume(tokens)
          ex != null -> cont.resumeWithException(ex)
          else -> cont.resumeWithException(AuthorizationException.GeneralErrors.NETWORK_ERROR)
        }
      }
    }

  /**
   * Mint a fresh access token from a stored refresh token. Used on cold-start auto-resume so the
   * app upgrades from the cache-only stub session to a live one without sending the user back
   * through the Custom Tab. HA usually doesn't rotate the refresh token on this exchange, but if it
   * does the response carries the new one.
   *
   * Goes through the shared OkHttp engine so the request is gated by
   * `LanConnectionPolicyInterceptor` and rewritten to the public URL by `RemoteUrlInterceptor` when
   * the device can't reach the LAN base URL (e.g. cellular, away from home).
   */
  suspend fun refreshAccessToken(
    baseUrl: String,
    refreshToken: String,
    clientId: String = CLIENT_ID,
  ): RefreshedTokens {
    val tokenUrl = "${baseUrl.trim().removeSuffix("/")}/auth/token"
    val response =
      httpClient.submitForm(
        url = tokenUrl,
        formParameters =
          Parameters.build {
            append("grant_type", "refresh_token")
            append("refresh_token", refreshToken)
            append("client_id", clientId)
          },
      )
    val body = response.bodyAsText()
    if (!response.status.isSuccess()) {
      if (isRefreshTokenRejected(response.status.value, body)) {
        // Retrying can't help: the refresh token is gone. The caller signs the user out.
        throw HaReauthRequiredException("HA refused the refresh token: ${response.status} $body")
      }
      error("HA token refresh failed: ${response.status} $body")
    }
    return parseTokenResponse(body)
  }

  /**
   * Whether Home Assistant answers at [baseUrl], before a browser is sent there: throws
   * [HomeNotFoundException], worded for the person, when nothing does or something else does.
   */
  suspend fun checkHome(baseUrl: String) = HomeCheck.check(httpClient, baseUrl)

  /**
   * Signs in to [baseUrl] with a Home Assistant username and password ([HaPasswordLogin]), with no
   * browser: what the connect screen's live demo server ([DEMO_SERVER]) uses, whose gateway only
   * lets its own frontend sign in. The tokens are issued to [passwordClientId], so they refresh
   * only with that `client_id`: the caller records it ([TokenVault.putClientId]). Throws
   * [InvalidCredentialsException] when HA refuses the username or password.
   */
  suspend fun passwordLogin(baseUrl: String, username: String, password: String): RefreshedTokens =
    parseTokenResponse(HaPasswordLogin.login(httpClient, baseUrl, username, password))

  /**
   * Exchanges [code] for tokens where another device's browser did the signing in (the TV app's
   * pairing page): the authorize page went back to [clientId]'s own origin, not to [REDIRECT_URI].
   * The tokens refresh only with that `client_id`, so the caller records it
   * ([TokenVault.putClientId]).
   */
  suspend fun exchangeCode(baseUrl: String, code: String, clientId: String): RefreshedTokens {
    val response =
      httpClient.submitForm(
        url = "${baseUrl.trim().removeSuffix("/")}/auth/token",
        formParameters =
          Parameters.build {
            append("grant_type", "authorization_code")
            append("code", code)
            append("client_id", clientId)
          },
      )
    val body = response.bodyAsText()
    if (!response.status.isSuccess()) error("HA refused the sign-in: ${response.status} $body")
    return parseTokenResponse(body)
  }

  companion object {
    private const val TAG = "HaAuthService"

    /** The public demo Home Assistant: read-only, with a public guest login (`demo` / `demo`). */
    const val DEMO_SERVER = "https://ha-demo.coo.ee"
    const val DEMO_USERNAME = "demo"
    const val DEMO_PASSWORD = "demo"

    /** The `client_id` a [passwordLogin] to [baseUrl] signs in as: the server's own frontend. */
    fun passwordClientId(baseUrl: String): String = HaPasswordLogin.clientId(baseUrl)

    const val CLIENT_ID =
      "https://yschimke.github.io/homeassistant-remotecompose/terrazzo-auth/index.html"
    const val REDIRECT_URI = "rcha://auth-callback"

    /** Who the app is to a card design server's `/my/oauth` sign-in. */
    const val DESIGN_CLIENT_ID = "harc"

    private val tokenJson = Json {
      ignoreUnknownKeys = true
      isLenient = true
    }

    fun parseTokenResponse(body: String): RefreshedTokens {
      val obj: JsonObject = tokenJson.parseToJsonElement(body).jsonObject
      return RefreshedTokens(
        accessToken = obj.stringOrNull("access_token"),
        refreshToken = obj.stringOrNull("refresh_token"),
        expiresInSeconds =
          obj["expires_in"]?.let { (it as? JsonPrimitive)?.content?.toLongOrNull() },
        tokenType = obj.stringOrNull("token_type"),
      )
    }

    private fun JsonObject.stringOrNull(key: String): String? =
      when (val v = this[key]) {
        null,
        JsonNull -> null
        is JsonPrimitive -> v.content
        else -> null
      }
  }
}

/**
 * A browser sign-in can't start here: AppAuth could not list the device's browsers, or there is no
 * browser to open it in ([cause]). The caller reports it; the other ways in (the demos, a password
 * sign-in, an injected test token) still work.
 */
class BrowserSignInUnavailableException(cause: Throwable) :
  IllegalStateException("No browser can sign in on this device", cause)

/**
 * Result of a refresh-token exchange. Fields mirror the OAuth response shape so the call site can
 * read `accessToken` and (optionally) `refreshToken` if HA rotated it.
 */
data class RefreshedTokens(
  val accessToken: String?,
  val refreshToken: String?,
  val expiresInSeconds: Long?,
  val tokenType: String?,
)

/**
 * AppAuth `ConnectionBuilder` that enforces [LanConnectionPolicy] before opening token-exchange
 * connections.
 *
 * Production HA deployments almost always speak HTTPS (via reverse proxy or Nabu Casa), while
 * local-LAN / integration Docker containers may speak plain HTTP. Delegating to
 * [LanConnectionPolicy] ensures plain HTTP is only allowed on private LAN / loopback hosts on a
 * trusted transport, never over public hosts or cellular.
 */
private class PolicyConnectionBuilder(private val policy: LanConnectionPolicy) : ConnectionBuilder {
  override fun openConnection(uri: Uri): HttpURLConnection {
    val raw = uri.toString()
    val verdict = policy.check(raw)
    if (verdict is LanConnectionPolicy.Verdict.Deny) {
      throw IOException("Refusing OAuth token connection: ${verdict.reason}")
    }
    val url = URL(raw)
    val conn = url.openConnection() as HttpURLConnection
    conn.connectTimeout = 15_000
    conn.readTimeout = 10_000
    conn.instanceFollowRedirects = false
    if (conn is HttpsURLConnection) {
      // Defaults are fine for real HTTPS; no custom trust manager.
    }
    return conn
  }
}
