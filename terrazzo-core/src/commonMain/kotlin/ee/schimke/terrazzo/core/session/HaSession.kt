package ee.schimke.terrazzo.core.session

import ee.schimke.ha.client.CameraWebRtc
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.HaAuthInvalidException
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.HaConfig
import ee.schimke.ha.client.HaInstanceConfig
import ee.schimke.ha.client.HaPushNotification
import ee.schimke.ha.client.NoAnswerException
import ee.schimke.ha.client.PhoneAnswer
import ee.schimke.ha.client.PhoneCall
import ee.schimke.ha.client.TerrazzoCapabilities
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.customcards.CustomCardAnswer
import ee.schimke.ha.client.customcards.CustomCardDesign
import ee.schimke.ha.client.dashboard.AgentChoice
import ee.schimke.ha.client.dashboard.DashboardChatLine
import ee.schimke.ha.client.dashboard.StarterDashboard
import ee.schimke.ha.client.dashboard.addStarterDashboard
import ee.schimke.ha.client.detectTerrazzo
import ee.schimke.ha.client.isDesignAccountServer
import ee.schimke.ha.client.listRenderableDashboards
import ee.schimke.ha.client.shouldLinkDesignAccount
import ee.schimke.ha.client.stateSnapshots
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaNotification
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.ListRequests
import ee.schimke.ha.model.forecastRequests
import ee.schimke.ha.model.forecastsByEntity
import ee.schimke.ha.model.historyWindows
import ee.schimke.ha.model.listRequests
import ee.schimke.ha.model.statisticsRequests
import ee.schimke.ha.model.withCardData
import ee.schimke.ha.room.HaArea
import ee.schimke.terrazzo.core.capture.CaptureTap
import ee.schimke.terrazzo.core.capture.tappedCall
import io.ktor.client.engine.HttpClientEngine
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * One HA session held for the app's lifetime. A facade over whatever produces dashboards and entity
 * state — a live HA WebSocket (see [LiveHaSession]) or a deterministic fake (see [DemoHaSession]).
 *
 * Not a graph binding — sessions are constructed per-login (or per demo-enable) via
 * [HaSessionFactory].
 */
interface HaSession {
  val baseUrl: String
  val connectionStatus: StateFlow<SessionConnectionStatus>

  /**
   * HA long-lived bearer token, if this session has one. Live sessions mint one at login; demo /
   * offline sessions return null. Surfaced here so the image stack can build an `ImageLoader` that
   * adds `Authorization: Bearer ...` to `image_proxy` / addon-icon fetches (paths that don't carry
   * HA's `?token=` signed-path token).
   */
  val accessToken: String?
    get() = null

  /**
   * If non-null, dashboard screens should re-fetch snapshots at this cadence so values visibly
   * change on screen. Live sessions return null: they push changes through [liveStates] instead.
   */
  val refreshIntervalMillis: Long?
    get() = null

  /**
   * Every entity's current state, kept current by Home Assistant's `state_changed` events while the
   * session is connected: fetched once per connection, then patched per event, and re-armed on
   * every reconnect. Null while there's no live feed — not connected yet, between reconnects, or a
   * session that can't observe HA (demo, offline). Dashboards follow it with
   * [liveDashboardSnapshots].
   */
  val liveStates: StateFlow<HaSnapshot?>
    get() = NO_LIVE_STATES

  /**
   * True once Home Assistant refused this session's stored credentials (the refresh token was
   * revoked or the user deactivated). Reconnecting can't recover; the app signs the user out so
   * they can sign in again. Sessions without credentials stay false.
   */
  val needsReauth: StateFlow<Boolean>
    get() = NEVER_NEEDS_REAUTH

  /**
   * Current set of HA *persistent notifications* — the bell-icon list in HA's frontend. Updated
   * reactively as HA fires `persistent_notifications_updated`. Sessions that can't observe HA
   * (demo, offline) hold an empty list forever.
   *
   * Note: this is NOT mobile-app push. HA delivers those via FCM / APNS and they don't appear on
   * the WebSocket. This is what shows up when an automation calls `persistent_notification.create`
   * or an integration raises a discovery banner.
   */
  val notifications: StateFlow<List<HaNotification>>
    get() = EMPTY_NOTIFICATIONS

  companion object {
    private val EMPTY_NOTIFICATIONS: StateFlow<List<HaNotification>> = MutableStateFlow(emptyList())
    private val NO_LIVE_STATES: StateFlow<HaSnapshot?> = MutableStateFlow(null)
    private val NEVER_NEEDS_REAUTH: StateFlow<Boolean> = MutableStateFlow(false)
  }

  suspend fun connect()

