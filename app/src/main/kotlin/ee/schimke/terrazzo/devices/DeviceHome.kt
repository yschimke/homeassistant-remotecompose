package ee.schimke.terrazzo.devices

import ee.schimke.ha.client.haBearerAllowed
import ee.schimke.ha.embed.CardTap
import ee.schimke.ha.embed.Home
import ee.schimke.ha.embed.HomeCallException
import ee.schimke.ha.embed.HomeConnection
import ee.schimke.ha.embed.HomePicture
import ee.schimke.ha.embed.HomePlan
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.HomeState
import ee.schimke.ha.embed.judge
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.liveDashboardSnapshots
import ee.schimke.terrazzo.dashboard.callFailureMessage
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The home Terrazzo is signed in to, as a device app sees it: [session]'s states, held to [scope].
 *
 * Terrazzo's controls lock holds here too: [isLocked] says whether it is on, and [askUnlock] asks
 * the person to turn it off. As on a dashboard, what they tapped then runs, except for a lock, a
 * door or an alarm (its argument), which they tap again.
 */
internal class DeviceHome(
  override val scope: HomeScope,
  val session: HaSession,
  /** Keeps [session] connected until cancelled. */
  private val keepConnected: suspend (HaSession) -> Unit,
  /** Fetches one of the home's own pictures, at home or away. */
  private val fetchPicture: suspend (url: String) -> ByteArray?,
  /** Told each time the session connects, when its access token may be a new one. */
  private val onConnected: (HaSession) -> Unit,
  private val isLocked: suspend () -> Boolean,
) : Home {
  var askUnlock: suspend (tapAgain: Boolean) -> Boolean = { false }

  private val current = MutableStateFlow(HomeState())
  override val state: StateFlow<HomeState> = current.asStateFlow()

  override suspend fun run(): Unit =
    withContext(Dispatchers.Default) {
      try {
        coroutineScope {
          launch { keepConnected(session) }
          launch { follow() }
          session.needsReauth.first { it }
          coroutineContext.cancelChildren()
        }
        current.update { it.copy(connection = HomeConnection.SignedOut) }
      } finally {
        withContext(NonCancellable) { runCatching { session.disconnect() } }
      }
    }

  private suspend fun follow() {
    // What the last visit saw, while the connection is made.
    load(HomeConnection.Connecting)
    session.connectionStatus.collectLatest { status ->
      when (status) {
        SessionConnectionStatus.Connected -> {
          onConnected(session)
          val loaded = load(HomeConnection.Connected) ?: return@collectLatest
          coroutineScope {
            launch { names() }
            session.refreshIntervalMillis?.let { every ->
              launch {
                while (true) {
                  delay(every.milliseconds)
                  load(HomeConnection.Connected)
                }
              }
            }
            session.liveDashboardSnapshots(loaded).collect { show(it, HomeConnection.Connected) }
          }
        }
        SessionConnectionStatus.Failed,
        SessionConnectionStatus.Disconnected ->
          current.update { it.copy(connection = HomeConnection.Offline) }
        SessionConnectionStatus.Connecting -> Unit
      }
    }
  }

  private suspend fun load(connection: HomeConnection): HaSnapshot? = attempt {
    session.loadSnapshot()
  }
    ?.also { show(it, connection) }

  private suspend fun names() {
    val names = attempt { session.deviceNames() } ?: return
    current.update { it.copy(deviceNames = names) }
  }

  private fun show(snapshot: HaSnapshot, connection: HomeConnection) {
    val scoped = scope.filter(snapshot)
    current.update { it.copy(connection = connection, snapshot = scoped, loaded = true) }
  }

  /** [block]'s answer, or null when the home didn't give one: the next connection asks again. */
  private suspend fun <T> attempt(block: suspend () -> T): T? =
    try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  override suspend fun call(call: HaAction.CallService) {
    val snapshot = state.value.snapshot
    val tap = scope.judge(call, snapshot)
    if (tap !is CardTap.Call) {
      throw HomeCallException((tap as? CardTap.Refused)?.reason ?: "nothing to run")
    }
    if (isLocked() && !unlocked(HighRiskActions.isHighRisk(call, snapshot))) return
    try {
      session.callService(call.domain, call.service, call.entityId, call.serviceData)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      throw HomeCallException(callFailureMessage(call.entityId, e, snapshot), e)
    }
  }

  private var asking: CompletableDeferred<Boolean>? = null

  /** Whether what was tapped may run now. Calls made together (All off) wait on one question. */
  private suspend fun unlocked(tapAgain: Boolean): Boolean {
    val yes =
      asking?.await()
        ?: CompletableDeferred<Boolean>().let { answer ->
          asking = answer
          try {
            askUnlock(tapAgain).also(answer::complete)
          } finally {
            answer.complete(false)
            asking = null
          }
        }
    return yes && !tapAgain
  }

  override suspend fun picture(url: String): HomePicture? {
    val absolute = if (url.startsWith("/")) session.baseUrl + url else url
    return when {
      haBearerAllowed(session.baseUrl, absolute) ->
        attempt { fetchPicture(absolute) }?.let { HomePicture(url = null, bytes = it) }
      url.startsWith("https://") -> HomePicture(url)
      else -> null
    }
  }

  /** Terrazzo itself is where a person makes the home their own. */
  override suspend fun customise(plan: HomePlan) =
    throw HomeCallException("Change this in Terrazzo.")

  fun close(scope: CoroutineScope) {
    scope.launch { session.close() }
  }
}
