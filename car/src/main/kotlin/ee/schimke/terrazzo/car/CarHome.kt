package ee.schimke.terrazzo.car

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.auth.TokenVault
import ee.schimke.terrazzo.core.cache.OfflineCache
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.di.HaSessionFactory
import ee.schimke.terrazzo.core.logs.LogStore
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.core.session.CoverCommand
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.OpenDashboard
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.SessionWriteMode
import ee.schimke.terrazzo.core.session.demoCoverPositionPercent
import ee.schimke.terrazzo.core.session.keepConnected
import ee.schimke.terrazzo.core.session.keepPublicUrl
import ee.schimke.terrazzo.core.session.liveDashboardSnapshots
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the car's screens show. */
data class CarHomeState(
  val stage: Stage = Stage.Starting,
  /** Made-up data rather than someone's home. */
  val demo: Boolean = false,
  /** The dashboards on offer: the ones picked on the phone, or all of them. */
  val dashboards: List<DashboardSummary> = emptyList(),
  val dashboard: DashboardSummary? = null,
  /** [dashboard]'s tiles; null until it has been read. */
  val groups: List<CarGroup>? = null,
  /** Whether what is shown is current and controls go through. */
  val connected: Boolean = false,
  /** When the states shown were read, in epoch milliseconds, while not [connected]. */
  val asOf: Long? = null,
  /** Why there is nothing to show. */
  val problem: String? = null,
  /** Entities a tap was sent for that haven't answered yet. */
  val pending: Set<String> = emptySet(),
) {
  enum class Stage {
    Starting,
    SignedOut,
    Home,
  }
}

/**
 * The home as the car sees it, one for the process: which dashboard is open, its tiles as they
 * change, and the taps. It uses the app's own sign-in and holds a connection of its own, open only
 * while a car shows the app ([attach]), so the phone can sleep in a pocket meanwhile.
 *
 * Everything here runs on the main thread.
 */
