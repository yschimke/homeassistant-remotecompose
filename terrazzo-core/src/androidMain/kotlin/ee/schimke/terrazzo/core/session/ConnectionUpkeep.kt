package ee.schimke.terrazzo.core.session

import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Connects [session] and connects it again whenever it drops, until cancelled: at growing intervals
 * while Home Assistant can't be reached, and at once when the network changes. Once Home Assistant
 * refuses the sign-in ([HaSession.needsReauth]) it stops trying.
 */
suspend fun keepConnected(session: HaSession, policy: LanConnectionPolicy) {
  val backoff = ReconnectBackoff()
  while (true) {
    if (session.connectionStatus.value != SessionConnectionStatus.Connected)
      try {
        session.connect()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        // Its status says so; tried again below.
      }
    if (session.connectionStatus.value == SessionConnectionStatus.Connected) backoff.reset()
    else {
      if (session.needsReauth.value) awaitCancellation()
      // The network coming back tries again at once.
      val network = policy.networkChanges.value
      withTimeoutOrNull(backoff.next()) { policy.networkChanges.first { it != network } }
      continue
    }
    session.connectionStatus.first { it != SessionConnectionStatus.Connected }
  }
}

/**
 * Keeps [store]'s public address for [session]'s home up to date: asks on each connect. "None" only
 * replaces a known address when Home Assistant still says so a minute later, since just after a
 * restart its cloud connection isn't up yet.
 */
suspend fun keepPublicUrl(session: HaSession, store: RemoteUrlStore) {
  session.connectionStatus.collectLatest { status ->
    if (status != SessionConnectionStatus.Connected) return@collectLatest
    try {
      var config = session.fetchInstanceConfig() ?: return@collectLatest
      if (config.publicUrl == null && store.externalUrlNow(session.baseUrl) != null) {
        delay(1.minutes)
        config = session.fetchInstanceConfig() ?: return@collectLatest
      }
      store.setExternalUrl(session.baseUrl, config.publicUrl)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Best effort: the last known address stays, and the next connect asks again.
    }
  }
}
