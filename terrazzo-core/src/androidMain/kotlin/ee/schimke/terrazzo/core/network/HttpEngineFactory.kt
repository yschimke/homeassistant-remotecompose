package ee.schimke.terrazzo.core.network

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.ha.client.SharedOkHttpClient
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.logs.ConnectionLog
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Builds a Ktor [HttpClientEngine] for HA / addon traffic with two interceptors:
 *
 * 1. [RemoteUrlInterceptor] — rewrites requests aimed at the LAN base URL onto the instance's
 *    public ("external") URL when the current network can't reach the LAN one. Only applies if HA
 *    has told us its public URL ([RemoteUrlStore]).
 * 2. [LanConnectionPolicyInterceptor] — final gate: rejects requests still aimed at a private /
 *    plaintext destination the current network can't safely reach.
 *
 * Built on [SharedOkHttpClient], the app's one OkHttp client, so it shares that client's connection
 * pool and certificate checks. Never closed, for the reason [SharedOkHttpClient.ktorEngine] gives.
 *
 * Singleton so the underlying OkHttp connection pool / dispatcher is shared across `HaClient` and
 * `AddonClient` instances.
 */
@SingleIn(AppScope::class)
@Inject
class HttpEngineFactory(
  private val policy: LanConnectionPolicy,
  private val remoteUrlStore: RemoteUrlStore,
  private val connectionLog: ConnectionLog = ConnectionLog.None,
) {

  val engine: HttpClientEngine = OkHttp.create {
    preconfigured = SharedOkHttpClient.client
    addInterceptor(RemoteUrlInterceptor(policy, remoteUrlStore, connectionLog))
    addInterceptor(LanConnectionPolicyInterceptor(policy))
  }

  /**
   * Closes the pooled connections nothing is using. OkHttp keeps them for five minutes, by a clock
   * that stands still while the phone sleeps or the app is frozen, so one can outlive its network
   * by hours; the next request on it then waits ten seconds for an answer that can't come. In the
   * background they are no use either, and an HTTP/2 one pings every 30 s.
   */
  suspend fun dropIdleConnections() =
    // Closing a TLS socket writes to it, which Android refuses on the main thread.
    withContext(Dispatchers.IO) { SharedOkHttpClient.client.connectionPool.evictAll() }
}
