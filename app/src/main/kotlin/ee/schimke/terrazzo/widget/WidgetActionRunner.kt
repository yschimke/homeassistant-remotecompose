package ee.schimke.terrazzo.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import ee.schimke.ha.client.CommandNotSentException
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.terrazzo.core.di.TerrazzoGraph
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.terrazzoGraph
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * Runs a launcher widget's toggle or service call against Home Assistant from the background: the
 * widget's whole point is acting without opening the app.
 *
 * The write rule: only an action the app put on the widget's own `PendingIntent`
 * ([trustedWidgetAction]), only for a widget that is still installed, only on that widget's own
 * server, and only a toggle, a service call or an alarm panel's arm, disarm and code taps (paired
 * into one call by [WidgetAlarmPairing]). A pinned widget is a deliberate control, so the
 * dashboard's read-only lock (a guard against stray taps while scrolling) doesn't apply, except to
 * a high-risk toggle or service call ([ee.schimke.ha.rc.HighRiskActions]): that tap opens
 * [WidgetConfirmActivity], which asks first while the lock is on.
 *
 * The connection is the app's own login. While the app runs with a connected session for the
 * widget's server, the call goes on that socket ([setAppSession]). Otherwise the stored refresh
 * token mints an access token (kept until it expires), and a short-lived session sends
 * `call_service` and closes. An on/off action shows on the widget at once (its cached state flipped
 * and the widget redrawn), is put back if the call fails, and is then corrected to what Home
 * Assistant reports ([WidgetStateWorker]).
 */
internal object WidgetActionRunner {

  /** Whether [action] is one this runner performs; the rest only open the app or are logged. */
  fun runs(action: HaAction): Boolean =
    action is HaAction.Toggle ||
      action is HaAction.CallService ||
      action is HaAction.AlarmIntent ||
      action is HaAction.AlarmPin ||
      action is HaAction.AlarmKey ||
      action is HaAction.SetValue

  private val alarmPairing = WidgetAlarmPairing()

  /**
   * The call [tapped] makes for [widgetId], or null while an alarm tap waits for its pair (the
   * button and the code are one service call). The receiver calls this as each broadcast arrives,
   * before any work goes off its thread, so a code's keys pair in the order they were pressed.
   */
  fun prepare(widgetId: Int, tapped: HaAction): HaAction? =
    when {
      !runs(tapped) -> null
      tapped is HaAction.CallService || tapped is HaAction.Toggle -> tapped
      // A slider released where it rested is a tap, not a change: nothing to send.
      tapped is HaAction.SetValue -> tapped.toCallService()
      else -> alarmPairing.accept(widgetId, tapped)
    }

  /**
   * Whether [call] may run from widget [widgetId] without the confirmation a high-risk tap gets
   * ([WidgetConfirmActivity]): it isn't high risk on the widget's server, or the app's controls are
   * unlocked (its write mode), as the confirmation itself would skip asking.
   */
  suspend fun runsWithoutAsking(context: Context, widgetId: Int, call: HaAction): Boolean {
    val graph = context.terrazzoGraph()
    val entry = graph.widgetStore.get(widgetId) ?: return false
    val snapshot = graph.offlineCache.latestSnapshot(entry.baseUrl)
    if (snapshot != null && !ee.schimke.ha.rc.HighRiskActions.isHighRisk(call, snapshot)) {
      return true
    }
    return graph.sessionWriteMode.writeMode.value
      ?: graph.preferencesStore.permanentWriteMode.first()
  }

  /** Performs [action], a call [prepare] returned. */
  suspend fun run(context: Context, widgetId: Int, action: HaAction) {
    if (action !is HaAction.CallService && action !is HaAction.Toggle) return
    val graph = context.terrazzoGraph()
    val entry = graph.widgetStore.get(widgetId)
    if (entry == null) {
      Log.w(TAG, "Refusing an action for widget $widgetId: it is not installed")
      return
    }
    if (DemoData.isDemo(entry.baseUrl)) {
      Log.i(TAG, "Demo widget $widgetId: no Home Assistant to call")
      return
    }
    // A call that names no entity (a script, a scene) has nothing to show until it runs.
    val entityId = actionEntityId(action)
    // Only the tapped entity changes, atomically with any live refresh writing the same snapshot.
    var before: String? = null
    var expected: String? = null
    val shown =
      entityId != null &&
        graph.offlineCache.updateLatestState(entry.baseUrl, entityId) { current ->
          optimisticState(action, current)?.also {
            before = current
            expected = it
          }
        }
    if (shown) redraw(context, widgetId)
    val result = runCatching { withTimeout(CALL_TIMEOUT_MS) { call(graph, entry.baseUrl, action) } }
    result.exceptionOrNull()?.let { failure ->
      Log.w(TAG, "Widget $widgetId action on $entityId failed", failure)
      graph.logStore.recordLocalAction("Widget action failed", entityId)
      val original = before
      // Put it back only if it still shows this tap's guess: a newer live state stands.
      if (
        shown &&
          original != null &&
          entityId != null &&
          graph.offlineCache.updateLatestState(entry.baseUrl, entityId) { current ->
            original.takeIf { current == expected }
          }
      ) {
        redraw(context, widgetId)
      }
    }
    // What the widget shows now is a guess: the device may have been switched elsewhere since it
    // was drawn (a toggle then does the opposite), a cover or lock passes through a moving state, a
    // value only shows once Home Assistant reports it, and a call that failed may have run with
    // only its reply lost (the app's socket closing as it leaves the screen). So follow the device
    // for a moment, unless the app's own session is connected and does already.
    if (connectedAppSession(entry.baseUrl) == null) {
      WidgetStateWorker.ensureFollowing(
        context.applicationContext,
        entry.baseUrl,
        resetCooldown = true,
      )
    }
  }

