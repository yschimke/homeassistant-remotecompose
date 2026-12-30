package ee.schimke.terrazzo.shared

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * When to try one camera's video again. It is set up through Home Assistant, so nothing is tried
 * while that is away ([connected] is false), and it is tried at once when Home Assistant is back:
 * the app coming to the front or Home Assistant restarting would otherwise cost a full wait.
 */
class VideoRetry(private val connected: Flow<Boolean>) {
  private var failures = 0

  suspend fun awaitConnection() {
    connected.first { it }
  }

  /** Returns when the next try is due, after one that [played] or not. */
  suspend fun awaitNext(played: Boolean) {
    if (played) failures = 0
    val wait = WAITS[failures.coerceAtMost(WAITS.lastIndex)]
    failures++
    val reconnected =
      withTimeoutOrNull(wait) {
        // The drop that ended the video can be told of a moment after the video's own end.
        connected.first { !it }
        connected.first { it }
      }
    if (reconnected != null) failures = 0
  }

  companion object {
    /**
     * Between tries. The first are short for a Home Assistant that has just restarted, which
     * answers before its cameras are there.
     */
    val WAITS: List<Duration> = listOf(5.seconds, 10.seconds, 30.seconds)
  }
}