  /**
   * Gracefully park the live connection without tearing the session down (unlike [close], which
   * makes it unusable). Sessions holding a socket close it with a clean reason and move to
   * [SessionConnectionStatus.Disconnected]; sessions with nothing to disconnect (demo, offline)
   * no-op. Pair with [connect] to resume.
   *
   * Driven by the app-lifecycle hook: when the app backgrounds we drop the WebSocket here so the OS
   * tearing it down later doesn't surface as a spurious Error, and reopen it via [connect] on
   * return.
   */
  suspend fun disconnect() {}

  /**
   * Whether a connected session really still is, for when it may have gone dead unnoticed: back on
   * screen, or on another network. Asks once, and false means the connection was given up, so
   * [connect] opens a new one.
   */
  suspend fun checkConnection(): Boolean = true

  suspend fun listDashboards(): List<DashboardSummary>

  suspend fun loadDashboard(urlPath: String?): Pair<Dashboard, HaSnapshot>

  /**
   * What [dashboard]'s data cards draw besides entity states, as [loadDashboard] loads it for a
   * saved one: for a draft, or a card on its own. Only that data ([HaSnapshot.withCardData] adds it
   * to the states in hand, [states]); empty when there is none or it can't be read.
   */
  suspend fun loadCardData(
    dashboard: Dashboard,
    states: Map<String, EntityState> = emptyMap(),
  ): HaSnapshot = HaSnapshot()

  /** What is on [requests]' lists now ([HaSnapshot.listItems]); a list that can't be read isn't. */
  suspend fun loadListItems(requests: ListRequests): Map<String, JsonArray> = emptyMap()

  /**
   * [listDashboards] when it needs no round trip (demo mode's built-in boards), so the first
   * composition shows them; null for a session that must ask Home Assistant.
   */
  fun dashboardsNow(): List<DashboardSummary>? = null

  /** [loadDashboard] when it needs no round trip, like [dashboardsNow]; null otherwise. */
  fun dashboardNow(urlPath: String?): Pair<Dashboard, HaSnapshot>? = null

  /**
   * Every entity's current state, with the device registry, for a host that renders no one
   * dashboard (the Wear sync). It reads no dashboard config, so it works whatever the default
   * dashboard is: an auto-generated Overview or a strategy dashboard, which [loadDashboard]
   * refuses. [snapshotFetchedAtMs] with a null url path says when it was fetched. Sessions without
   * a dashboard-free read return the default dashboard's snapshot.
   */
  suspend fun loadSnapshot(): HaSnapshot = loadDashboard(null).second

  /** What each device is called, by its id in the registry; empty for sessions that can't ask. */
  suspend fun deviceNames(): Map<String, String> = emptyMap()

  /**
   * When the snapshot the last [loadDashboard] for [urlPath] returned was fetched from Home
   * Assistant, in epoch milliseconds — or null when it was fetched by that call. A session that
   * serves a cached snapshot (the app backgrounded, the network down) answers with the cache's
   * time, so a consumer that stamps values (the Wear sync) can say how old they really are instead
   * of stamping them as fresh.
   */
  fun snapshotFetchedAtMs(urlPath: String?): Long? = null

  /**
   * A dashboard's Lovelace config as Home Assistant stores it, for an agent to edit. Null for
   * sessions that can't read it (demo, offline).
   */
  suspend fun fetchDashboardConfig(urlPath: String?): JsonObject? = null

  /**
   * Save [config] as a dashboard's Lovelace config in Home Assistant and return the config it
   * replaced, for undo. Sessions that can't write to Home Assistant refuse.
   */
  suspend fun replaceDashboardConfig(urlPath: String?, config: JsonObject): JsonObject =
    throw UnsupportedOperationException("This session can't save dashboards to Home Assistant.")

  /**
   * Save [config] only if Home Assistant still holds [expected], the config the edit started from;
   * otherwise throw [ee.schimke.ha.client.dashboard.DashboardConflictException] and write nothing.
   * The dashboard editor saves and undoes through this so another client's change is never lost.
   */
  suspend fun compareAndReplaceDashboardConfig(
    urlPath: String?,
    expected: JsonObject,
    config: JsonObject,
  ): Unit =
    throw UnsupportedOperationException("This session can't save dashboards to Home Assistant.")

  /**
   * Add [starter] to Home Assistant as a dashboard of its own and return its URL path. Home
   * Assistant refuses anyone who isn't an administrator; sessions that can't write to it refuse
   * everyone.
   */
  suspend fun addStarterDashboard(starter: StarterDashboard): String =
    throw UnsupportedOperationException("This session can't save dashboards to Home Assistant.")

  /**
   * Fetch HA's `get_config` payload — version + `internal_url` / `external_url` — and the public
   * address it answers on ([HaInstanceConfig.publicUrl]). Live sessions round-trip the WebSocket;
   * demo / offline sessions return null so callers can skip the persist-public-URL side effect.
   */
  suspend fun fetchInstanceConfig(): HaInstanceConfig? = null

