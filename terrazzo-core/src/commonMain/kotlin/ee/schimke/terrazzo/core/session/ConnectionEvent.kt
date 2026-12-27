package ee.schimke.terrazzo.core.session

import kotlin.time.Duration

/**
 * What a [LiveHaSession] did to connect and why a connection failed or went, for the connection log
 * a bug report can carry. [HaSession.connectionStatus] says only where it is now, and what it
 * passes through too quickly to be collected is lost there.
 */
sealed interface ConnectionEvent {
  data object Connecting : ConnectionEvent

  /** A new access token was needed and Home Assistant gave one. */
  data class TokenRenewed(val took: Duration) : ConnectionEvent

  data class Connected(val took: Duration) : ConnectionEvent

  data class Failed(val cause: Throwable, val took: Duration) : ConnectionEvent

  /** The socket went without being asked to, [after] it had connected. */
  data class Dropped(val cause: Throwable?, val closeCode: Int?, val after: Duration?) :
    ConnectionEvent

  /** The state feed couldn't start, so the session drops the socket to try again on a new one. */
  data class StatesFailed(val cause: Throwable) : ConnectionEvent

  /** Closed on purpose: nobody is looking. */
  data object Parked : ConnectionEvent
}
