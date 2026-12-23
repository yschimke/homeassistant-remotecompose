package ee.schimke.terrazzo.core.network

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Sends requests aimed at an HA instance's internal (LAN) URL to its public URL when the LAN one
 * isn't usable from the current network. The LAN URL stays the first choice, so at home the app
 * works with the internet down.
 *
 * * On home Wi-Fi, `http://homeassistant.local:8123` is allowed and answers → unchanged.
 * * On cellular, [LanConnectionPolicy] denies it (plaintext LAN over cellular) → rewritten to
 *   `https://abc.ui.nabu.casa/...`.
 * * On any other Wi-Fi, the policy allows it but nothing answers ([LanReachability]) → rewritten.
 *
 * HA accepts the same OAuth bearer over either URL, so headers (including `Authorization`) ride
 * along unchanged.
 *
 * Sits before [LanConnectionPolicyInterceptor] so the rewrite happens first and the downstream
 * policy gate sees an already-public, allow-listed URL.
 *
 * Does nothing when no public URL is on file for the request host, or the request is already for a
 * public host (e.g. the user entered the Nabu Casa URL at login).
 */
class RemoteUrlInterceptor(
  private val check: (String) -> LanConnectionPolicy.Verdict,
  private val externalFor: (host: String) -> RemoteUrlStore.ExternalTarget?,
  private val reachable: (host: String, port: Int) -> Boolean,
) : Interceptor {

  constructor(
    policy: LanConnectionPolicy,
    store: RemoteUrlStore,
  ) : this(policy::check, store::externalHostFor, policy.reachability::isReachable)

  override fun intercept(chain: Interceptor.Chain): Response {
    val request = chain.request()
    val url = request.url
    val target = externalFor(url.host) ?: return chain.proceed(request)
    val allowed = check(url.toString()) is LanConnectionPolicy.Verdict.Allow
    if (allowed && (!url.canBeAwayFrom(target) || reachable(url.host, url.port))) {
      return chain.proceed(request)
    }
    return chain.proceed(request.newBuilder().url(url.rewriteTo(target)).build())
  }

  /** Whether this is a home-network URL that [target] could stand in for. */
  private fun HttpUrl.canBeAwayFrom(target: RemoteUrlStore.ExternalTarget): Boolean =
    target.scheme == "https" &&
      target.host != host &&
      LanConnectionPolicy.isLanHost(host) &&
      !LanConnectionPolicy.isLoopbackHost(host)

  private fun HttpUrl.rewriteTo(target: RemoteUrlStore.ExternalTarget): HttpUrl =
    newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
}
