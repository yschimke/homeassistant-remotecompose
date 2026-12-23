package ee.schimke.terrazzo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import java.net.URI
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Keeps [store]'s public address for [session]'s home up to date: asks on each connect. "None" only
 * replaces a known address when Home Assistant still says so a minute later, since just after a
 * restart its cloud connection isn't up yet.
 */
internal suspend fun keepPublicUrl(session: HaSession, store: RemoteUrlStore) {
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

/**
 * Whether [publicUrl] gives a user signed in at [baseUrl] another way in: they signed in at a
 * home-network address, and [publicUrl] isn't one.
 */
internal fun isAwayAddress(baseUrl: String, publicUrl: String): Boolean {
  val base = hostOf(baseUrl) ?: return false
  val public = hostOf(publicUrl) ?: return false
  return LanConnectionPolicy.isLanHost(base) && !LanConnectionPolicy.isLanHost(public)
}

private fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()

/**
 * Settings → Connection: the public address found for a home signed in to at a home-network
 * address, or that there is none. Nothing for a home signed in to at its public address, which
 * "Connected to" already shows.
 */
@Composable
internal fun PublicAddressStatus(baseUrl: String, publicUrl: String?) {
  val away = publicUrl?.takeIf { isAwayAddress(baseUrl, it) }
  if (away == null && !LanConnectionPolicy.isLanHost(hostOf(baseUrl) ?: return)) return
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text("Away from home", style = MaterialTheme.typography.labelMedium)
    Text(away ?: "No public address found", style = MaterialTheme.typography.bodyMedium)
    Text(
      if (away != null) {
        "Found from Home Assistant. Used when the address above can't be reached."
      } else {
        "This app only connects on your home network. To use it elsewhere, set up Home Assistant " +
          "Cloud, or an https address in Home Assistant under Settings → System → Network."
      },
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
