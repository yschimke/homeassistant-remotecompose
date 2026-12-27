package ee.schimke.terrazzo

import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * How long connecting goes unmentioned. An ordinary launch or return connects well inside it, and
 * so does one whose first attempt failed: the retry comes 2 seconds later
 * ([ee.schimke.terrazzo.core.session.ReconnectBackoff]).
 */
internal const val CONNECTION_QUIET_MS = 3_000L

/** How long without a connection counts as a problem worth a banner: a few attempts' worth. */
internal const val CONNECTION_ERROR_GRACE_MS = 10_000L

enum class ConnectionStatus(val label: String) {
  /** Not connected, for too short a time to mention: the screen stays as it was. */
  Pending("Connecting"),

  /** Taking longer than usual. */
  Connecting("Connecting"),
  Connected("Connected"),
  Failed("Failed"),
}

/** Presentation only: retries and the underlying socket state remain owned by the session. */
internal fun mobileConnectionStatus(
  connection: StateFlow<SessionConnectionStatus>,
  foreground: Flow<Boolean>,
): Flow<ConnectionStatus> = channelFlow {
  foreground.distinctUntilChanged().collectLatest { active ->
    if (!active) {
      // Nobody is looking, and the socket is closed on purpose.
      send(ConnectionStatus.Pending)
      return@collectLatest
    }
    // A retry's Failed -> Connecting transition must not restart the deadline indefinitely.
    connection
      .map { it == SessionConnectionStatus.Connected }
      .distinctUntilChanged()
      .collectLatest { connected ->
        if (connected) {
          send(ConnectionStatus.Connected)
        } else {
          send(ConnectionStatus.Pending)
          delay(CONNECTION_QUIET_MS)
          send(ConnectionStatus.Connecting)
          delay(CONNECTION_ERROR_GRACE_MS - CONNECTION_QUIET_MS)
          send(ConnectionStatus.Failed)
        }
      }
  }
}