  /**
   * The app's own session while it runs, from `TerrazzoApp`. A tap on a widget of the same server
   * sends its call on that socket while it is connected, skipping the token refresh, connect and
   * auth round trips; it is the signed-in session by definition (signing out clears it).
   */
  @Volatile private var appSession: HaSession? = null

  /** Test hook for supplying a controllable background [HaSession] without OAuth token exchange. */
  @Volatile internal var newSessionFactory: ((String) -> HaSession)? = null

  fun setAppSession(session: HaSession?) {
    appSession = session
  }

  /** The app's own session for [baseUrl] while it is connected, else null. */
  fun connectedAppSession(baseUrl: String): HaSession? = appSession?.takeIf {
    it.baseUrl == baseUrl && it.connectionStatus.value == SessionConnectionStatus.Connected
  }

  private suspend fun call(graph: TerrazzoGraph, baseUrl: String, action: HaAction) {
    val started = System.nanoTime()
    val live = connectedAppSession(baseUrl)
    // The app's socket may be closing as it is picked (the app just went to the background). A call
    // it refused before sending goes on a new session; any other failure isn't retried, since Home
    // Assistant may have run it with only the reply lost, and a second toggle would undo the first.
    val path =
      if (live == null) {
        callOnNewSession(graph, baseUrl, action)
        "a new session"
      } else {
        try {
          send(live, action)
          "the app's session"
        } catch (notSent: CommandNotSentException) {
          callOnNewSession(graph, baseUrl, action)
          "a new session (the app's was closing)"
        }
      }
    Log.i(
      TAG,
      "Widget ${actionEntityId(action)} on $path in ${(System.nanoTime() - started) / 1_000_000} ms",
    )
  }

  private suspend fun send(session: HaSession, action: HaAction) {
    when (action) {
      // `homeassistant.toggle` flips on/off across every domain that supports it.
      is HaAction.Toggle ->
        session.callService("homeassistant", "toggle", entityId = action.entityId)
      is HaAction.CallService ->
        session.callService(action.domain, action.service, action.entityId, action.serviceData)
      else -> Unit
    }
  }

  private suspend fun callOnNewSession(graph: TerrazzoGraph, baseUrl: String, action: HaAction) =
    onNewSession(graph, baseUrl) { send(it, action) }

  /**
   * Runs a toggle or service call on [baseUrl]'s HA outside any widget (a notification card's
   * button): on the app's socket while connected, else a short-lived session.
   */
  suspend fun runFor(context: Context, baseUrl: String, action: HaAction) {
    if (action !is HaAction.CallService && action !is HaAction.Toggle) return
    withTimeout(CALL_TIMEOUT_MS) { call(context.terrazzoGraph(), baseUrl, action) }
  }

  /**
   * Fires [eventType] on [baseUrl]'s HA, as a notification's action button does: on the app's
   * socket while it is connected, else on a short-lived session from the stored login.
   */
  suspend fun fireEvent(context: Context, baseUrl: String, eventType: String, data: JsonObject) {
    val graph = context.terrazzoGraph()
    withTimeout(CALL_TIMEOUT_MS) {
      val live = connectedAppSession(baseUrl)
      if (live != null) live.fireEvent(eventType, data)
      else onNewSession(graph, baseUrl) { it.fireEvent(eventType, data) }
    }
  }

  /**
   * Runs [block] on [baseUrl]'s HA from the background (a silent push wake): on the app's socket
   * while connected, else a short-lived session from the stored login; for [timeoutMs] at most.
   */
  suspend fun withSession(
    context: Context,
    baseUrl: String,
    timeoutMs: Long = SYNC_TIMEOUT_MS,
    block: suspend (HaSession) -> Unit,
  ) {
    withTimeout(timeoutMs) {
      val live = connectedAppSession(baseUrl)
      if (live != null) block(live) else onNewSession(context.terrazzoGraph(), baseUrl, block)
    }
  }