  /**
   * Fire-and-await an HA service call. The dashboard's `HaActionDispatcher` invokes this when a
   * Lovelace tap action decodes to `CallService` / `Toggle`. Default does nothing so sessions that
   * can't talk to HA (demo, tests) opt out cleanly.
   */
  suspend fun callService(
    domain: String,
    service: String,
    entityId: String? = null,
    serviceData: JsonObject = JsonObject(emptyMap()),
  ): Unit = Unit

  /**
   * Fetch recorder history for [entityIds] over the last [hours]. The card-history screen calls
   * this to draw a chart for whatever entities a card references. Keyed by entity id; each value is
   * the entity's state changes in chronological order, with the attributes `attributeHistory`
   * charts for the domains it covers (a thermostat's temperatures). Sessions that can't reach HA's
   * recorder (offline) default to empty.
   */
  suspend fun fetchHistory(
    entityIds: List<String>,
    hours: Int = 24,
  ): Map<String, List<HistoryPoint>> = emptyMap()

  /**
   * HA's `notify.mobile_app_<device>` messages for the `mobile_app` registration [webhookId], while
   * collected: subscribed on every connection (HA only pushes over an open socket) and confirmed to
   * HA as each lands. Empty for sessions with no live HA behind them.
   */
  fun pushNotifications(webhookId: String): Flow<HaPushNotification> = emptyFlow()

  /**
   * Cameras' WebRTC streams, set up through Home Assistant. Null for sessions with no live HA
   * behind them (demo, offline).
   */
  val cameraWebRtc: CameraWebRtc?
    get() = null

  /** Fires [eventType] on HA's bus, as a notification's action button does. */
  suspend fun fireEvent(eventType: String, eventData: JsonObject): Unit = Unit

  /**
   * Dismiss a single persistent notification by id — removes it from HA's bell-icon list. Live
   * sessions round-trip `persistent_notification.dismiss`; HA then re-broadcasts the shortened list
   * over the subscription. Sessions that can't observe notifications (demo, offline) no-op.
   */
  suspend fun dismissNotification(notificationId: String): Unit = Unit

  /**
   * Clear every persistent notification at once (`persistent_notification.dismiss_all`). Default
   * no-op for sessions with nothing to clear.
   */
  suspend fun dismissAllNotifications(): Unit = Unit

  /**
   * A new long-lived access token for the signed-in user, named [clientName] in their Home
   * Assistant profile: for a device that reads Home Assistant itself (the watch). Null for sessions
   * that have no user to make one for (demo, offline). Home Assistant refuses a second token with a
   * name already in use, so delete it first ([deleteLongLivedTokens]) to replace one.
   */
  suspend fun createLongLivedToken(clientName: String, lifespanDays: Int): String? = null

  /**
   * Deletes the signed-in user's long-lived access tokens whose name [matches], returning how many
   * went. Sessions with no user to delete them for delete nothing.
   */
  suspend fun deleteLongLivedTokens(matches: (clientName: String) -> Boolean): Int = 0

  suspend fun close()
}

enum class SessionConnectionStatus {
  Failed,
  Connecting,
  Connected,

  /**
   * Intentionally parked — the app backgrounded and we closed the socket cleanly. Distinct from
   * [Failed] so the log paints it as a neutral "Disconnected" rather than a red "Error", and so the
   * foreground reconnect hook knows to reopen it.
   */
  Disconnected,
}

/**
 * Live session backed by an HA WebSocket.
 *
 * Each connect asks [tokens] for an access token, so a session outliving its ~30 minute token mints
 * a new one from the stored refresh token instead of failing every reconnect with `auth_invalid`.
 */
