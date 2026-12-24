package ee.schimke.terrazzo.automotive

import android.os.Build
import dev.zacsweers.metro.Inject
import ee.schimke.terrazzo.car.CarHome
import ee.schimke.terrazzo.core.auth.HaAuthService
import ee.schimke.terrazzo.core.auth.InvalidCredentialsException
import ee.schimke.terrazzo.core.auth.TokenVault
import ee.schimke.terrazzo.core.cache.OfflineCache
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import java.net.URI
import kotlinx.coroutines.CancellationException

/**
 * Signing in and out in a car, which has no browser to do it in: with Home Assistant's own form.
 */
@Inject
class CarSignIn(
  private val auth: HaAuthService,
  private val tokenVault: TokenVault,
  private val offlineCache: OfflineCache,
  private val preferences: PreferencesStore,
  private val remoteUrls: RemoteUrlStore,
  private val policy: LanConnectionPolicy,
  private val home: CarHome,
) {
  /** Why [address] can't be connected to from here, or null when it can. */
  fun problemWith(address: String): String? =
    when (val verdict = policy.check(address)) {
      LanConnectionPolicy.Verdict.Allow -> null
      is LanConnectionPolicy.Verdict.Deny -> verdict.reason
    }

  /** Signs in to [address]. Returns what went wrong in words, or null when it is done. */
  suspend fun signIn(address: String, username: String, password: String): String? {
    val tokens =
      try {
        auth.passwordLogin(address, username, password)
      } catch (e: CancellationException) {
        throw e
      } catch (e: InvalidCredentialsException) {
        return e.message
      } catch (_: Exception) {
        return "Can't sign in at $address. Check the address, and that the account doesn't use " +
          "two-factor sign-in, which works only on the phone."
      }
    val refresh = tokens.refreshToken ?: return "Home Assistant didn't complete the sign-in."
    tokenVault.put(address, refresh)
    tokenVault.putClientId(address, HaAuthService.passwordClientId(address))
    preferences.setDemoMode(false)
    offlineCache.setLastInstance(address)
    home.signInChanged()
    return null
  }

  /** Deletes the sign-in and everything kept of the home, or leaves the demo. */
  suspend fun signOut() {
    preferences.setDemoMode(false)
    preferences.clearLastViewedDashboard()
    preferences.clearSelectedDashboardUrls()
    offlineCache.lastInstance()?.let { baseUrl ->
      tokenVault.clear(baseUrl)
      offlineCache.clearInstance(baseUrl)
      remoteUrls.clear(baseUrl)
    }
    home.signInChanged()
  }
}

/**
 * [typed] as a Home Assistant address, or null when it isn't one: a bare host is `https`, as an
 * address reached from the road is, unless it can only be on the home's own network.
 */
internal fun homeAddress(typed: String): String? {
  val text = typed.trim().trimEnd('/')
  if (text.isEmpty() || text.any { it.isWhitespace() }) return null
  val withScheme =
    if ("://" in text) text
    else {
      val host = text.substringBefore('/').substringBefore(':')
      if (LanConnectionPolicy.isLanHost(host)) "http://$text" else "https://$text"
    }
  val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
  if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
  val port = if (uri.port > 0) ":${uri.port}" else ""
  return "${uri.scheme}://${uri.host}$port"
}

/** Whether Android asks before an app may reach [address]: since 16, one on the home's network. */
internal fun needsLocalNetwork(address: String, sdk: Int = Build.VERSION.SDK_INT): Boolean =
  sdk >= Build.VERSION_CODES.BAKLAVA && LanConnectionPolicy.isLanHost(URI(address).host)

// Written out, as the platform's own constant is newer than the oldest Android this runs on.
internal const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