  private suspend fun onNewSession(
    graph: TerrazzoGraph,
    baseUrl: String,
    block: suspend (HaSession) -> Unit,
  ) {
    val session =
      newSessionFactory?.invoke(baseUrl)
        ?: if (DemoData.isDemo(baseUrl)) graph.sessionFactory.createDemo()
        else graph.sessionFactory.createLive(baseUrl, accessToken(graph, baseUrl))
    try {
      session.connect()
      block(session)
    } catch (failure: Throwable) {
      // A refused token is dropped, so the next tap mints a fresh one.
      forgetAccessToken(baseUrl)
      throw failure
    } finally {
      // A timed-out call is cancelled; the socket must still close, so close outside that.
      withContext(NonCancellable) {
        withTimeoutOrNull(CLOSE_TIMEOUT_MS) { runCatching { session.close() } }
      }
    }
  }

  /** A minted access token, the refresh token it was minted from, and when to stop using it. */
  private class CachedToken(val refreshToken: String, val accessToken: String, val until: Long)

  private val tokensMutex = Mutex()
  private val tokens = HashMap<String, CachedToken>()

  /**
   * An access token for [baseUrl]: the cached one until shortly before it expires, and only while
   * the vault still holds the refresh token it came from. Signing out clears the vault, and signing
   * in again (another user too) stores a new one, so a widget never acts on an old login. Shared
   * with the AppFunctions service, which acts from the background the same way.
   */
  suspend fun accessToken(graph: TerrazzoGraph, baseUrl: String): String = tokensMutex.withLock {
    val refresh = graph.tokenVault.get(baseUrl)
    if (refresh == null) {
      tokens.remove(baseUrl)
      error("Signed out of $baseUrl: no refresh token")
    }
    val now = System.currentTimeMillis()
    tokens[baseUrl]
      ?.takeIf { it.refreshToken == refresh && it.until > now }
      ?.let {
        return@withLock it.accessToken
      }
    val minted =
      graph.authService.refreshAccessToken(baseUrl, refresh, graph.tokenVault.clientId(baseUrl))
    val stored = minted.refreshToken?.also { graph.tokenVault.put(baseUrl, it) } ?: refresh
    val token = minted.accessToken ?: error("Token refresh for $baseUrl returned no token")
    val lifetimeMs = (minted.expiresInSeconds ?: DEFAULT_TOKEN_LIFETIME_S) * 1000
    tokens[baseUrl] = CachedToken(stored, token, now + lifetimeMs - TOKEN_EXPIRY_MARGIN_MS)
    token
  }

  /** Drops [baseUrl]'s cached access token after a failed call, so the next one mints afresh. */
  suspend fun forgetAccessToken(baseUrl: String) {
    tokensMutex.withLock { tokens.remove(baseUrl) }
  }

  /** Asks for widget [widgetId] to be drawn again from what is stored. */
  internal fun redraw(context: Context, widgetId: Int) {
    context.sendBroadcast(
      Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
        component = ComponentName(context, TerrazzoWidgetProvider::class.java)
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(widgetId))
      },
    )
  }

  private const val TAG = "WidgetActionRunner"

  /** Under a broadcast's 10 s budget, with room for the token refresh. */
  private const val CALL_TIMEOUT_MS = 8_000L
  /** Connecting, taking held notifications and drawing their cards, within FCM's ~20 s. */
  private const val SYNC_TIMEOUT_MS = 15_000L
  private const val CLOSE_TIMEOUT_MS = 2_000L
  private const val DEFAULT_TOKEN_LIFETIME_S = 1_800L
  private const val TOKEN_EXPIRY_MARGIN_MS = 60_000L
}

/** The entity [action] targets, or null for one with none. */
internal fun actionEntityId(action: HaAction): String? =
  when (action) {
    is HaAction.Toggle -> action.entityId
    is HaAction.CallService -> action.entityId
    is HaAction.MoreInfo -> action.entityId
    is HaAction.AlarmKey -> action.entityId
    is HaAction.AlarmPin -> action.entityId
    is HaAction.AlarmIntent -> action.entityId
    is HaAction.SetValue -> action.entityId
    is HaAction.Navigate,
    is HaAction.Url,
    HaAction.None -> null
  }

/**
 * The state [action] puts its entity in from [current], for actions whose result is plain on/off: a
 * toggle of an `on` / `off` entity, a `turn_on` / `turn_off` call. Null for anything else (a cover
 * moving, a value set), which the widget shows once a live session reports it.
 */
internal fun optimisticState(action: HaAction, current: String): String? {
  val service =
    when (action) {
      is HaAction.Toggle -> "toggle"
      is HaAction.CallService -> action.service
      else -> return null
    }
  return when (service) {
    "turn_on" -> "on"
    "turn_off" -> "off"
    "toggle" ->
      when (current) {
        "on" -> "off"
        "off" -> "on"
        else -> null
      }
    else -> null
  }
}
