package ee.schimke.terrazzo.tv.dashboard

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import ee.schimke.ha.client.cache.OfflineCacheStore
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.liveDashboardSnapshots
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One dashboard as the TV shows it: at once from what is kept on the TV, then from Home Assistant,
 * then moving with its entities. Reloaded on each connection and now and then after, for charts and
 * for edits made elsewhere.
 */
@Stable
class LiveBoard(
  private val session: HaSession,
  val path: String?,
  /** What this TV kept of the home from last time. */
  cache: OfflineCacheStore? = null,
) {
  private val kept: Pair<Dashboard, HaSnapshot>? =
    session.dashboardNow(path)
      ?: cache?.dashboard(session.baseUrl, path)?.let {
        it to (cache.snapshot(session.baseUrl, path) ?: HaSnapshot())
      }

  var dashboard: Dashboard? by mutableStateOf(kept?.first)
    private set

  var snapshot: HaSnapshot by mutableStateOf(kept?.second ?: HaSnapshot())
    private set

  /** Home Assistant refused this dashboard, and nothing of it is kept to show. */
  var failed by mutableStateOf(false)
    private set

  /** As last loaded: what the live states are laid over. */
  private var loaded by mutableStateOf(kept?.second)

  suspend fun follow() = coroutineScope {
    launch {
      snapshotFlow { loaded?.let { it to dashboard } }
        .filterNotNull()
        .collectLatest { (from, board) ->
          session.liveDashboardSnapshots(from, board).collect { snapshot = it }
        }
    }
    while (true) {
      session.connectionStatus.first { it == SessionConnectionStatus.Connected }
      val again =
        try {
          val (board, states) = session.loadDashboard(path)
          if (board != dashboard) dashboard = board
          if (states != loaded) {
            loaded = states
            snapshot = states
          }
          failed = false
          session.refreshIntervalMillis?.milliseconds ?: RELOAD
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.i("LiveBoard", "Couldn't load a dashboard", e)
          failed = dashboard == null
          RETRY
        }
      withTimeoutOrNull(again) {
        session.connectionStatus.first { it != SessionConnectionStatus.Connected }
      }
    }
  }

  private companion object {
    val RELOAD = 5.minutes
    val RETRY = 10.seconds
  }
}

/** The cache a home's dashboards open from before Home Assistant answers; null in a preview. */
val LocalKeptHome = staticCompositionLocalOf<OfflineCacheStore?> { null }

@Composable
fun rememberLiveBoard(session: HaSession, path: String?): LiveBoard {
  val cache = LocalKeptHome.current
  val board = remember(session, path) { LiveBoard(session, path, cache) }
  LaunchedEffect(board) { board.follow() }
  return board
}