@SingleIn(AppScope::class)
@Inject
class CarHome(
  private val offlineCache: OfflineCache,
  private val sessionFactory: HaSessionFactory,
  private val tokenVault: TokenVault,
  private val preferences: PreferencesStore,
  private val connectionPolicy: LanConnectionPolicy,
  private val remoteUrls: RemoteUrlStore,
  private val writeMode: SessionWriteMode,
  logStore: LogStore,
) {
  private val scope =
    CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) +
      logStore.coroutineExceptionHandler

  private val _state = MutableStateFlow(CarHomeState())
  val state: StateFlow<CarHomeState> = _state.asStateFlow()

  /** Whether controls work without asking: the app's own lock, shared with the phone's screens. */
  val unlocked: Flow<Boolean> =
    combine(writeMode.writeMode, preferences.permanentWriteMode) { now, always -> now ?: always }

  private val _session = MutableStateFlow<HaSession?>(null)
  /** The connection the car holds, while it holds one. */
  val session: StateFlow<HaSession?> = _session.asStateFlow()

  /** The open dashboard's states, for the taps and the agent. */
  private var snapshot: HaSnapshot? = null

  private var cars = 0
  private var follower: Job? = null
  private var parking: Job? = null

  /** The sign-in the connection was made with; null in demo mode. */
  private var signedInWith: SignedIn? = null

  /** A sign-in Home Assistant refused: not tried again until there is another. */
  private var refused: String? = null

  /** Which dashboard is wanted, by its preference key; null for the last one viewed. */
  private val wanted = MutableStateFlow<String?>(null)

  /** A car shows the app. Pair with [detach]. */
  fun attach() {
    cars++
    parking?.cancel()
    if (follower?.isActive != true) follower = scope.launch { follow() }
  }

  /** The car shows something else: the connection stays for a moment, for a glance at the map. */
  fun detach() {
    cars--
    if (cars > 0) return
    parking?.cancel()
    parking = scope.launch {
      delay(PARK_AFTER)
      follower?.cancel()
      follower = null
      _state.update { it.copy(connected = false, pending = emptySet()) }
    }
  }

  /** Counts the sign-ins and sign-outs, so nothing said under one is used under another. */
  var signIns = 0
    private set

  /**
   * Somebody signed in or out, in the car or on the phone: looks at once, with nothing left of the
   * last home.
   */
  fun signInChanged() {
    signIns++
    follower?.cancel()
    wanted.value = null
    snapshot = null
    _state.value = CarHomeState()
    follower = if (cars > 0) scope.launch { follow() } else null
  }

  /** Opens [dashboard], here and the next time the app opens. */
  fun open(dashboard: DashboardSummary) {
    _state.update {
      if (it.dashboard?.key == dashboard.key) it
      else it.copy(dashboard = dashboard, groups = null, problem = null)
    }
    wanted.value = dashboard.key
    scope.launch { preferences.setLastViewedDashboard(dashboard.urlPath) }
  }

  fun unlock() = writeMode.set(true)

  /** The open dashboard and what is on it, for the agent to know what "these" are. */
  fun showing(): OpenDashboard {
    val now = _state.value
    val shown = now.groups.orEmpty().flatMap { group -> group.tiles.map { it.entityId } }
    return OpenDashboard(now.dashboard?.urlPath, null, shown)
  }

  /**
   * Sends [control], showing its tile as working until Home Assistant reports a change. Returns
   * what to tell the person if it wasn't done, or null.
   */
  suspend fun run(control: CarControl): String? {
    val session = _session.value
    if (session == null || !_state.value.connected) return "Not connected to your home"
    val before = snapshot?.states?.get(control.entityId)?.state
    _state.update { it.copy(pending = it.pending + control.entityId) }
    try {
      if (session is DemoHaSession) session.pretend(control)
      else session.callService(control.domain, control.service, control.entityId)
    } catch (e: CancellationException) {
      settled(control)
      throw e
    } catch (_: Exception) {
      settled(control)
      return "Home Assistant couldn't do that"
    }
    if (control.domain in WITHOUT_STATE) settled(control)
    else
      scope.launch {
        withTimeoutOrNull(ANSWER_WAIT) {
          state.first { snapshot?.states?.get(control.entityId)?.state != before }
        }
        settled(control)
      }
    return null
  }

  private fun settled(control: CarControl) = _state.update {
    it.copy(pending = it.pending - control.entityId)
  }

  /** Demo mode has no Home Assistant to call: its taps change the made-up states. */
  private fun DemoHaSession.pretend(control: CarControl) {
    val entity = snapshot?.states?.get(control.entityId) ?: return
    val command =
      when (control.service) {
        "open_cover" -> CoverCommand.Open
        "close_cover" -> CoverCommand.Close
        "stop_cover" -> CoverCommand.Stop
        "turn_on",
        "turn_off" -> return actionRouter.applyToggle(control.entityId, entity.state)
        else -> return
      }
    actionRouter.requestCover(
      control.entityId,
      command,
      System.currentTimeMillis(),
      entity.demoCoverPositionPercent(),
    )
  }

  /** Signs in as the app is, and follows the home until it is signed out or the car has gone. */
  private suspend fun follow() {
    preferences.demoMode.distinctUntilChanged().collectLatest { demo ->
      while (true) {
        val session = signIn(demo)
        if (session == null) {
          _state.value = CarHomeState(CarHomeState.Stage.SignedOut)
          // Signing in happens elsewhere, on the phone or in the car's own screens.
          delay(SIGN_IN_POLL)
          continue
        }
        try {
          _session.value = session
          _state.update {
            // Back in the car: what it showed stays until there is newer.
            if (it.stage == CarHomeState.Stage.Home && it.demo == demo) it
            else CarHomeState(CarHomeState.Stage.Home, demo)
          }
          follow(session)
        } finally {
          // The next one may be here already.
          _session.compareAndSet(session, null)
          withContext(NonCancellable) { session.close() }
        }
      }
    }
  }

  private suspend fun signIn(demo: Boolean): HaSession? {
    signedInWith = null
    if (demo) return sessionFactory.createDemo()
    val stored = storedSignIn()
    if (stored == null || stored.refreshToken == refused) return null
    signedInWith = stored
    return sessionFactory.create(stored.baseUrl, accessToken = null)
  }

  private suspend fun storedSignIn(): SignedIn? {
    val baseUrl = offlineCache.lastInstance() ?: return null
    return tokenVault.get(baseUrl)?.let { SignedIn(baseUrl, it) }
  }

  /** Returns once Home Assistant refuses the sign-in; one replaced on the phone starts afresh. */
  private suspend fun follow(session: HaSession): Unit = coroutineScope {
    launch { keepConnected(session, connectionPolicy) }
    launch { keepPublicUrl(session, remoteUrls) }
    launch {
      session.connectionStatus
        .map { it == SessionConnectionStatus.Connected }
        .distinctUntilChanged()
        .collectLatest { connected -> showDashboards(session, connected) }
    }
    if (session !is DemoHaSession)
      launch {
        // Another account's token at the same address is another sign-in too.
        while (storedSignIn() == signedInWith) delay(SIGN_OUT_POLL)
        signInChanged()
      }
    launch {
      session.needsReauth.first { it }
      refused = signedInWith?.refreshToken
      this@coroutineScope.coroutineContext.cancelChildren()
    }
  }

  private suspend fun showDashboards(session: HaSession, connected: Boolean) {
    // The connection just dropped: what is shown is as of now.
    if (!connected && _state.value.connected)
      _state.update { it.copy(connected = false, asOf = System.currentTimeMillis()) }
    val picked = preferences.selectedDashboardUrlsNow()
    val dashboards =
      try {
        val all = session.listDashboards()
        all.filter { picked == null || it.key in picked }.ifEmpty { all }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        return unreachable(session)
      }
    _state.update { it.copy(dashboards = dashboards) }
    if (dashboards.isEmpty())
      return _state.update { it.copy(problem = "This home has no dashboards to show.") }
    wanted.collectLatest { key ->
      val open = key ?: preferences.lastViewedDashboardNow()
      val dashboard = dashboards.firstOrNull { it.key == open } ?: dashboards.first()
      _state.update {
        if (it.dashboard?.key == dashboard.key) it
        else it.copy(dashboard = dashboard, groups = null)
      }
      try {
        showDashboard(session, dashboard, connected)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        if (connected)
          _state.update { it.copy(connected = true, problem = "This dashboard can't be read.") }
        else unreachable(session)
      }
    }
  }

  /** Nothing kept from before to show. While it is still connecting, that isn't a problem yet. */
  private suspend fun unreachable(session: HaSession) {
    session.connectionStatus.first { it == SessionConnectionStatus.Failed }
    _state.update {
      if (it.groups != null) it else it.copy(problem = "Can't reach your home. Trying again.")
    }
  }

  private suspend fun showDashboard(
    session: HaSession,
    summary: DashboardSummary,
    connected: Boolean,
  ) {
    val (dashboard, loaded) = session.loadDashboard(summary.urlPath)
    suspend fun show(now: HaSnapshot) {
      val groups = withContext(Dispatchers.Default) { carGroups(dashboard, now) }
      snapshot = now
      _state.update {
        it.copy(
          groups = groups,
          connected = connected,
          asOf = if (connected) null else session.snapshotFetchedAtMs(summary.urlPath) ?: it.asOf,
          problem = null,
        )
      }
    }
    show(loaded)
    val refresh = session.refreshIntervalMillis
    if (refresh != null)
      while (true) {
        delay(refresh.milliseconds)
        show(session.loadDashboard(summary.urlPath).second)
      }
    // A car's host allows only so many changes, and a driver no flicker: one a second at most.
    session.liveDashboardSnapshots(loaded).conflate().collect {
      show(it)
      delay(1.seconds)
    }
  }

  private data class SignedIn(val baseUrl: String, val refreshToken: String)

  private companion object {
    val PARK_AFTER = 30.seconds
    val SIGN_IN_POLL = 3.seconds
    val SIGN_OUT_POLL = 10.seconds
    /** How long a tile may look busy: a garage door reports within a few seconds or not at all. */
    val ANSWER_WAIT = 10.seconds
    val WITHOUT_STATE = setOf("scene", "script", "button", "input_button")
  }
}

/** How the preferences name a dashboard: Home Assistant's default one has no path. */
internal val DashboardSummary.key: String
  get() = urlPath ?: PreferencesStore.DEFAULT_DASHBOARD_SENTINEL