class LiveHaSession(
  override val baseUrl: String,
  private val tokens: HaAccessTokens,
  engine: HttpClientEngine? = null,
  /** Where the socket connects, when not [baseUrl]: see [HaConfig.endpointUrl]. */
  endpointUrl: String = baseUrl,
  /** Told of each step of connecting, for the connection log. Called from any thread. */
  private val onConnectionEvent: (ConnectionEvent) -> Unit = {},
) : HaSession, TerrazzoSession {
  /** A session pinned to one access token, never refreshed. */
  constructor(
    baseUrl: String,
    accessToken: String,
    engine: HttpClientEngine? = null,
  ) : this(baseUrl, HaAccessTokens(accessToken), engine)

  override val accessToken: String?
    get() = tokens.current

  override val needsReauth: StateFlow<Boolean>
    get() = tokens.needsReauth

  // The token the latest connect offered, so an `auth_invalid` reply invalidates that one.
  @Volatile private var offeredToken: String? = null

  private val client =
    HaClient(
      HaConfig(
        baseUrl = baseUrl,
        accessToken = tokens.current.orEmpty(),
        endpointUrl = endpointUrl,
      ),
      engine = engine,
      accessTokenProvider = {
        val before = tokens.current
        val asked = TimeSource.Monotonic.markNow()
        tokens.get().also {
          offeredToken = it
          if (it != before) onConnectionEvent(ConnectionEvent.TokenRenewed(asked.elapsedNow()))
        }
      },
    )
  private val _liveStates = MutableStateFlow<HaSnapshot?>(null)
  override val liveStates: StateFlow<HaSnapshot?> = _liveStates.asStateFlow()
  private val _connectionStatus = MutableStateFlow(SessionConnectionStatus.Connecting)
  override val connectionStatus: StateFlow<SessionConnectionStatus> = _connectionStatus
  private val _notifications = MutableStateFlow<List<HaNotification>>(emptyList())
  override val notifications: StateFlow<List<HaNotification>> = _notifications.asStateFlow()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  // True while we've intentionally parked the socket (app backgrounded
  // via [disconnect]). Gates the state bridge so the HaClient.Disconnected
  // that follows surfaces as a clean [SessionConnectionStatus.Disconnected]
  // rather than [Failed] — an *unexpected* mid-flight death (parked ==
  // false) still maps to Failed so the reconnect loop wakes up.
  @Volatile private var parked = false

  // Counts the times it was parked, so a connect begun before one doesn't open a socket after it:
  // nobody would close that one, and its pings would go on in the background.
  @Volatile private var parkings = 0

  // When the current connection was made, to say how long a dropped one lasted.
  @Volatile private var connectedAt: TimeMark? = null

  init {
    // Bridge the underlying socket's state into our session status so
    // a mid-flight disconnect (read loop catches a throwable, peer
    // hangs up) flips us to Failed. Without this, the app's
    // RESUMED-state reconnect loop never fires after the WebSocket
    // dies under a long-lived session — the next dashboard switch
    // sees the dead session and surfaces "Software caused connection
    // abort" with no recovery path.
    //
    // A client that has never connected is Disconnected too. That isn't a failure: published as
    // one, it raced the app's first connect, which then waited out a retry's backoff for nothing.
    var begun = false
    client.state
      .onEach { state ->
        if (state != HaClient.ConnectionState.Disconnected) begun = true
        else if (!begun) return@onEach
        when (state) {
          HaClient.ConnectionState.Ready ->
            _connectionStatus.value = SessionConnectionStatus.Connected
          HaClient.ConnectionState.Connecting,
          HaClient.ConnectionState.Authenticating ->
            _connectionStatus.value = SessionConnectionStatus.Connecting
          HaClient.ConnectionState.Disconnected -> {
            val drop = client.lastDrop
            if (!parked && drop?.cause !is NoAnswerException) {
              onConnectionEvent(
                ConnectionEvent.Dropped(drop?.cause, drop?.closeCode, connectedAt?.elapsedNow()),
              )
            }
            _connectionStatus.value =
              if (parked) SessionConnectionStatus.Disconnected else SessionConnectionStatus.Failed
          }
          HaClient.ConnectionState.Error -> _connectionStatus.value = SessionConnectionStatus.Failed
        }
      }
      .launchIn(scope)

    // Bootstrap the persistent-notification stream on every Ready
    // transition. `collectLatest` cancels the previous body when
    // state changes, so a Disconnected → Ready cycle re-seeds and
    // re-subscribes cleanly without doubling up collectors. The
    // previously seen list is kept on the floor in between so the
    // UI doesn't blink to empty during a brief reconnect.
    scope.launch {
      client.state.collectLatest { state ->
        if (state != HaClient.ConnectionState.Ready) return@collectLatest
        try {
          _notifications.value = client.fetchPersistentNotifications()
        } catch (_: Throwable) {
          currentCoroutineContext().ensureActive()
        }
        val events =
          try {
            client.subscribeEvents("persistent_notifications_updated")
          } catch (_: Throwable) {
            currentCoroutineContext().ensureActive()
            null
          }
        events?.collect {
          // The event payload is empty — HA only signals
          // "something changed". Refetch to learn what.
          try {
            _notifications.value = client.fetchPersistentNotifications()
          } catch (_: Throwable) {
            currentCoroutineContext().ensureActive()
          }
        }
      }
    }

    // Live entity states, as the shared Wasm / desktop host does: on every Ready transition
    // subscribe to `state_changed`, fetch every state once, then patch it per event. Each socket
    // gets its own subscription, so a reconnect re-arms it; until then the feed reads null rather
    // than a stale connection's states.
    scope.launch {
      client.state.collectLatest { state ->
        if (state != HaClient.ConnectionState.Ready) {
          _liveStates.value = null
          return@collectLatest
        }
        try {
          val events = client.subscribeEvents("state_changed")
          stateSnapshots(events) { client.snapshot().copy(devices = devices(), areas = areas()) }
            .collect {
              CaptureTap.active?.states(it)
              _liveStates.value = it
            }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          // Without the feed cards would silently go stale. Drop the socket, as the shared host
          // does, so the app's reconnect loop re-arms it on a fresh connection.
          _liveStates.value = null
          if (client.state.value == HaClient.ConnectionState.Ready)
            onConnectionEvent(ConnectionEvent.StatesFailed(e))
          runCatching { client.disconnect() }
        }
      }
    }
  }

  // What `terrazzo/info` answered on this connection; null until asked, and again after a
  // reconnect, since the integration may have been updated or removed in between.
  private val integrationLock = Mutex()
  private var integration: TerrazzoIntegration? = null

  override suspend fun terrazzoIntegration(): TerrazzoIntegration? = integrationLock.withLock {
    integration
      ?: try {
        client.detectTerrazzo().also { integration = it }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        // Not reachable right now: ask again on the next call rather than remember a guess.
        null
      }
  }

  /**
   * Whether the integration offers [capability] to this user: false when it is absent, needs a
   * newer client, or leaves the capability out; null when it predates `terrazzo/info` (or can't be
   * asked), so the caller tries the command itself as before.
   */
  private suspend fun offers(capability: (TerrazzoCapabilities) -> Any?): Boolean? =
    when (val found = terrazzoIntegration()) {
      is TerrazzoIntegration.Installed -> capability(found.info.capabilities) != null
      TerrazzoIntegration.Absent,
      is TerrazzoIntegration.Unsupported -> false
      is TerrazzoIntegration.TooOld,
      null -> null
    }

  // One connect at a time: the app's loop and the dashboard list both ask as a session starts, and
  // the second would report Connecting again over the connection the first had just made.
  private val connectLock = Mutex()

  override suspend fun connect() {
    val visit = parkings
    parked = false
    connectLock.withLock {
      if (parkings != visit) return
      if (client.state.value == HaClient.ConnectionState.Ready) {
        _connectionStatus.value = SessionConnectionStatus.Connected
        return
      }
      integrationLock.withLock { integration = null }
      _connectionStatus.value = SessionConnectionStatus.Connecting
      onConnectionEvent(ConnectionEvent.Connecting)
      val started = TimeSource.Monotonic.markNow()
      try {
        try {
          client.connect()
        } catch (e: HaAuthInvalidException) {
          // The token expired or was revoked: drop it and connect once more, which mints a fresh
          // one from the refresh token. A session pinned to one token fails here as before.
          if (!tokens.canRefresh) throw e
          offeredToken?.let { tokens.invalidate(it) }
          client.connect()
        }
        if (parkings != visit) {
          runCatching { client.disconnect() }
          _connectionStatus.value = SessionConnectionStatus.Disconnected
          return
        }
        _connectionStatus.value = SessionConnectionStatus.Connected
        connectedAt = TimeSource.Monotonic.markNow()
        onConnectionEvent(ConnectionEvent.Connected(started.elapsedNow()))
      } catch (e: Throwable) {
        onConnectionEvent(ConnectionEvent.Failed(e, started.elapsedNow()))
        _connectionStatus.value = SessionConnectionStatus.Failed
        throw e
      }
    }
  }

  override suspend fun checkConnection(): Boolean {
    if (client.checkAlive()) return true
    // Told here, not by the state bridge, which can miss a state that [connect] replaces at once.
    if (client.lastDrop?.cause is NoAnswerException)
      onConnectionEvent(
        ConnectionEvent.Dropped(client.lastDrop?.cause, null, connectedAt?.elapsedNow()),
      )
    return false
  }

  override suspend fun disconnect() {
    if (!parked) onConnectionEvent(ConnectionEvent.Parked)
    parked = true
    parkings++
    // Published before the socket goes, so nothing picks this session as connected while it closes.
    _connectionStatus.value = SessionConnectionStatus.Disconnected
    runCatching { client.disconnect() }
    _connectionStatus.value = SessionConnectionStatus.Disconnected
  }

  override suspend fun listDashboards(): List<DashboardSummary> = client.listRenderableDashboards()

  override suspend fun loadDashboard(urlPath: String?): Pair<Dashboard, HaSnapshot> =
    coroutineScope {
      // Read alongside the dashboard and states, never in front of them; bounded and best effort.
      val unit = async { temperatureUnit() }
      val user = async { userId() }
      val dashboard = client.fetchDashboard(urlPath)
      val snapshot =
        client
          .snapshot()
          .copy(
            devices = devices(),
            areas = areas(),
            temperatureUnit = unit.await(),
            userId = user.await(),
          )
      dashboard to snapshot.withCardData(loadCardData(dashboard, snapshot.states))
    }

  /**
   * The history [dashboard]'s history graphs plot, the long-term statistics its statistics cards
   * draw, the forecasts its weather cards show and what is on its to-do lists and calendars.
   * Bounded and best effort: without them those cards draw their empty states, and the next load
   * asks again.
   */
  override suspend fun loadCardData(
    dashboard: Dashboard,
    states: Map<String, EntityState>,
  ): HaSnapshot {
    val lists = listRequests(dashboard)
    val windows = historyWindows(dashboard)
    val forecasts = forecastRequests(dashboard)
    val statistics = statisticsRequests(dashboard)
    if (windows.isEmpty() && forecasts.isEmpty() && statistics.isEmpty() && lists.isEmpty())
      return HaSnapshot()
    val loaded =
      withTimeoutOrNull(DATA_CARD_WAIT) {
        val now = Clock.System.now()
        val history = buildMap {
          windows.entries.groupBy({ it.value }, { it.key }).forEach { (hours, ids) ->
            runCatching { client.fetchHistory(ids, now - hours.hours, now) }
              .onSuccess(::putAll)
              .onFailure { if (it is CancellationException) throw it }
          }
        }
        val byType = forecasts.mapValues { (type, ids) ->
          runCatching { client.fetchForecasts(ids.toList(), type) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(emptyMap())
        }
        HaSnapshot(
          history = history,
          forecasts = forecastsByEntity(byType),
          listItems = client.fetchListItems(lists),
          cardStatistics = client.fetchCardStatistics(statistics, states, now),
        )
      }
    return loaded ?: HaSnapshot()
  }

  override suspend fun loadListItems(requests: ListRequests): Map<String, JsonArray> =
    client.fetchListItems(requests)

  override suspend fun deviceNames(): Map<String, String> = client.fetchDeviceNames()

  override suspend fun loadSnapshot(): HaSnapshot = coroutineScope {
    val unit = async { temperatureUnit() }
    val user = async { userId() }
    client
      .snapshot()
      .copy(
        devices = devices(),
        areas = areas(),
        temperatureUnit = unit.await(),
        userId = user.await(),
      )
  }

  // The instance's unit system: asked once a session. An instance that doesn't answer (or refuses
  // get_config) isn't asked again, so it never costs a reload or reconnect a wait; its cards use
  // the
  // entity's own unit, then °C.
  @Volatile private var temperatureUnitAsked = false
  @Volatile private var temperatureUnitCache: String? = null

  private suspend fun temperatureUnit(): String? {
    if (temperatureUnitAsked) return temperatureUnitCache
    return client.fetchTemperatureUnit().also {
      temperatureUnitCache = it
      temperatureUnitAsked = true
    }
  }

  // Who is signed in, for a dashboard's `user` conditions: one answer a session, asked once like
  // the
  // unit system. Without it those conditions can't be checked, and show their cards.
  @Volatile private var userIdAsked = false
  @Volatile private var userIdCache: String? = null

  private suspend fun userId(): String? {
    if (userIdAsked) return userIdCache
    return client.fetchUserId().also {
      userIdCache = it
      userIdAsked = true
    }
  }

  // Which device is behind each entity changes rarely: read once a session. A failure (an older
  // Home Assistant, a refused registry) leaves cards on their generic designs and is retried.
  @Volatile private var deviceCache: Map<String, ee.schimke.ha.design.DeviceInfo>? = null

  private suspend fun devices(): Map<String, ee.schimke.ha.design.DeviceInfo> =
    deviceCache
      ?: runCatching { client.fetchDevices() }.getOrNull()?.also { deviceCache = it }
      ?: emptyMap()

  // The rooms entities are placed in: as rare a change as the devices, so read once a session too.
  // A failure leaves the room controls without rooms and is retried.
  @Volatile private var areaCache: Map<String, HaArea>? = null

  private suspend fun areas(): Map<String, HaArea> =
    areaCache
      ?: runCatching { client.fetchAreas() }.getOrNull()?.also { areaCache = it }
      ?: emptyMap()

  override suspend fun fetchInstanceConfig(): HaInstanceConfig {
    val config = client.fetchConfig()
    // Marketplace installs can finish without a socket reconnect.
    integrationLock.withLock {
      if (integration == TerrazzoIntegration.Absent && "terrazzo" in config.components) {
        integration = null
      }
    }
    return config.copy(publicUrl = client.fetchPublicUrl(config.externalUrl))
  }

  override suspend fun wallPanels(): ee.schimke.ha.client.WallPanels? =
    client.wallPanels.takeIf { offers { it.wallPanels } == true }

  override val agentEdits: ee.schimke.ha.client.dashboard.AgentEdits
    get() = client.agentEdits

  override suspend fun dashboardAgent(): ee.schimke.ha.client.dashboard.DashboardAgent =
    if (offers { it.agent } == false) ee.schimke.ha.client.dashboard.DashboardAgent.Off
    else
      try {
        client.terrazzoDashboardAgent()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (_: Exception) {
        ee.schimke.ha.client.dashboard.DashboardAgent.Off
      }

  override suspend fun dashboardChat(
    text: String,
    urlPath: String?,
    view: String?,
    entityIds: List<String>,
    conversationId: String?,
    sessionId: String?,
    a2uiCatalogs: List<String>,
    controlsLocked: Boolean,
  ) =
    client.terrazzoAssist(
      text,
      urlPath,
      view,
      entityIds,
      conversationId,
      sessionId,
      a2uiCatalogs,
      controlsLocked = controlsLocked,
    )

  override suspend fun homeChat(
    text: String,
    conversationId: String?,
    sessionId: String?,
    homeAware: Boolean,
    spoken: Boolean,
    history: List<DashboardChatLine>,
    a2uiCatalogs: List<String>,
    controlsLocked: Boolean,
    over: OpenDashboard?,
  ) =
    client.terrazzoAssist(
      text,
      urlPath = over?.urlPath,
      view = over?.view,
      entityIds = over?.entityIds.orEmpty(),
      conversationId = conversationId,
      sessionId = sessionId,
      a2uiCatalogs = a2uiCatalogs,
      home = homeAware,
      spoken = homeAware && spoken,
      history = if (homeAware) history else emptyList(),
      controlsLocked = homeAware && controlsLocked,
    )

  override suspend fun agentOptions() = client.terrazzoAgentOptions()

  override suspend fun chooseAgent(choice: AgentChoice) = client.terrazzoChooseAgent(choice)

  override suspend fun fixAgent(fix: String) = client.terrazzoFixAgent(fix)

  override suspend fun createLongLivedToken(clientName: String, lifespanDays: Int): String =
    client.createLongLivedAccessToken(clientName, lifespanDays)

  override suspend fun deleteLongLivedTokens(matches: (clientName: String) -> Boolean): Int =
    client.deleteLongLivedAccessTokens(matches)

  override suspend fun fetchDashboardConfig(urlPath: String?): JsonObject =
    client.fetchDashboardConfig(urlPath)

  override suspend fun addStarterDashboard(starter: StarterDashboard): String =
    client.addStarterDashboard(starter)

  override suspend fun replaceDashboardConfig(urlPath: String?, config: JsonObject): JsonObject =
    client.replaceDashboardConfig(config, urlPath)

  override suspend fun compareAndReplaceDashboardConfig(
    urlPath: String?,
    expected: JsonObject,
    config: JsonObject,
  ) = client.compareAndReplaceDashboardConfig(expected, config, urlPath)

  override suspend fun callService(
    domain: String,
    service: String,
    entityId: String?,
    serviceData: JsonObject,
  ) =
    tappedCall(domain, service, entityId, serviceData) {
      client.callService(domain, service, entityId, serviceData)
    }

  override suspend fun fetchHistory(
    entityIds: List<String>,
    hours: Int,
  ): Map<String, List<HistoryPoint>> {
    val end = Clock.System.now()
    return client.fetchHistory(entityIds, end - hours.hours, end, withAttributes = true)
  }

  override fun pushNotifications(webhookId: String): Flow<HaPushNotification> = channelFlow {
    client.state.collectLatest { state ->
      if (state != HaClient.ConnectionState.Ready) return@collectLatest
      try {
        client.pushNotificationChannel(webhookId).collect { event ->
          val notification = HaPushNotification.parse(event) ?: return@collect
          notification.confirmId?.let { id ->
            runCatching { client.confirmPushNotification(webhookId, id) }
          }
          send(notification)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // The channel goes with its socket (or HA refused it: no such registration, or one made
        // by another user). The next Ready re-arms it.
      }
    }
  }

  override val cameraWebRtc: CameraWebRtc
    get() = client.cameraWebRtc

  override suspend fun fireEvent(eventType: String, eventData: JsonObject) =
    client.fireEvent(eventType, eventData)

  override suspend fun servePhone(
    deviceId: String,
    name: String,
    report: suspend () -> JsonObject,
    run: suspend (PhoneCall) -> PhoneAnswer,
  ) {
    client.state.collectLatest { state ->
      if (state != HaClient.ConnectionState.Ready) return@collectLatest
      // Only where the integration says it has them: an older one would answer unknown_command.
      if (offers { it.phoneTools } != true) return@collectLatest
      try {
        coroutineScope {
          client.phoneCalls(deviceId, name, report()).collect { event ->
            val call = PhoneCall.parse(event) ?: return@collect
            // Each call on its own, so a slow function doesn't hold up the next.
            launch {
              val answer =
                try {
                  run(call)
                } catch (e: CancellationException) {
                  throw e
                } catch (e: Exception) {
                  PhoneAnswer.Refused(e.message ?: "The phone couldn't run it")
                }
              try {
                client.answerPhoneCall(deviceId, call.callId, answer)
              } catch (e: CancellationException) {
                throw e
              } catch (_: Exception) {
                // The call timed out at Home Assistant, or the socket went: nothing waits for it.
              }
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        // The subscription goes with its socket (or was refused). The next Ready sends it again.
      }
    }
  }

  override suspend fun registerSilentPush(
    webhookId: String,
    fcmToken: String,
    relayUrl: String,
  ): Pair<String, String>? {
    if (offers { it.push } == false) return null
    val result =
      try {
        client.registerTerrazzoPush(webhookId, fcmToken, relayUrl)
      } catch (refused: HaCommandException) {
        // No Terrazzo integration (an unknown command), or not this user's registration.
        return null
      }
    val url = (result["push_url"] as? JsonPrimitive)?.contentOrNull ?: return null
    val token = (result["push_token"] as? JsonPrimitive)?.contentOrNull ?: return null
    return url to token
  }

  override suspend fun privateDesignServer(): Boolean =
    // `terrazzo/design_server` is still asked when offered: it checks the add-on afresh, where
    // terrazzo/info reports it as last found.
    if (offers { it.designServer } == false) false
    else
      try {
        (client.terrazzoDesignServer()["available"] as? JsonPrimitive)?.booleanOrNull == true
      } catch (refused: HaCommandException) {
        // No Terrazzo integration, or one from before the design add-on.
        false
      }

  override suspend fun linkDesignAccount(token: String, serverUrl: String): Boolean {
    if (token.isBlank() || !isDesignAccountServer(serverUrl)) return false
    if (offers { it.designAccount } == false) return false
    return try {
      val status = client.terrazzoDesignAccount()
      if (!shouldLinkDesignAccount(status, token, serverUrl)) false
      else client.linkTerrazzoDesignAccount(token).linked
    } catch (refused: HaCommandException) {
      // An older integration, not an administrator, or the design server refused the token.
      false
    }
  }

  override suspend fun designAccountLinked(): Boolean {
    if (offers { it.designAccount } == false) return false
    return try {
      client.terrazzoDesignAccount().let { it.linked && !it.rejected }
    } catch (refused: HaCommandException) {
      false
    }
  }

  override suspend fun sharedDesignSelections(): Map<String, String>? =
    if (offers { it.designSelections } == false) null
    else
      try {
        client.terrazzoDesignSelections()
      } catch (refused: HaCommandException) {
        null
      }

  override suspend fun setSharedDesignSelection(card: String, designId: String?) {
    client.setTerrazzoDesignSelection(card, designId)
  }

  override suspend fun customCard(card: CardConfig, dark: Boolean, held: CustomCardDesign?) =
    if (offers { it.customCards } == true) client.terrazzoCustomCard(card, dark, held)
    else CustomCardAnswer(null)

  override suspend fun writeCustomCard(card: CardConfig) = client.writeTerrazzoCustomCard(card)

  override suspend fun customCardWriting(cardType: String) =
    client.terrazzoCustomCardWriting(cardType)

  override suspend fun privateDesignLink(path: String): String? =
    // An administrator's: left out of terrazzo/info for everyone else.
    if (offers { it.designServerOpen } == false) null
    else
      try {
        baseUrl.trimEnd('/') + client.terrazzoDesignLink(path)
      } catch (refused: HaCommandException) {
        // No integration, not an admin, or not a design page.
        null
      }

  override suspend fun takeHeldNotifications(webhookId: String): List<HaPushNotification> =
    if (offers { it.push } == false) emptyList()
    else client.takeTerrazzoPushes(webhookId).mapNotNull { HaPushNotification.parse(it) }

  override suspend fun watchStates(
    webhookId: String,
    entityIds: Collection<String>,
    leaseSeconds: Int,
  ): Int? =
    if (offers { it.push } == false) null
    else
      try {
        client.watchTerrazzoStates(webhookId, entityIds, leaseSeconds)
      } catch (refused: HaCommandException) {
        // No Terrazzo integration, or one older than state wakes, or not registered for push yet.
        null
      }

  override suspend fun dismissNotification(notificationId: String) {
    // Optimistically drop it so the bell/sheet update on the tap
    // without waiting for HA's round-trip; the
    // `persistent_notifications_updated` refetch then confirms the
    // authoritative list (and restores it if the dismiss failed).
    _notifications.value = _notifications.value.filterNot { it.notificationId == notificationId }
    client.dismissNotification(notificationId)
  }

  override suspend fun dismissAllNotifications() {
    _notifications.value = emptyList()
    client.dismissAllNotifications()
  }

  override suspend fun close() {
    if (!parked) onConnectionEvent(ConnectionEvent.Parked)
    parked = true
    client.close()
    scope.cancel()
    _connectionStatus.value = SessionConnectionStatus.Failed
  }
}

/** How long a dashboard load waits for its data cards' history and forecasts. */
private val DATA_CARD_WAIT = 5.seconds
