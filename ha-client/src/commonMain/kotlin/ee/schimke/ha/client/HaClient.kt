package ee.schimke.ha.client

import ee.schimke.ha.client.customcards.CustomCardAnswer
import ee.schimke.ha.client.customcards.CustomCardDesign
import ee.schimke.ha.client.customcards.CustomCardWriting
import ee.schimke.ha.client.customcards.customCardAnswerOf
import ee.schimke.ha.client.customcards.customCardWritingOf
import ee.schimke.ha.client.dashboard.AgentChoice
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.AgentOptions
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatLine
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.client.dashboard.DashboardConflictException
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.StartedAgentEdit
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EVENT_WITHIN_DAYS
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaNotification
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.ListRequests
import ee.schimke.ha.model.StatisticInfo
import ee.schimke.ha.model.StatisticPoint
import ee.schimke.ha.model.StatisticsRequest
import ee.schimke.ha.model.StatisticsSpan
import ee.schimke.ha.model.cardStatistics
import ee.schimke.ha.model.historyAttributes
import ee.schimke.ha.model.historyAttributesOf
import ee.schimke.ha.model.statisticsRequests
import ee.schimke.ha.room.HaArea
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Config for connecting to a Home Assistant instance over its WebSocket API.
 *
 * HA does **not** expose the resolved dashboard/card JSON over REST. The only way to fetch it is
 * via the WebSocket `lovelace/config` command after auth with an access token. See
 * `homeassistant/components/lovelace/websocket.py`.
 */
data class HaConfig(
  val baseUrl: String,
  val accessToken: String,
  /**
   * Where the WebSocket actually connects, when that differs from [baseUrl], the instance's
   * identity. Demo mode names its instance `demo://terrazzo` but talks to an in-process server on
   * loopback.
   */
  val endpointUrl: String = baseUrl,
)

/**
 * HA WebSocket client — open a connection, authenticate with an access token, run commands, read
 * results. Auth protocol:
 *
 * 1. server → `{type:"auth_required"}`
 * 2. client → `{type:"auth", access_token:"…"}`
 * 3. server → `{type:"auth_ok"}` (or `auth_invalid`)
 * 4. client → `{id:N, type:"<cmd>", …}`
 * 5. server → `{id:N, type:"result", success:true, result:…}`
 *
 * The connection is held open; command IDs are monotonic and responses are matched in a receive
 * loop. [subscribeEvents] streams events (such as `state_changed`) over the same connection;
 * [snapshot] reads a point-in-time [HaSnapshot].
 */
class HaClient(
  private val config: HaConfig,
  engine: HttpClientEngine? = null,
  private val accessTokenProvider: (suspend () -> String)? = null,
  /** Supplies the HTTP client, in place of [engine]; see [HaHttpClientFactory]. */
  httpClients: HaHttpClientFactory? = null,
) {
  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
  }
  private val httpClient = engine.orFactory(httpClients).create { install(WebSockets) }
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  // The next command's id. Only [sendCommand] takes one, holding [sessionMutex].
  private var nextId = 1

  // In-flight one-shot commands, each tagged with the socket that issued
  // it. The tag lets teardown fail only the entries for a dying socket, so
  // an interleaved reconnect — whose pending entries carry a different
  // owner — never has its in-flight commands completed out from under it.
  // Ids are globally monotonic and never reused, so a stale socket's ids
  // can't collide with a replacement's.
  private class Pending(
    val owner: DefaultWebSocketSession,
    val deferred: CompletableDeferred<JsonObject>,
  )

  private val pending = mutableMapOf<Int, Pending>()
  private val pendingMutex = Mutex()

  // Long-lived subscriptions keyed by the same request id as the
  // `subscribe_events` ack. The ack lands in [pending] and is consumed
  // once; subsequent `type:"event"` frames carrying that id are routed
  // here forever (well, until [close]). Separate from [pending] so a
  // subscription's lifecycle isn't tied to the one-shot deferred, and
  // tagged with its owning socket for the same scoped-teardown reason.
  /** A live subscription: its socket, and where the receive loop hands each `event` frame. */
  private class Subscription(
    val owner: DefaultWebSocketSession,
    val deliver: (JsonObject) -> Unit,
  )

  private val subscriptions = mutableMapOf<Int, Subscription>()
  private val subscriptionsMutex = Mutex()
  // Guards mutation of [session] / [receiveJob] and serialises [send] so two
  // concurrent commands can't interleave frames on the same socket.
  private val sessionMutex = Mutex()
  private var session: DefaultWebSocketSession? = null
  private var receiveJob: Job? = null

  private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
  val state: StateFlow<ConnectionState> = _state.asStateFlow()

  /** Why a connected socket went without [disconnect] or [close]: see [lastDrop]. */
  class ConnectionDrop(
    /** What broke it; null when the other end closed it. */
    val cause: Throwable?,
    /** The WebSocket close code the other end gave, if it gave one. */
    val closeCode: Int?,
  )

  /** The last unasked-for loss of the socket; null again once [connect] opens a new one. */
  @Volatile
  var lastDrop: ConnectionDrop? = null
    private set

  enum class ConnectionState {
    Disconnected,
    Connecting,
    Authenticating,
    Ready,
    Error,
  }

  /**
   * How long opening the socket and the auth exchange may take. Without a bound, a proxy or captive
   * portal that accepts the upgrade but never speaks would hold [sessionMutex] — and every later
   * command, [disconnect] and [close] — forever, with [state] stuck at Connecting.
   */
  internal var handshakeTimeout: Duration = 30.seconds

  /** How long a command waits for its answer. Tests shorten it. */
  internal var commandTimeoutMillis: Long = COMMAND_TIMEOUT_MILLIS

  suspend fun connect() {
    sessionMutex.withLock {
      if (session != null) return
      _state.value = ConnectionState.Connecting
      var socket: DefaultWebSocketSession? = null
      try {
        val accessToken = accessTokenProvider?.invoke() ?: config.accessToken
        val wsUrl = config.endpointUrl.toWsUrl() + "/api/websocket"
        withTimeout(handshakeTimeout) {
          val s = httpClient.webSocketSession { url(wsUrl) }.also { socket = it }
          handshake(s, accessToken)
        }
      } catch (t: Throwable) {
        // Leave no half-open socket behind and no state that reads as "still connecting".
        _state.value =
          if (t is CancellationException && t !is TimeoutCancellationException) {
            ConnectionState.Disconnected
          } else {
            ConnectionState.Error
          }
        socket?.let { s ->
          withContext(NonCancellable) {
            runCatching { s.close(CloseReason(CloseReason.Codes.PROTOCOL_ERROR, "handshake")) }
          }
        }
        // A timeout is a failed connect, not a cancellation of the caller: reconnect loops rethrow
        // CancellationException and would stop retrying.
        if (t is TimeoutCancellationException) {
          throw IllegalStateException("Home Assistant did not answer within $handshakeTimeout", t)
        }
        throw t
      }

      val s = checkNotNull(socket)
      // Publish the socket before Ready: collectors that react to Ready by subscribing (the
      // `state_changed` feed, notifications) would otherwise race this assignment and fail with
      // "Not connected", leaving that connection without its subscription. A socket dying right
      // away can't overwrite Ready backwards: receiveLoop's teardown waits for [sessionMutex].
      session = s
      lastDrop = null
      receiveJob = scope.launch { receiveLoop(s) }
      _state.value = ConnectionState.Ready
    }
  }

  private suspend fun handshake(s: DefaultWebSocketSession, accessToken: String) {
    val authRequired = readMessage(s)
    require(authRequired["type"]?.jsonPrimitive?.content == "auth_required") {
      "expected auth_required, got $authRequired"
    }
    _state.value = ConnectionState.Authenticating
    s.send(
      json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
          put("type", "auth")
          put("access_token", accessToken)
        },
      ),
    )
    val authResult = readMessage(s)
    if (authResult["type"]?.jsonPrimitive?.content != "auth_ok") {
      throw HaAuthInvalidException("auth rejected: $authResult")
    }
  }

  suspend fun fetchDashboard(urlPath: String? = null): Dashboard {
    val result = fetchDashboardConfig(urlPath)
    if (!result.hasRenderableViews()) throw UnsupportedDashboardException()
    return json.decodeFromJsonElement(Dashboard.serializer(), result)
  }

  /**
   * A dashboard's Lovelace config exactly as Home Assistant stores it (`lovelace/config`): what an
   * agent edits and [replaceDashboardConfig] writes back. A null [urlPath] is the default
   * dashboard.
   */
  suspend fun fetchDashboardConfig(urlPath: String? = null): JsonObject =
    runCommand("lovelace/config") { if (urlPath != null) put("url_path", urlPath) }

  /**
   * Replace a dashboard's Lovelace config with [config] (`lovelace/config/save`) and return the
   * config it replaced, so the caller can offer undo by saving that back. Home Assistant stays the
   * source of truth: it refuses a YAML-mode dashboard or a user without admin rights, and its
   * message comes back as the thrown error.
   */
  suspend fun replaceDashboardConfig(config: JsonObject, urlPath: String? = null): JsonObject {
    val previous = fetchDashboardConfig(urlPath)
    // The save answers with a null result, which runCommand would read as an object.
    awaitCommand("lovelace/config/save") {
      put("config", config)
      if (urlPath != null) put("url_path", urlPath)
    }
    return previous
  }

  private val dashboardWriteMutex = Mutex()

  /**
   * Check the loaded baseline immediately before saving. HA has no compare-and-swap/revision
   * argument, so this detects observed conflicts; an external writer can still race this pair of
   * WebSocket commands. Serialize this client's writes, including undo, through this method.
   */
  suspend fun compareAndReplaceDashboardConfig(
    expected: JsonObject,
    config: JsonObject,
    urlPath: String? = null,
  ) = dashboardWriteMutex.withLock {
    if (fetchDashboardConfig(urlPath) != expected) throw DashboardConflictException()
    awaitCommand("lovelace/config/save") {
      put("config", config)
      if (urlPath != null) put("url_path", urlPath)
    }
    Unit
  }

  /**
   * Fetch the HA instance's `config` payload — same shape `GET /api/config` returns over REST,
   * exposed here over the already-open WebSocket so we don't pay a separate TCP/TLS handshake. Used
   * to pick up the user's configured `external_url` (Nabu Casa / reverse-proxy hostname) so the app
   * can route over the public URL when away from the LAN.
   */
  suspend fun fetchConfig(): HaInstanceConfig = instanceConfigOf(runCommand("get_config"))

  /**
   * The https address this Home Assistant answers on from the internet, or null when it has none.
   *
   * Asks `network/url` (open to every user), which works out the address Home Assistant itself
   * uses. The `external_url` in `get_config` is only a manual override: it is null for a home on
   * Home Assistant Cloud, whether at its `ui.nabu.casa` name or a custom domain.
   * [configuredExternalUrl] is that override, used when the server doesn't answer `network/url`.
   */
  suspend fun fetchPublicUrl(configuredExternalUrl: String?): String? {
    val urls =
      try {
        runCommand("network/url")
      } catch (e: HaCommandException) {
        JsonObject(emptyMap())
      }
    return publicUrlOf(urls, configuredExternalUrl)
  }

  /**
   * The device behind each entity, for device-specific card designs. The entity registry's display
   * list (`config/entity_registry/list_for_display`, open to every user) gives each entity's
   * integration, translation key, display precision (`dp`) and device id; the device registry
   * (`config/device_registry/list`) adds manufacturer and model. Without the device registry,
   * entities keep what the first gives, the device id included: that is what lets a card configured
   * by device (a Bambu Lab printer) find its entities for every user.
   */
  suspend fun fetchDevices(): Map<String, DeviceInfo> {
    val entities =
      runCommand("config/entity_registry/list_for_display")["entities"] as? JsonArray
        ?: return emptyMap()
    val devices = runCatching {
      runCommandArray("config/device_registry/list")
    }
      .getOrDefault(JsonArray(emptyList()))
      .mapNotNull { it as? JsonObject }
      .associateBy { it["id"]?.nullableString() }
    return entities
      .mapNotNull { it as? JsonObject }
      .mapNotNull { entity ->
        val id = entity["ei"]?.nullableString() ?: return@mapNotNull null
        val deviceId = entity["di"]?.nullableString()
        val device = deviceId?.let { devices[it] }
        val info =
          DeviceInfo(
            integration = entity["pl"]?.nullableString(),
            manufacturer = device?.get("manufacturer")?.nullableString(),
            model = device?.get("model")?.nullableString(),
            translationKey = entity["tk"]?.nullableString(),
            displayPrecision = (entity["dp"] as? JsonPrimitive)?.intOrNull,
            deviceId = deviceId,
            // The entity's own area, else its device's: Home Assistant's frontend resolves it so.
            areaId = entity["ai"]?.nullableString() ?: device?.get("area_id")?.nullableString(),
            entityCategory = entityCategoryOf(entity["ec"]),
            hidden = (entity["hb"] as? JsonPrimitive)?.booleanOrNull == true,
          )
        (id to info).takeIf { info != DeviceInfo() }
      }
      .toMap()
  }

  /**
   * Home Assistant's areas (`config/area_registry/list`) by id: the rooms [fetchDevices] places
   * entities in.
   */
  suspend fun fetchAreas(): Map<String, HaArea> =
    runCommandArray("config/area_registry/list")
      .mapNotNull { element ->
        val area = element as? JsonObject ?: return@mapNotNull null
        val id = area["area_id"]?.nullableString() ?: return@mapNotNull null
        HaArea(
          id = id,
          name = area["name"]?.nullableString() ?: id,
          floorId = area["floor_id"]?.nullableString(),
          icon = area["icon"]?.nullableString(),
          aliases =
            (area["aliases"] as? JsonArray).orEmpty().mapNotNull {
              (it as? JsonPrimitive)?.contentOrNull
            },
        )
      }
      .associateBy { it.id }

  /**
   * Register a new storage-mode dashboard (`lovelace/dashboards/create`) at [urlPath], which HA
   * requires to contain a hyphen, and save [config] as its first Lovelace config: a dashboard HA
   * just created has none, and reading it would fail. Admin only; HA's refusal is the thrown error.
   */
  suspend fun createDashboard(
    urlPath: String,
    title: String,
    config: JsonObject,
    icon: String? = null,
  ): DashboardSummary {
    runCommand("lovelace/dashboards/create") {
      put("url_path", urlPath)
      put("title", title)
      put("mode", "storage")
      put("show_in_sidebar", true)
      put("require_admin", false)
      if (icon != null) put("icon", icon)
    }
    awaitCommand("lovelace/config/save") {
      put("config", config)
      put("url_path", urlPath)
    }
    return DashboardSummary(urlPath = urlPath, title = title, icon = icon)
  }

  /**
   * What each device is called (the name its owner gave it, else its own), by device id. A user
   * whose Home Assistant refuses the device registry gets none.
   */
  suspend fun fetchDeviceNames(): Map<String, String> =
    try {
      runCommandArray("config/device_registry/list")
        .mapNotNull { it as? JsonObject }
        .mapNotNull { device ->
          val id = device["id"]?.nullableString() ?: return@mapNotNull null
          val name = device["name_by_user"]?.nullableString() ?: device["name"]?.nullableString()
          name?.takeIf { it.isNotBlank() }?.let { id to it }
        }
        .toMap()
    } catch (_: HaCommandException) {
      emptyMap()
    }

  /**
   * The states of [entityIds] alone, and each change to them (`subscribe_entities`), in Home
   * Assistant's compressed form: fold each event into a snapshot with [withEntityChanges]. The
   * first event carries every one of them. Ends as [subscribeEvents] does not: cancelling the
   * collection unsubscribes, and it fails when the socket goes.
   *
   * Home Assistant reads an empty list as every entity, so an empty [entityIds] is refused.
   */
  fun subscribeEntities(entityIds: Set<String>): Flow<JsonObject> {
    require(entityIds.isNotEmpty()) { "name at least one entity" }
    return subscription("subscribe_entities", lossless = true) {
      put("entity_ids", buildJsonArray { entityIds.sorted().forEach { add(it) } })
    }
  }

  /** Top-level Lovelace dashboards registered in `lovelace/dashboards`. */
  suspend fun listDashboards(): List<DashboardSummary> {
    val result = runCommandArray("lovelace/dashboards/list")
    return result
      .mapNotNull { it as? JsonObject }
      .map { obj ->
        DashboardSummary(
          urlPath = obj["url_path"]?.nullableString(),
          title = obj["title"]?.nullableString() ?: "(untitled)",
          icon = obj["icon"]?.nullableString(),
        )
      }
  }

  /** Every entity's state. One that can't be read is left out, rather than losing all of them. */
  suspend fun fetchStates(): Map<String, EntityState> =
    runCommandArray("get_states").mapNotNull(::entityStateOf).associateBy { it.entityId }

  suspend fun snapshot(): HaSnapshot = HaSnapshot(states = fetchStates())

  /**
   * [snapshot] with the device registry ([fetchDevices]), what a card configured by device (a Bambu
   * Lab printer) resolves through. A registry that can't be read leaves it out.
   */
  suspend fun snapshotWithDevices(): HaSnapshot = coroutineScope {
    // The unit system is read alongside the states, never in front of them.
    val unit = async { fetchTemperatureUnit() }
    val user = async { fetchUserId() }
    val devices =
      try {
        fetchDevices()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        emptyMap()
      }
    snapshot().copy(devices = devices, temperatureUnit = unit.await(), userId = user.await())
  }

  /**
   * Home Assistant's configured temperature unit ([HaInstanceConfig.temperatureUnit]), what climate
   * cards show their temperatures in. Best effort and bounded by [timeout]: null when `get_config`
   * fails, is refused (a proxy that allows only some commands) or doesn't answer in time, and cards
   * fall back to the entity's own unit, then °C. Only the caller's own cancellation propagates.
   */
  suspend fun fetchTemperatureUnit(timeout: Duration = CONFIG_TIMEOUT): String? =
    try {
      withTimeoutOrNull(timeout) { fetchConfig().temperatureUnit }
    } catch (e: CancellationException) {
      // A timeout inside the command is not the caller's cancellation: only rethrow that.
      currentCoroutineContext().ensureActive()
      null
    } catch (e: Exception) {
      null
    }

  /**
   * The signed-in user's id (`auth/current_user`), for a dashboard's `user` conditions; null under
   * the same terms as [fetchTemperatureUnit].
   */
  suspend fun fetchUserId(timeout: Duration = CONFIG_TIMEOUT): String? =
    try {
      withTimeoutOrNull(timeout) {
        (runCommand("auth/current_user")["id"] as? JsonPrimitive)?.contentOrNull
      }
    } catch (e: CancellationException) {
      currentCoroutineContext().ensureActive()
      null
    } catch (e: Exception) {
      null
    }

  /**
   * Call a Home Assistant service (`call_service` WebSocket command).
   *
   * Mirrors the shape Lovelace tap actions produce — a `domain.service` targeting an optional
   * entity, with arbitrary extra data. The dashboard-side `HaActionDispatcher` decodes button taps
   * into [HaAction.CallService][ee.schimke.ha.rc.components.HaAction.CallService] payloads and
   * routes them here.
   *
   * Returns when HA acknowledges the command. Errors propagate as exceptions out of `awaitCommand`
   * so callers can surface them.
   */
  suspend fun callService(
    domain: String,
    service: String,
    entityId: String? = null,
    serviceData: JsonObject = JsonObject(emptyMap()),
    target: JsonObject? = null,
  ) {
    runCommand("call_service") {
      put("domain", domain)
      put("service", service)
      if (serviceData.isNotEmpty()) put("service_data", serviceData)
      when {
        target != null && target.isNotEmpty() -> put("target", target)
        entityId != null -> put("target", buildJsonObject { put("entity_id", entityId) })
      }
    }
  }

  /**
   * Subscribe to a Home Assistant event type and stream every matching event over the returned
   * [SharedFlow]. Cold callers see only events that arrive after they start collecting; nothing is
   * buffered for late subscribers beyond a small backlog so a brief composition gap doesn't drop
   * the newest emit.
   *
   * The subscription lives until [close] (or until the socket dies and the receive loop clears the
   * registry). HA's `unsubscribe_events` command isn't surfaced — callers either care for the
   * session's lifetime or not at all.
   */
  suspend fun subscribeEvents(eventType: String): SharedFlow<JsonObject> {
    val s = session ?: throw CommandNotSentException("Not connected — call connect() first")
    val flow =
      MutableSharedFlow<JsonObject>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
      )
    val deferred = CompletableDeferred<JsonObject>()
    val id =
      sendCommand(s, "subscribe_events", deferred, deliver = { flow.tryEmit(it) }) {
        put("event_type", eventType)
      }
    try {
      val resp = deferred.awaitAnswer("subscribe_events", commandTimeoutMillis)
      val success = resp["success"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true
      if (!success) {
        val err = resp["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content ?: "unknown"
        subscriptionsMutex.withLock { subscriptions.remove(id) }
        error("HA subscribe_events($eventType) failed: $err")
      }
      return flow.asSharedFlow()
    } catch (t: Throwable) {
      subscriptionsMutex.withLock { subscriptions.remove(id) }
      throw t
    } finally {
      pendingMutex.withLock { pending.remove(id) }
    }
  }

  /**
   * HA's local push channel for this device's `mobile_app` registration ([webhookId]): every
   * `notify.mobile_app_<device>` message while collected. HA only routes notifications here while
   * the socket is open, and the registration must have asked for it
   * (`app_data.push_websocket_channel`). With confirmation on, HA waits for
   * [confirmPushNotification] and otherwise falls back to the registration's push URL, if any.
   */
  fun pushNotificationChannel(webhookId: String): Flow<JsonObject> =
    subscription("mobile_app/push_notification_channel", lossless = true) {
      put("webhook_id", webhookId)
      put("support_confirm", true)
    }

  /**
   * This phone's presence with the Terrazzo integration (`terrazzo/phone/subscribe`): [report] says
   * what Android lets the app reach, and each event while collected is a call for it to answer with
   * [answerPhoneCall] ([PhoneCall.parse]). The integration forgets the phone when the collection
   * ends. Fails with [HaCommandException] without the integration (`unknown_command`).
   */
  fun phoneCalls(deviceId: String, name: String, report: JsonObject): Flow<JsonObject> =
    subscription("terrazzo/phone/subscribe", lossless = true) {
      put("device_id", deviceId)
      put("name", name)
      put("report", report)
    }

  /** Answers the call [callId] that [phoneCalls] delivered to [deviceId]. */
  suspend fun answerPhoneCall(deviceId: String, callId: String, answer: PhoneAnswer) {
    // Answered with no result: awaitCommand, since runCommand reads a null result as an object.
    awaitCommand("terrazzo/phone/result") {
      put("device_id", deviceId)
      put("call_id", callId)
      when (answer) {
        is PhoneAnswer.Result -> put("result", answer.value)
        is PhoneAnswer.Refused -> put("error", answer.reason)
      }
    }
  }

  /** Cameras' WebRTC streams, set up over this connection. */
  val cameraWebRtc: CameraWebRtc =
    object : CameraWebRtc {
      override suspend fun clientConfig(entityId: String): WebRtcClientConfig? =
        try {
          WebRtcClientConfig.parse(
            runCommand("camera/webrtc/get_client_config") { put("entity_id", entityId) },
          )
        } catch (e: HaCommandException) {
          // No WebRTC for this camera, or a Home Assistant from before these commands (2024.11).
          if (e.code in NO_WEBRTC_CODES) null else throw e
        }

      override fun offer(entityId: String, sdp: String): Flow<WebRtcSignal> =
        subscription("camera/webrtc/offer", lossless = true) {
            put("entity_id", entityId)
            put("offer", sdp)
          }
          .mapNotNull(WebRtcSignal::parse)

      override suspend fun addCandidate(
        entityId: String,
        sessionId: String,
        candidate: WebRtcCandidate,
      ) {
        awaitCommand("camera/webrtc/candidate") {
          put("entity_id", entityId)
          put("session_id", sessionId)
          put(
            "candidate",
            buildJsonObject {
              put("candidate", candidate.candidate)
              candidate.sdpMid?.let { put("sdpMid", it) }
              candidate.sdpMLineIndex?.let { put("sdpMLineIndex", it) }
            },
          )
        }
      }
    }

  /** Tells HA a [pushNotificationChannel] message arrived (its `hass_confirm_id`). */
  suspend fun confirmPushNotification(webhookId: String, confirmId: String) {
    awaitCommand("mobile_app/push_notification_confirm") {
      put("webhook_id", webhookId)
      put("confirm_id", confirmId)
    }
  }

  /**
   * The Terrazzo integration's silent push for this device's registration ([webhookId]): records
   * the app's FCM [fcmToken] and the [relayUrl] that wakes it, and answers the `push_url` and
   * `push_token` to give HA's registration. Fails with [HaCommandException] when the integration
   * isn't installed (`unknown_command`) or the registration isn't this user's.
   */
  suspend fun registerTerrazzoPush(
    webhookId: String,
    fcmToken: String,
    relayUrl: String,
  ): JsonObject =
    runCommand("terrazzo/push/register") {
      put("webhook_id", webhookId)
      put("fcm_token", fcmToken)
      put("relay_url", relayUrl)
    }

  /**
   * Whether this Home Assistant runs the Terrazzo card design add-on: the integration's answer
   * (`available`, and with it `url`, where its API is reached with this connection's token). Fails
   * with [HaCommandException] when the integration isn't installed (`unknown_command`).
   */
  suspend fun terrazzoDesignServer(): JsonObject = runCommand("terrazzo/design_server")

  /**
   * The Terrazzo integration's link to a card design server account (`terrazzo/design_account`):
   * whether one is linked, which, and whether this user may link one. Never the token.
   */
  suspend fun terrazzoDesignAccount(): DesignAccountStatus =
    DesignAccountStatus.of(runCommand("terrazzo/design_account"))

  /**
   * Links the design server account [token] is a device token of to this Home Assistant
   * (`terrazzo/design_account/link`, an administrator's), so every client signed in to it draws
   * that account's private designs. The integration checks the token with the design server first.
   */
  suspend fun linkTerrazzoDesignAccount(token: String): DesignAccountStatus =
    DesignAccountStatus.of(runCommand("terrazzo/design_account/link") { put("token", token) })

  /**
   * The Terrazzo integration's `terrazzo/info`: its protocol, version and what it offers this user.
   * Fails with [HaCommandException] (`unknown_command`) for an integration older than the command,
   * or none; [detectTerrazzo] tells those apart.
   */
  suspend fun terrazzoInfo(): TerrazzoInfo = terrazzoInfoOf(terrazzoInfoJson())

  internal suspend fun terrazzoInfoJson(): JsonObject = runCommand("terrazzo/info")

  /**
   * Core's `manifest/get`: the installed [domain]'s manifest (`version` among it, for a custom
   * integration). Fails with [HaCommandException] (`not_found`) when there is no such integration.
   */
  suspend fun integrationManifest(domain: String): JsonObject =
    runCommand("manifest/get") { put("integration", domain) }

  /** The wall panels this Home Assistant knows (`terrazzo/wall_panels`, an administrator's). */
  val wallPanels: WallPanels =
    object : WallPanels {
      override fun panels(): Flow<List<WallPanel>> =
        subscription("terrazzo/wall_panels/subscribe") {}
          .map { wallAnswer<WallPanelList>(it).panels }

      override suspend fun content(panelId: String): List<WallDashboard> =
        wallAnswer<WallContent>(
            runCommand("terrazzo/wall_panels/content") { put("panel_id", panelId) },
          )
          .dashboards

      override suspend fun change(panelId: String, change: WallPanelChange) {
        runCommand("terrazzo/wall_panels/update") {
          put("panel_id", panelId)
          put("settings", wallSettings(change))
        }
      }

      override fun watch(panelId: String): Flow<WallFrame> =
        subscription("terrazzo/wall_panels/watch", lossless = true) { put("panel_id", panelId) }
          .map { wallAnswer<WallFrame>(it) }
    }

  /** This Home Assistant user's per-card design selections, shared across their devices. */
  suspend fun terrazzoDesignSelections(): Map<String, String> =
    (runCommand("terrazzo/design_selections/get")["cards"] as? JsonObject)
      .orEmpty()
      .mapNotNull { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { key to it } }
      .toMap()

  /** Select a published design for a card fingerprint, or remove the shared selection. */
  suspend fun setTerrazzoDesignSelection(card: String, designId: String?) {
    runCommand("terrazzo/design_selections/set") {
      put("card", card)
      put("design_id", designId)
    }
  }

  /**
   * The home's design of [card], a custom card no converter draws, from its Card Designs add-on
   * (`terrazzo/custom_cards/build`), if it draws such a card. The document of [held] isn't sent
   * again. Administrators only, as the add-on is.
   */
  suspend fun terrazzoCustomCard(
    card: CardConfig,
    dark: Boolean,
    held: CustomCardDesign? = null,
  ): CustomCardAnswer =
    customCardAnswerOf(
      runCommand("terrazzo/custom_cards/build") {
        put("card", card.raw)
        put("dark", dark)
        held?.let { put("have", it.sha256) }
      },
      held,
    )

  /**
   * Has the home's own AI work out how to draw [card] (`terrazzo/custom_cards/write`), from its
   * code and the shape of its data. It takes minutes and spends the AI provider's credit; the
   * design is then [terrazzoCustomCard]'s.
   */
  suspend fun writeTerrazzoCustomCard(card: CardConfig): CustomCardWriting =
    customCardWritingOf(runCommand("terrazzo/custom_cards/write") { put("card", card.raw) })

  /** How the last [writeTerrazzoCustomCard] goes for a card of [cardType]. */
  suspend fun terrazzoCustomCardWriting(cardType: String): CustomCardWriting =
    customCardWritingOf(runCommand("terrazzo/custom_cards/writing") { put("card_type", cardType) })

  /**
   * A one-time link, on this Home Assistant, that signs a browser in to the design add-on and opens
   * [path] there (a page its API named, such as `/ui-builder/<id>`). Good for a minute. Admins
   * only, as the add-on's panel is.
   */
  suspend fun terrazzoDesignLink(path: String): String =
    runCommand("terrazzo/design_server/open") { put("path", path) }["url"]
      ?.jsonPrimitive
      ?.contentOrNull ?: error("terrazzo/design_server/open answered no link")

  /**
   * The messages the Terrazzo integration held for [webhookId] while the app had no websocket,
   * oldest first, each as HA's push body (`message`, `title`, `data`); each is answered once.
   */
  suspend fun takeTerrazzoPushes(webhookId: String): List<JsonObject> =
    runCommand("terrazzo/push/take") { put("webhook_id", webhookId) }["messages"]
      ?.jsonArray
      ?.mapNotNull { it as? JsonObject }
      .orEmpty()

  /**
   * The entities this device's widgets read ([entityIds]), for the Terrazzo integration to wake the
   * app when one changes, with a lease of [leaseSeconds] (0 for none) while the app follows them
   * itself. Answers the lease granted, in seconds. Fails with [HaCommandException] without the
   * integration, or before [registerTerrazzoPush].
   */
  suspend fun watchTerrazzoStates(
    webhookId: String,
    entityIds: Collection<String>,
    leaseSeconds: Int,
  ): Int =
    runCommand("terrazzo/push/watch") {
        put("webhook_id", webhookId)
        put("entity_ids", JsonArray(entityIds.map { JsonPrimitive(it) }))
        put("lease_seconds", leaseSeconds)
      }["lease_seconds"]
      ?.jsonPrimitive
      ?.intOrNull ?: 0

  /**
   * Asks the Terrazzo integration whether HA lets this page's origin load images (CORS), raising a
   * repair for an admin to allow it if not. HA takes the origin from this sign-in's own OAuth
   * client, so the page can't name another. Answers its `status`: `allowed`, `needs_approval`,
   * `not_needed`, or `unsupported`. Fails with [HaCommandException] without the integration.
   */
  suspend fun reportTerrazzoWebOrigin(): String =
    runCommand("terrazzo/web_origin")["status"]?.jsonPrimitive?.contentOrNull.orEmpty()

  /** Fires an event on HA's bus, as a notification action button does. Needs an admin user. */
  suspend fun fireEvent(eventType: String, eventData: JsonObject) {
    awaitCommand("fire_event") {
      put("event_type", eventType)
      put("event_data", eventData)
    }
  }

  /**
   * A command that answers with events until it is unsubscribed (`terrazzo/edit/subscribe`): its
   * events while collected, the latest kept for a collector that starts after the ack. Cancelling
   * the collection unsubscribes; the flow fails when the socket goes, so a caller re-subscribes on
   * the next connection.
   */
  private fun subscription(
    type: String,
    lossless: Boolean = false,
    extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
  ): Flow<JsonObject> = flow {
    val s = session ?: throw CommandNotSentException("Not connected — call connect() first")
    // State snapshots (an edit session) only need the latest; a stream of distinct messages (push
    // notifications, where a clear must follow its post) needs every one, in order, however slowly
    // it is collected.
    val latest =
      MutableSharedFlow<JsonObject>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val queue = Channel<JsonObject>(Channel.UNLIMITED)
    val events: Flow<JsonObject> = if (lossless) queue.receiveAsFlow() else latest
    val deferred = CompletableDeferred<JsonObject>()
    val id =
      sendCommand(
        s,
        type,
        deferred,
        deliver = { event -> if (lossless) queue.trySend(event) else latest.tryEmit(event) },
        extra,
      )
    try {
      val ack = deferred.awaitAnswer(type, commandTimeoutMillis)
      if (ack["success"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == false) {
        val error = ack["error"] as? JsonObject
        throw HaCommandException(
          type,
          error?.get("code")?.jsonPrimitive?.contentOrNull,
          error?.get("message")?.jsonPrimitive?.contentOrNull ?: "unknown",
        )
      }
      coroutineScope {
        // The receive loop drops a dead socket's subscriptions without closing their flows.
        val watchdog = launch {
          _state.first { it != ConnectionState.Ready }
          throw CommandNotSentException("Connection closed (subscription $type)")
        }
        events.collect { emit(it) }
        watchdog.cancel()
      }
    } finally {
      pendingMutex.withLock { pending.remove(id) }
      val removed = subscriptionsMutex.withLock { subscriptions.remove(id) } != null
      if (removed && session === s) {
        withContext(NonCancellable) {
          runCatching {
            withTimeoutOrNull(5.seconds) {
              awaitCommand("unsubscribe_events") { put("subscription", id) }
            }
          }
        }
      }
    }
  }

  /**
   * The conversation agent that answers the Terrazzo integration's edit sessions, if one does, and
   * its name. [DashboardAgent.Off] for an integration too old to have one; fails with
   * [HaCommandException] for other refusals, and when the integration isn't installed.
   */
  suspend fun terrazzoDashboardAgent(): DashboardAgent =
    try {
      json.decodeFromJsonElement(DashboardAgent.serializer(), runCommand("terrazzo/agent/info"))
    } catch (e: HaCommandException) {
      if (e.code == "unknown_command") DashboardAgent.Off else throw e
    }

  /**
   * One turn of the dashboard chat (`terrazzo/assist`): [text] to Home Assistant's conversation
   * agent, from the dashboard [urlPath] the person has open on [view], whose cards show
   * [entityIds]. The agent controls devices with Assist's tools when it has them, and drafts
   * dashboard changes into [sessionId] (or the edit session its draft opens on [urlPath]), which
   * [DashboardChatReply.sessionId] names. Pass [DashboardChatReply.conversationId] back as
   * [conversationId] to carry the conversation on. A turn can take a minute: the model may call
   * several tools, and Home Assistant retries a busy provider.
   *
   * [home] is the home chat: about the home rather than the dashboard, which [urlPath], [view] and
   * [entityIds] name when it was opened over one, and [spoken] a turn the person talks and hears:
   * both need [DashboardAgent.homeChat], as does [controlsLocked]: the agent may look, not change
   * anything.
   */
  suspend fun terrazzoAssist(
    text: String,
    urlPath: String?,
    view: String? = null,
    entityIds: List<String> = emptyList(),
    conversationId: String? = null,
    sessionId: String? = null,
    a2uiCatalogs: List<String> = emptyList(),
    home: Boolean = false,
    spoken: Boolean = false,
    history: List<DashboardChatLine> = emptyList(),
    controlsLocked: Boolean = false,
  ): DashboardChatReply {
    val result =
      runCommand("terrazzo/assist", timeoutMillis = ASSIST_TIMEOUT_MILLIS) {
        put("text", text)
        put("url_path", urlPath)
        if (home) put("home", true)
        if (spoken) put("spoken", true)
        if (controlsLocked) put("controls_locked", true)
        if (history.isNotEmpty())
          put(
            "history",
            JsonArray(
              history.map {
                JsonObject(
                  mapOf("person" to JsonPrimitive(it.fromPerson), "text" to JsonPrimitive(it.text)),
                )
              },
            ),
          )
        view?.let { put("view", it) }
        if (entityIds.isNotEmpty())
          put(
            "entities",
            JsonArray(entityIds.take(DashboardChatReply.MAX_ENTITIES).map(::JsonPrimitive)),
          )
        conversationId?.let { put("conversation_id", it) }
        sessionId?.let { put("session_id", it) }
        // What this host draws, as A2UI declares it; the agent is offered only those UI tools.
        if (a2uiCatalogs.isNotEmpty())
          put(
            "a2uiClientCapabilities",
            JsonObject(
              mapOf(
                "v0.9" to
                  JsonObject(
                    mapOf("supportedCatalogIds" to JsonArray(a2uiCatalogs.map(::JsonPrimitive))),
                  ),
              ),
            ),
          )
      }
    return json.decodeFromJsonElement(DashboardChatReply.serializer(), result)
  }

  /**
   * The AI integrations' conversation agents an administrator can choose Terrazzo's from
   * (`terrazzo/agent/options`); empty while no AI integration has one. Null for someone who isn't
   * an administrator, and from an integration too old to say.
   */
  suspend fun terrazzoAgentOptions(): List<AgentOption>? =
    try {
      runCommand("terrazzo/agent/options").let {
        json.decodeFromJsonElement(AgentOptions.serializer(), it).agents
      }
    } catch (e: HaCommandException) {
      if (e.code == "unknown_command" || e.code == "unauthorized") null else throw e
    }

  /**
   * Makes [choice] the agent Terrazzo's chats use (`terrazzo/agent/choose`), with what it turns on.
   * An older integration refuses what it doesn't know, so only what the agent's [AgentOption]
   * offers is sent. Home Assistant may reload the agent, so [terrazzoDashboardAgent] can take a
   * moment to name it.
   */
  suspend fun terrazzoChooseAgent(choice: AgentChoice) {
    awaitCommand("terrazzo/agent/choose") {
      put("agent_id", choice.agentId)
      put("control", choice.control)
      if (choice.longerAnswers) put("longer_answers", true)
      choice.stronger?.let { put("stronger", it) }
    }
  }

  /**
   * The voice assistant this Home Assistant prefers, whose engines can hear and speak for the chat;
   * null when it has no voice assistants.
   */
  suspend fun assistPipeline(): AssistPipeline? =
    try {
      json.decodeFromJsonElement(
        AssistPipeline.serializer(),
        runCommand("assist_pipeline/pipeline/get"),
      )
    } catch (e: HaCommandException) {
      if (e.code == "unknown_command" || e.code == "not_found") null else throw e
    }

  /**
   * [pipeline]'s speech-to-text on [audio]: chunks of 16 kHz, 16-bit, mono PCM, collected only
   * while Home Assistant listens. Home Assistant tells when the person stops talking. The flow ends
   * after [Transcription.Heard]; cancelling it stops the run. Fails with [HaCommandException] when
   * the engine does.
   */
  fun transcribe(pipeline: AssistPipeline, audio: Flow<ByteArray>): Flow<Transcription> =
    channelFlow {
      var sending: Job? = null
      subscription("assist_pipeline/run", lossless = true) {
          put("start_stage", "stt")
          put("end_stage", "stt")
          put("pipeline", pipeline.id)
          put("input", buildJsonObject { put("sample_rate", 16_000) })
        }
        .transformWhile { event ->
          val data = event["data"] as? JsonObject
          when (event["type"]?.nullableString()) {
            "run-start" -> {
              val handler =
                ((data?.get("runner_data") as? JsonObject)?.get("stt_binary_handler_id")
                    as? JsonPrimitive)
                  ?.intOrNullSafe()
                  ?: throw HaCommandException("assist_pipeline/run", null, "no audio handler")
              sending = launch { audio.collect { sendBinary(handler, it) } }
              true
            }
            "stt-start" -> {
              val processing = data?.get("audio_processing") as? JsonObject
              if (processing?.get("requires_external_vad")?.nullableString() == "false")
                emit(Transcription.EndsItself)
              true
            }
            "stt-vad-start" -> {
              emit(Transcription.Started)
              true
            }
            "stt-vad-end" -> {
              sending?.cancel()
              emit(Transcription.Ended)
              true
            }
            "stt-end" -> {
              val text = (data?.get("stt_output") as? JsonObject)?.get("text")?.nullableString()
              emit(Transcription.Heard(text?.trim()?.takeIf { it.isNotEmpty() }))
              false
            }
            "error" -> {
              val code = data?.get("code")?.nullableString()
              if (code != "stt-no-text-recognized")
                throw HaCommandException(
                  "assist_pipeline/run",
                  code,
                  data?.get("message")?.nullableString() ?: "unknown",
                )
              emit(Transcription.Heard(null))
              false
            }
            // Ended without words: nothing more will come.
            "run-end" -> {
              emit(Transcription.Heard(null))
              false
            }
            else -> true
          }
        }
        .collect { send(it) }
      sending?.cancel()
    }

  /** A binary message to [handler], the id Home Assistant gave the command that reads it. */
  private suspend fun sendBinary(handler: Int, bytes: ByteArray) {
    sessionMutex.withLock {
      val live = session ?: throw CommandNotSentException("Not connected (audio)")
      live.send(byteArrayOf(handler.toByte()) + bytes)
    }
  }

  /** [text] in [pipeline]'s voice, as a WAV file; null when the assistant has no voice. */
  suspend fun speech(pipeline: AssistPipeline, text: String): ByteArray? {
    val engine = pipeline.textToSpeech ?: return null
    val base = config.endpointUrl.trimEnd('/')
    val request = buildJsonObject {
      put("engine_id", engine)
      put("message", text)
      pipeline.voiceLanguage?.let { put("language", it) }
      put(
        "options",
        buildJsonObject {
          put("preferred_format", "wav")
          pipeline.voice?.let { put("voice", it) }
        },
      )
    }
    val token = accessTokenProvider?.invoke() ?: config.accessToken
    val made =
      httpClient.post("$base/api/tts_get_url") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody(request.toString())
      }
    val answer =
      if (made.status.isSuccess()) json.parseToJsonElement(made.bodyAsText()) as? JsonObject
      else null
    // The path on the address this client uses: Home Assistant's own `url` may be another one.
    val path =
      answer?.get("path")?.nullableString()?.takeIf { it.startsWith("/") }
        ?: throw HaCommandException("tts_get_url", made.status.value.toString(), "no speech")
    val spoken = httpClient.get(base + path)
    if (!spoken.status.isSuccess())
      throw HaCommandException("tts_proxy", spoken.status.value.toString(), "no speech")
    return spoken.bodyAsBytes()
  }

  /**
   * Has Terrazzo make [fix], an [AgentAdvice.fix], to the agent its chats use
   * (`terrazzo/agent/fix`, administrators only): the agent, once it can be talked to again.
   */
  suspend fun terrazzoFixAgent(fix: String): DashboardAgent =
    json.decodeFromJsonElement(
      DashboardAgent.serializer(),
      runCommand("terrazzo/agent/fix") { put("fix", fix) },
    )

  /** Put an externally prepared draft into an HA edit session as this signed-in user. */
  suspend fun relayAgentDraft(
    sessionId: String,
    config: JsonObject,
    summary: String,
    relayId: String,
  ): AgentEditSession {
    val result =
      runCommand("terrazzo/edit/submit") {
        put("session_id", sessionId)
        put("config", config)
        put("summary", summary)
        put("relay_id", relayId)
      }
    return json.decodeFromJsonElement(AgentEditSession.serializer(), result.getValue("session"))
  }

  /** The Terrazzo integration's edit sessions on this Home Assistant, as this connection's user. */
  val agentEdits: AgentEdits =
    object : AgentEdits {
      private fun sessionOf(result: JsonObject) =
        json.decodeFromJsonElement(AgentEditSession.serializer(), result.getValue("session")).let {
          session ->
          // The reply carries Home Assistant's clock beside the session: presence ages by it.
          val now = result["server_time"]?.jsonPrimitive?.doubleOrNull
          val listening = result["agent_listening"]?.jsonPrimitive?.booleanOrNull
          session.copy(
            serverTime = now ?: session.serverTime,
            agentListening = listening ?: session.agentListening,
          )
        }

      private suspend fun edit(
        type: String,
        extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
      ): JsonObject =
        try {
          runCommand(type, extra = extra)
        } catch (e: HaCommandException) {
          if (e.code == "conflict") throw DashboardConflictException(e.reason)
          throw e
        }

      override suspend fun start(
        urlPath: String?,
        request: String,
        scope: EditScope?,
      ): StartedAgentEdit {
        val result =
          edit("terrazzo/edit/start") {
            if (urlPath != null) put("url_path", urlPath)
            put("request", request)
            if (scope != null) put("scope", json.encodeToJsonElement(EditScope.serializer(), scope))
          }
        return StartedAgentEdit(
          sessionOf(result),
          result["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
      }

      override suspend fun open(urlPath: String?) = list(urlPath, includeClosed = false)

      override suspend fun newDashboards() =
        (edit("terrazzo/edit/list") { put("new_dashboards", true) }["sessions"] as? JsonArray)
          .orEmpty()
          .map { json.decodeFromJsonElement(AgentEditSession.serializer(), it) }

      override suspend fun recent(urlPath: String?) = list(urlPath, includeClosed = true)

      private suspend fun list(urlPath: String?, includeClosed: Boolean) =
        (edit("terrazzo/edit/list") {
            if (urlPath != null) put("url_path", urlPath)
            if (includeClosed) put("include_closed", true)
          }["sessions"]
            as? JsonArray)
          .orEmpty()
          // One session this client can't read leaves the rest listed.
          .mapNotNull {
            runCatching { json.decodeFromJsonElement(AgentEditSession.serializer(), it) }
              .getOrNull()
          }

      override suspend fun get(sessionId: String) =
        sessionOf(edit("terrazzo/edit/get") { put("session_id", sessionId) })

      override suspend fun resume(sessionId: String): StartedAgentEdit {
        val result = edit("terrazzo/edit/get") { put("session_id", sessionId) }
        return StartedAgentEdit(
          sessionOf(result),
          result["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
      }

      override fun watch(sessionId: String) =
        subscription("terrazzo/edit/subscribe") { put("session_id", sessionId) }
          .map { sessionOf(it) }

      override suspend fun note(sessionId: String, text: String, target: String?) =
        sessionOf(
          edit("terrazzo/edit/note") {
            put("session_id", sessionId)
            put("text", text)
            if (target != null) put("target", target)
          },
        )

      override suspend fun discard(sessionId: String) =
        sessionOf(edit("terrazzo/edit/discard") { put("session_id", sessionId) })

      override suspend fun close(sessionId: String) =
        sessionOf(edit("terrazzo/edit/close") { put("session_id", sessionId) })

      override suspend fun apply(sessionId: String, draftId: String) =
        sessionOf(
          edit("terrazzo/edit/apply") {
            put("session_id", sessionId)
            put("draft_id", draftId)
          },
        )

      override suspend fun undo(sessionId: String) =
        sessionOf(edit("terrazzo/edit/undo") { put("session_id", sessionId) })

      @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
      override suspend fun shareRender(sessionId: String, draftId: String, png: ByteArray) {
        edit("terrazzo/edit/render") {
          put("session_id", sessionId)
          put("draft_id", draftId)
          put("png", kotlin.io.encoding.Base64.encode(png))
        }
      }

      @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
      override suspend fun shareScreen(sessionId: String, png: ByteArray, requestId: String?) =
        edit("terrazzo/edit/screenshot") {
            put("session_id", sessionId)
            put("png", kotlin.io.encoding.Base64.encode(png))
            if (requestId != null) put("request_id", requestId)
          }["screenshot_id"]
          ?.jsonPrimitive
          ?.contentOrNull
          .orEmpty()

      override suspend fun declineScreen(sessionId: String, requestId: String) {
        edit("terrazzo/edit/screenshot_decline") {
          put("session_id", sessionId)
          put("request_id", requestId)
        }
      }

      override suspend fun seen(sessionId: String, draftId: String) {
        edit("terrazzo/edit/seen") {
          put("session_id", sessionId)
          put("draft_id", draftId)
        }
      }

      override suspend fun linkCloud(sessionId: String, server: String, owner: String) {
        edit("terrazzo/edit/cloud") {
          put("session_id", sessionId)
          put("server", server)
          put("owner", owner)
        }
      }
    }

  /**
   * Fetch the current set of HA persistent notifications — the things behind the frontend's bell
   * icon. One-shot; pair with [subscribeEvents]`("persistent_notifications_updated")` for live
   * updates (HA's update event is empty, so refetching is the only way to learn the new contents).
   */
  suspend fun fetchPersistentNotifications(): List<HaNotification> {
    val arr = runCommandArray("persistent_notification/get")
    return arr
      .mapNotNull { it as? JsonObject }
      .map { obj ->
        HaNotification(
          notificationId = obj["notification_id"]?.nullableString() ?: "",
          title = obj["title"]?.nullableString(),
          message = obj["message"]?.nullableString() ?: "",
          createdAt = obj["created_at"]?.nullableString(),
        )
      }
  }

  /** Authenticated, entity-scoped conversation history; message text stays on the HA connection. */
  suspend fun fetchLogbook(entityId: String, startTime: Instant): JsonArray =
    runCommandArray("logbook/get_events") {
      put("start_time", startTime.toString())
      put("entity_ids", buildJsonArray { add(entityId) })
    }

  /**
   * Fetch recorder history for [entityIds] over `[startTime, endTime]` via HA's
   * `history/history_during_period` WebSocket command. The result is keyed by entity id; each value
   * is the entity's state changes in chronological order.
   *
   * Requested with `minimal_response` + `no_attributes` so the payload is just `{ s: <state>, lu:
   * <last-updated epoch seconds> }` per point — enough to draw a sparkline / state timeline without
   * hauling every attribute change across the socket. `significant_changes_only` is left off so
   * on/off entities keep every flip (otherwise HA elides the intermediate transitions a timeline
   * needs).
   *
   * [withAttributes] also asks for the attributes of the entities whose attributes are what a chart
   * shows ([historyAttributes]: a thermostat's temperatures), in a request of their own, and keeps
   * only those.
   */
  suspend fun fetchHistory(
    entityIds: List<String>,
    startTime: Instant,
    endTime: Instant? = null,
    withAttributes: Boolean = false,
  ): Map<String, List<HistoryPoint>> {
    val (detailed, plain) =
      entityIds.partition { withAttributes && historyAttributes(it).isNotEmpty() }
    return historyDuringPeriod(plain, startTime, endTime, attributes = false) +
      historyDuringPeriod(detailed, startTime, endTime, attributes = true)
  }

  private suspend fun historyDuringPeriod(
    entityIds: List<String>,
    startTime: Instant,
    endTime: Instant?,
    attributes: Boolean,
  ): Map<String, List<HistoryPoint>> {
    if (entityIds.isEmpty()) return emptyMap()
    val result =
      runCommand("history/history_during_period") {
        put("start_time", startTime.toString())
        if (endTime != null) put("end_time", endTime.toString())
        put("entity_ids", buildJsonArray { entityIds.forEach { add(it) } })
        put("minimal_response", !attributes)
        put("no_attributes", !attributes)
        put("significant_changes_only", false)
      }
    return result.mapValues { (id, points) ->
      (points as? JsonArray ?: JsonArray(emptyList())).mapNotNull { parseHistoryPoint(id, it) }
    }
  }

  /**
   * The recorder's answer to each of [requests] at [now], by [StatisticsRequest.key]: what a
   * dashboard's `statistic` and `statistics-graph` cards draw ([statisticsRequests]). A request
   * that fails is left out and never holds back the others. [states] name the unit each entity is
   * shown in, which a graph's statistics are converted to where Home Assistant can. Days and months
   * are those of [zone]: by default the home's own, as the recorder's are, wherever this device is.
   */
  suspend fun fetchCardStatistics(
    requests: Collection<StatisticsRequest>,
    states: Map<String, EntityState> = emptyMap(),
    now: Instant = Clock.System.now(),
    zone: TimeZone? = null,
  ): Map<String, CardStatistics> {
    if (requests.isEmpty()) return emptyMap()
    val home =
      zone
        ?: attempt { fetchConfig().timeZone?.let { TimeZone.of(it) } }
        ?: TimeZone.currentSystemDefault()
    val metadata = attempt {
      runCommandArray("recorder/get_statistics_metadata") {
        put(
          "statistic_ids",
          buildJsonArray { requests.flatMap { it.ids }.distinct().forEach { add(it) } },
        )
      }
    }
      .orEmpty()
      .mapNotNull { it as? JsonObject }
      .associateBy { it["statistic_id"]?.nullableString().orEmpty() }
    return buildMap {
      for (request in requests) {
        attempt { fetchStatistics(request, metadata, states, now, home) }
          ?.let { put(request.key, it) }
      }
    }
  }

  private suspend fun fetchStatistics(
    request: StatisticsRequest,
    metadata: Map<String, JsonObject>,
    states: Map<String, EntityState>,
    now: Instant,
    zone: TimeZone,
  ): CardStatistics {
    fun displayUnit(id: String): String? =
      states[id]?.attributes?.get("unit_of_measurement")?.nullableString()
        ?: metadata[id]?.get("statistics_unit_of_measurement")?.nullableString()
    // One unit for the graph's convertible statistics, as Home Assistant's own card asks: the
    // card's, else its first statistic's, so a Wh meter and a kWh one share a scale.
    val unitId = request.ids.first()
    val unitClass = metadata[unitId]?.get("unit_class")?.nullableString()
    val unit = (request.unit ?: displayUnit(unitId)).takeIf { unitClass != null && !request.total }
    val window = request.window(now, zone)
    val recorded =
      runCommand("recorder/statistics_during_period") {
        put("start_time", window.start.toString())
        put("end_time", window.endInclusive.toString())
        put("statistic_ids", buildJsonArray { request.ids.forEach { add(it) } })
        put("period", request.periodFor(window).id)
        put("types", buildJsonArray { STATISTIC_TYPES.forEach { add(it) } })
        if (unit != null) put("units", buildJsonObject { put(unitClass!!, unit) })
      }
    val total =
      if (!request.total) null
      else
        attempt {
          // Without it the card adds up the points it has.
          runCommand("recorder/statistic_during_period") {
            put("statistic_id", request.ids.single())
            when (val span = request.span) {
              // Home Assistant's own calendar decides where a day or month starts.
              is StatisticsSpan.Calendar ->
                put(
                  "calendar",
                  buildJsonObject {
                    put("period", span.unit)
                    put("offset", span.offset)
                    span.firstWeekday?.let { put("first_weekday", it) }
                  },
                )
              is StatisticsSpan.Fixed ->
                put(
                  "fixed_period",
                  buildJsonObject {
                    span.startIn(zone)?.let { put("start_time", it.toString()) }
                    span.endIn(zone)?.let { put("end_time", it.toString()) }
                  },
                )
              is StatisticsSpan.LastDays,
              is StatisticsSpan.Rolling ->
                put(
                  "fixed_period",
                  buildJsonObject {
                    put("start_time", window.start.toString())
                    put("end_time", window.endInclusive.toString())
                  },
                )
            }
          }
        }
    return cardStatistics(
      request = request,
      window = window,
      recorded =
        recorded.mapValues { (_, points) ->
          (points as? JsonArray).orEmpty().mapNotNull { parseStatisticPoint(it) }
        },
      info =
        request.ids.associateWith { id ->
          val meta = metadata[id]
          val converted = unit != null && meta?.get("unit_class")?.nullableString() == unitClass
          StatisticInfo(
            name = meta?.get("name")?.nullableString(),
            unit = if (converted) unit else displayUnit(id),
            counts = meta?.get("has_sum")?.jsonPrimitive?.booleanOrNull == true,
          )
        },
      total = total?.let { statisticPoint(it, window.start) },
      zone = zone,
    )
  }

  /** One recorder statistic: `start` in epoch milliseconds and whichever values it has. */
  private fun parseStatisticPoint(
    element: kotlinx.serialization.json.JsonElement,
  ): StatisticPoint? {
    val obj = element as? JsonObject ?: return null
    val start = obj["start"]?.jsonPrimitive?.doubleOrNull ?: return null
    return statisticPoint(obj, Instant.fromEpochMilliseconds(start.toLong()))
  }

  private fun statisticPoint(obj: JsonObject, start: Instant): StatisticPoint {
    fun value(key: String) = (obj[key] as? JsonPrimitive)?.doubleOrNull
    return StatisticPoint(
      start = start,
      mean = value("mean"),
      min = value("min"),
      max = value("max"),
      sum = value("sum"),
      state = value("state"),
      change = value("change"),
    )
  }

  /** [block]'s result, or null when it fails; cancellation still cancels. */
  private suspend fun <T> attempt(block: suspend () -> T): T? =
    try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  /**
   * The [type] forecast (`daily`, `hourly`, `twice_daily`) of each of [entityIds], from the
   * `weather.get_forecasts` service with `return_response`: keyed by entity id, each its `forecast`
   * list. An entity that doesn't offer [type] is left out.
   */
  suspend fun fetchForecasts(entityIds: List<String>, type: String): Map<String, JsonArray> {
    if (entityIds.isEmpty()) return emptyMap()
    val result =
      runCommand("call_service") {
        put("domain", "weather")
        put("service", "get_forecasts")
        put("service_data", buildJsonObject { put("type", type) })
        put(
          "target",
          buildJsonObject { put("entity_id", buildJsonArray { entityIds.forEach { add(it) } }) },
        )
        put("return_response", true)
      }
    val response = result["response"] as? JsonObject ?: return emptyMap()
    return buildMap {
      for ((id, value) in response) {
        ((value as? JsonObject)?.get("forecast") as? JsonArray)?.let { put(id, it) }
      }
    }
  }

  /**
   * What is on each of [requests]' lists, by entity id: `todo.get_items` for the to-do lists
   * (completed items too) and `calendar.get_events` for the calendars, from now over the days each
   * shows, soonest first. Events with a time carry the home's own ([zone], by default the one Home
   * Assistant is set to), and in [EVENT_WITHIN_DAYS] how far ahead they start. A list that can't be
   * read is left out and never holds back the others.
   */
  suspend fun fetchListItems(
    requests: ListRequests,
    zone: TimeZone? = null,
    now: Instant = Clock.System.now(),
  ): Map<String, JsonArray> {
    suspend fun answers(
      domain: String,
      service: String,
      ids: Collection<String>,
      list: String,
      data: JsonObjectBuilder.() -> Unit = {},
    ): Map<String, JsonArray> {
      if (ids.isEmpty()) return emptyMap()
      val result = attempt {
        runCommand("call_service") {
          put("domain", domain)
          put("service", service)
          put("service_data", buildJsonObject(data))
          put(
            "target",
            buildJsonObject { put("entity_id", buildJsonArray { ids.forEach { add(it) } }) },
          )
          put("return_response", true)
        }
      }
      val response = result?.get("response") as? JsonObject ?: return emptyMap()
      return buildMap {
        for ((id, value) in response) {
          ((value as? JsonObject)?.get(list) as? JsonArray)?.let { put(id, it) }
        }
      }
    }
    val items = answers("todo", "get_items", requests.todo, "items")
    if (requests.calendars.isEmpty()) return items
    val home =
      zone
        ?: attempt { fetchConfig().timeZone?.let { TimeZone.of(it) } }
        ?: TimeZone.currentSystemDefault()
    val events = buildMap {
      requests.calendars.entries.groupBy({ it.value }, { it.key }).forEach { (days, ids) ->
        val found =
          answers("calendar", "get_events", ids, "events") {
            put("duration", buildJsonObject { put("days", days) })
          }
        for ((id, list) in found) put(id, eventsInZone(list, home, now))
      }
    }
    return items + events
  }

  /**
   * Calendar [events] with each timed `start` as [zone]'s wall time, soonest first, and the
   * calendar days there from [now] each starts within: 1 for today.
   */
  private fun eventsInZone(events: JsonArray, zone: TimeZone, now: Instant): JsonArray {
    val today = now.toLocalDateTime(zone).date
    return JsonArray(
      events
        .filterIsInstance<JsonObject>()
        .map { event ->
          val start = (event["start"] as? JsonPrimitive)?.contentOrNull
          // An all-day event's start is a date, the same day in every zone.
          val timed =
            start?.takeIf { 'T' in it }?.let { Instant.parseOrNull(it) }?.toLocalDateTime(zone)
          val day = timed?.date ?: start?.let { LocalDate.Formats.ISO.parseOrNull(it) }
          JsonObject(
            buildMap {
              putAll(event)
              if (timed != null) put("start", JsonPrimitive(timed.toString()))
              if (day != null) put(EVENT_WITHIN_DAYS, JsonPrimitive(today.daysUntil(day) + 1))
            },
          )
        }
        .sortedBy { (it["start"] as? JsonPrimitive)?.contentOrNull.orEmpty() },
    )
  }

  /**
   * Decode one compressed history entry. HA emits `s` for the state and a float epoch-seconds
   * timestamp under `lu` (last updated), falling back to `lc` (last changed) on the first sample of
   * a run. Anything missing a state or timestamp is dropped rather than guessed. Of the attributes
   * (`a`) only those [entityId]'s chart reads are kept.
   */
  private fun parseHistoryPoint(
    entityId: String,
    element: kotlinx.serialization.json.JsonElement,
  ): HistoryPoint? {
    val obj = element as? JsonObject ?: return null
    val state = obj["s"]?.jsonPrimitive?.content ?: return null
    val seconds = (obj["lu"] ?: obj["lc"])?.jsonPrimitive?.content?.toDoubleOrNull() ?: return null
    return HistoryPoint(
      ts = Instant.fromEpochMilliseconds((seconds * 1000).toLong()),
      state = state,
      attributes =
        (obj["a"] as? JsonObject)?.let { historyAttributesOf(entityId, it) }
          ?: JsonObject(emptyMap()),
    )
  }

  /**
   * Dismiss a single persistent notification by id — the equivalent of tapping the X next to one
   * entry behind HA's frontend bell. Routed through the `persistent_notification.dismiss` service;
   * HA then fires `persistent_notifications_updated` so any active subscription refetches the
   * now-shorter list.
   */
  suspend fun dismissNotification(notificationId: String) {
    callService(
      domain = "persistent_notification",
      service = "dismiss",
      serviceData = buildJsonObject { put("notification_id", notificationId) },
    )
  }

  /**
   * Dismiss every persistent notification at once — HA's `persistent_notification.dismiss_all`
   * service, the "clear all" affordance behind the frontend bell.
   */
  suspend fun dismissAllNotifications() {
    callService(domain = "persistent_notification", service = "dismiss_all")
  }

  /**
   * Gracefully tear down the live WebSocket but keep the client reusable — unlike [close], which
   * also cancels the client scope and the HTTP engine. Used when the app goes to the background: we
   * close the socket with a NORMAL reason and reset to [ConnectionState.Disconnected], ready for a
   * fresh [connect] when the app returns to the foreground. Cancelling [receiveJob] also runs its
   * cleanup (failing in-flight commands, clearing subscriptions), same as a peer-side close.
   */
  /**
   * A new long-lived access token for the signed-in user, named [clientName] in their profile and
   * valid for [lifespanDays] (`auth/long_lived_access_token`). Home Assistant refuses a second
   * token with the same name, so delete it first ([deleteLongLivedAccessTokens]) to replace one.
   */
  suspend fun createLongLivedAccessToken(clientName: String, lifespanDays: Int): String {
    val response =
      awaitCommand("auth/long_lived_access_token") {
        put("client_name", clientName)
        put("lifespan", lifespanDays)
      }
    return response["result"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
      ?: error("Home Assistant returned no token")
  }

  /**
   * Deletes the signed-in user's long-lived access tokens whose name [matches]
   * (`auth/refresh_tokens` then `auth/delete_refresh_token` for each), and returns how many it
   * deleted. Their bearers stop working at once.
   */
  suspend fun deleteLongLivedAccessTokens(matches: (clientName: String) -> Boolean): Int {
    val ids =
      runCommandArray("auth/refresh_tokens").mapNotNull { element ->
        val token = element as? JsonObject ?: return@mapNotNull null
        val type = token["type"]?.nullableString()
        val name = token["client_name"]?.nullableString() ?: return@mapNotNull null
        token["id"]?.nullableString()?.takeIf { type == LONG_LIVED_TOKEN_TYPE && matches(name) }
      }
    for (id in ids) awaitCommand("auth/delete_refresh_token") { put("refresh_token_id", id) }
    return ids.size
  }

  /**
   * Whether the open socket still answers, asked with one ping. A socket whose network went away
   * while nobody was sending looks open until then; with no answer within [wait] it is given up, so
   * [connect] opens a new one, and [lastDrop] says [NoAnswerException].
   */
  suspend fun checkAlive(wait: Duration = PING_WAIT): Boolean {
    val s = session ?: return false
    val answered =
      withTimeoutOrNull(wait) {
        val pong = runCatching { awaitCommand("ping") {} }
        // Refusing it is an answer too.
        pong.isSuccess || pong.exceptionOrNull() is HaCommandException
      }
    currentCoroutineContext().ensureActive()
    if (answered == true) return true
    val cause = NoAnswerException()
    sessionMutex.withLock {
      if (session !== s) return session != null
      session = null
      receiveJob?.cancel()
      receiveJob = null
      lastDrop = ConnectionDrop(cause, null)
      _state.value = ConnectionState.Disconnected
    }
    failPending(s, cause)
    // Not waited for: the other end is probably gone.
    scope.launch { runCatching { s.close(CloseReason(CloseReason.Codes.GOING_AWAY, "no answer")) } }
    return false
  }

  suspend fun disconnect() {
    val s = sessionMutex.withLock {
      val current = session
      session = null
      receiveJob?.cancel()
      receiveJob = null
      current
    }
    runCatching { s?.close(CloseReason(CloseReason.Codes.NORMAL, "background")) }
    // Owner-scoped cleanup: fail only this socket's in-flight commands so
    // callers don't hang to the 30s timeout, and drop its subscriptions.
    // A fresh [connect] re-subscribes with new ids.
    if (s != null) failPending(s, IllegalStateException("disconnected"))
    // Publish Disconnected only if no replacement [connect] slipped in
    // while [s] was closing (it could have grabbed [sessionMutex] the
    // moment we released it above and already be Connecting/Ready). Without
    // this guard we'd clobber the replacement's fresh state.
    sessionMutex.withLock { if (session == null) _state.value = ConnectionState.Disconnected }
  }

  suspend fun close() {
    val s = sessionMutex.withLock {
      val current = session
      session = null
      receiveJob?.cancel()
      receiveJob = null
      current
    }
    runCatching { s?.close(CloseReason(CloseReason.Codes.NORMAL, "bye")) }
    // Fail this socket's in-flight commands before tearing the scope down,
    // so awaiting callers fail fast instead of hanging on a cancelled
    // receive loop that can't run its own cleanup.
    if (s != null) failPending(s, IllegalStateException("closed"))
    scope.cancel()
    httpClient.close()
    _state.value = ConnectionState.Disconnected
  }

  private suspend fun runCommand(
    type: String,
    timeoutMillis: Long = commandTimeoutMillis,
    extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
  ): JsonObject {
    val response = awaitCommand(type, timeoutMillis, extra)
    return response["result"]?.jsonObject ?: JsonObject(emptyMap())
  }

  private suspend fun runCommandArray(
    type: String,
    extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
  ): JsonArray {
    val response = awaitCommand(type, extra = extra)
    return response["result"]?.jsonArray ?: JsonArray(emptyList())
  }

  /**
   * Sends a command on [s] and returns its id, under which [deferred] gets its answer and [deliver]
   * its events. Home Assistant refuses an id that isn't above the last one it read, so an id is
   * taken in the same step as its message is sent: taken sooner, two commands sent together could
   * pass each other, and the later one failed.
   *
   * Holding [sessionMutex] also keeps a cancelled sender from leaving half a frame in another's
   * way, and a reconnect from swapping the socket mid-write.
   */
  private suspend fun sendCommand(
    s: DefaultWebSocketSession,
    type: String,
    deferred: CompletableDeferred<JsonObject>,
    deliver: ((JsonObject) -> Unit)? = null,
    extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
  ): Int = sessionMutex.withLock {
    val live =
      session
        ?: throw CommandNotSentException("Not connected — socket closed before send (cmd=$type)")
    if (live !== s) throw CommandNotSentException("Connection replaced before send (cmd=$type)")
    val id = nextId++
    try {
      deliver?.let { subscriptionsMutex.withLock { subscriptions[id] = Subscription(s, it) } }
      pendingMutex.withLock { pending[id] = Pending(s, deferred) }
      val message = buildJsonObject {
        put("id", id)
        put("type", type)
        extra()
      }
      live.send(json.encodeToString(JsonObject.serializer(), message))
    } catch (t: Throwable) {
      withContext(NonCancellable) {
        pendingMutex.withLock { pending.remove(id) }
        subscriptionsMutex.withLock { subscriptions.remove(id) }
      }
      throw t
    }
    id
  }

  private suspend fun awaitCommand(
    type: String,
    timeoutMillis: Long = commandTimeoutMillis,
    extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
  ): JsonObject {
    val s = session ?: throw CommandNotSentException("Not connected — call connect() first")
    val deferred = CompletableDeferred<JsonObject>()
    val id = sendCommand(s, type, deferred, extra = extra)
    try {
      val resp = deferred.awaitAnswer(type, timeoutMillis)
      val success = resp["success"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true
      if (!success) {
        val error = resp["error"] as? JsonObject
        throw HaCommandException(
          type,
          error?.get("code")?.jsonPrimitive?.contentOrNull,
          error?.get("message")?.jsonPrimitive?.contentOrNull ?: "unknown",
        )
      }
      return resp
    } finally {
      // Always remove our pending entry — covers normal completion,
      // timeout, host-side cancellation (dashboard switch), and send
      // failures. Leaking deferreds slowly grew the map on every reload.
      pendingMutex.withLock { pending.remove(id) }
    }
  }

  private suspend fun receiveLoop(s: DefaultWebSocketSession) {
    var failure: Throwable? = null
    try {
      for (frame in s.incoming) {
        val text = (frame as? Frame.Text)?.readText() ?: continue
        // A message of a shape this client doesn't know is not one for it: only text that is not
        // JSON at all says the connection has gone wrong.
        val obj = json.parseToJsonElement(text) as? JsonObject ?: continue
        val id = (obj["id"] as? JsonPrimitive)?.intOrNullSafe() ?: continue
        when (obj["type"]?.nullableString()) {
          // `subscribe_events` streams `type:"event"` frames sharing the
          // subscription's request id. Route them to the live flow; do
          // NOT touch [pending] (the ack already consumed that slot).
          "event" -> {
            val deliver = subscriptionsMutex.withLock { subscriptions[id]?.deliver }
            deliver?.invoke(obj["event"] as? JsonObject ?: continue)
          }
          // Everything else (result, pong, …) is a one-shot response.
          else -> pendingMutex.withLock { pending.remove(id) }?.deferred?.complete(obj)
        }
      }
    } catch (t: Throwable) {
      failure = t
    }
    // The socket is gone — either the server closed `incoming` cleanly
    // or we caught a throwable. Either way, the connection isn't usable
    // anymore: drop our reference so the next [connect] reopens it
    // instead of routing fresh `awaitCommand`s into a dead socket
    // (which surfaces as `SocketException: Software caused connection
    // abort` on the next send). Also fail any in-flight deferreds so
    // their callers see a clear cause instead of timing out at 30s.
    val cause = failure ?: IllegalStateException("WebSocket closed by peer")
    // Fail/drop only *this* socket's in-flight commands and subscriptions
    // (see [failPending]). This is owner-scoped, so it runs safely even if
    // a newer [connect] already swapped in a replacement socket — the
    // replacement's entries carry a different owner and are left intact.
    failPending(s, cause)
    val drop = ConnectionDrop(failure, s.closeCode())
    // The connection state, however, is shared: only the still-current
    // owner may null the live ref and publish Disconnected. If a newer
    // socket has taken over (a quick background→foreground bounce, where a
    // cancelled loop can still reach here via the mutex fast path), leave
    // its Ready state alone.
    sessionMutex.withLock {
      if (session === s) {
        session = null
        lastDrop = drop
        _state.value = ConnectionState.Disconnected
      }
    }
  }

  /**
   * The code this ended socket was closed with. Ktor ends `incoming` before it completes the
   * reason, so give that a moment; a connection that broke may never have one.
   */
  private suspend fun DefaultWebSocketSession.closeCode(): Int? =
    withTimeoutOrNull(CLOSE_REASON_WAIT) {
      runCatching { closeReason.await()?.code?.toInt() }.getOrNull()
    }

  /**
   * Fail every in-flight command and drop every subscription owned by socket [s], leaving entries
   * owned by any other (replacement) socket untouched. Pending callers see [cause] immediately
   * instead of waiting out the 30s command timeout; subscription flows stop emitting and a fresh
   * [connect] re-subscribes with new ids. Safe to call more than once — already-removed entries are
   * simply absent.
   */
  private suspend fun failPending(s: DefaultWebSocketSession, cause: Throwable) {
    pendingMutex.withLock {
      val iter = pending.entries.iterator()
      while (iter.hasNext()) {
        val entry = iter.next()
        if (entry.value.owner === s) {
          entry.value.deferred.completeExceptionally(cause)
          iter.remove()
        }
      }
    }
    subscriptionsMutex.withLock { subscriptions.entries.removeAll { it.value.owner === s } }
  }

  private suspend fun readMessage(s: DefaultWebSocketSession): JsonObject {
    val frame = s.incoming.receive() as? Frame.Text ?: error("expected text frame")
    return json.parseToJsonElement(frame.readText()).jsonObject
  }
}

/**
 * HA returns snake_case keys; our `EntityState` uses camelCase fields. We configure Json with
 * `ignoreUnknownKeys`, so the simplest fix is to rewrite the two keys we care about.
 */
internal fun camelizeState(obj: JsonObject): JsonObject = buildJsonObject {
  for ((k, v) in obj) {
    when (k) {
      "entity_id" -> put("entityId", v)
      "last_changed" -> put("lastChanged", v)
      "last_updated" -> put("lastUpdated", v)
      else -> put(k, v)
    }
  }
}

/** The `type` Home Assistant gives a long-lived access token's refresh token. */
private const val LONG_LIVED_TOKEN_TYPE = "long_lived_access_token"

/** How Home Assistant says a camera has no WebRTC stream, or that it knows no such command. */
private val NO_WEBRTC_CODES = setOf("webrtc_get_client_config_failed", "unknown_command")

/** How long a command waits for its result. */
private const val COMMAND_TIMEOUT_MILLIS = 30_000L

/** How long a dashboard chat turn may take: several tool calls, and a busy provider retried. */
private const val ASSIST_TIMEOUT_MILLIS = 180_000L

/** How long [HaClient.checkAlive] waits: enough for a phone's radio to wake. */
private val PING_WAIT: Duration = 5.seconds

/** How long an ended socket has to say why it closed. */
private val CLOSE_REASON_WAIT: Duration = 500.milliseconds

private fun String.intOrNullSafe(): Int? = this.toIntOrNull()

private fun kotlinx.serialization.json.JsonPrimitive.intOrNullSafe(): Int? = content.toIntOrNull()

/** Pick `ws` / `wss` from `http` / `https`. */
private fun String.toWsUrl(): String =
  when {
    startsWith("https://") -> "wss://" + removePrefix("https://").removeSuffix("/")
    startsWith("http://") -> "ws://" + removePrefix("http://").removeSuffix("/")
    else -> "ws://" + removeSuffix("/")
  }

/**
 * Home Assistant refused the access token in the WebSocket handshake (`auth_invalid`): it expired
 * or was revoked. Reconnecting with the same token can't succeed; a caller holding a refresh token
 * mints a new one (the [HaClient] `accessTokenProvider` is asked again on every connect).
 */
class HaAuthInvalidException(message: String) : IllegalStateException(message)

@Serializable
data class DashboardSummary(val urlPath: String?, val title: String, val icon: String? = null)

/** How long [HaClient.fetchTemperatureUnit] waits for `get_config` before going on without it. */
private val CONFIG_TIMEOUT: Duration = 3.seconds

/**
 * Subset of HA's `config` payload we care about. HA's `external_url` is set when the user has
 * configured remote access (Nabu Casa, reverse proxy, etc.); `internal_url` is what the user
 * configured for LAN access. Either may be null if the user hasn't set them.
 */
@Serializable
data class HaInstanceConfig(
  val version: String? = null,
  val locationName: String? = null,
  val internalUrl: String? = null,
  val externalUrl: String? = null,
  /**
   * Where this instance answers from the internet, [externalUrl] or not: see
   * [HaClient.fetchPublicUrl], which a session fills it from. Not part of `get_config`.
   */
  val publicUrl: String? = null,
  /** `unit_system.temperature`: `°C` or `°F`, the unit climate temperatures are reported in. */
  val temperatureUnit: String? = null,
  /** The home's time zone, as an IANA name. */
  val timeZone: String? = null,
  /**
   * `components`: the integrations Home Assistant has loaded, such as `terrazzo` once the Terrazzo
   * integration is set up.
   */
  val components: Set<String> = emptySet(),
)

/** Read a `get_config` result (the same shape as REST `GET /api/config`). */
internal fun instanceConfigOf(result: JsonObject): HaInstanceConfig =
  HaInstanceConfig(
    version = result["version"]?.nullableString(),
    locationName = result["location_name"]?.nullableString(),
    internalUrl = result["internal_url"]?.nullableString(),
    externalUrl = result["external_url"]?.nullableString(),
    timeZone = result["time_zone"]?.nullableString(),
    temperatureUnit =
      ((result["unit_system"] as? JsonObject)?.get("temperature"))?.nullableString()?.takeIf {
        it.isNotBlank()
      },
    components =
      (result["components"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.toSet()
        .orEmpty(),
  )

/**
 * The first https address among a `network/url` result's `external` and `cloud` and the configured
 * override. Only https: the app refuses plain http outside the local network.
 */
internal fun publicUrlOf(urls: JsonObject, configuredExternalUrl: String?): String? =
  sequenceOf(
      urls["external"]?.nullableString(),
      urls["cloud"]?.nullableString(),
      configuredExternalUrl,
    )
    .mapNotNull { it?.trim()?.trimEnd('/') }
    .firstOrNull { it.startsWith("https://", ignoreCase = true) }

/** Every value a recorder statistic can carry. */
private val STATISTIC_TYPES = listOf("mean", "min", "max", "sum", "state", "change")

private fun kotlinx.serialization.json.JsonElement.nullableString(): String? =
  when (this) {
    is kotlinx.serialization.json.JsonNull -> null
    is kotlinx.serialization.json.JsonPrimitive -> content
    else -> null
  }

/**
 * A command refused before it was written to the socket (none open, or it closed or was replaced
 * first): Home Assistant never saw it, so it is safe to send again on another connection. Any other
 * failure may have reached Home Assistant.
 */
class CommandNotSentException(message: String) : IllegalStateException(message)

/**
 * Home Assistant answered a command with an error: [code] is its error code (`unauthorized`,
 * `not_found`, or a command's own), [reason] its message for the person.
 */
class HaCommandException(val command: String, val code: String?, val reason: String) :
  IllegalStateException("HA command $command failed: $reason")

/** [command] was sent, but Home Assistant didn't answer in time. It may still have run. */
class HaCommandTimeoutException(val command: String) :
  IllegalStateException("Home Assistant didn't answer")

/**
 * The answer to the command [type]. Not [withTimeout], whose exception is a cancellation: callers'
 * loops rethrow those, and would stop for good on one slow answer.
 */
private suspend fun CompletableDeferred<JsonObject>.awaitAnswer(
  type: String,
  timeoutMillis: Long,
): JsonObject =
  withTimeoutOrNull(timeoutMillis) { await() } ?: throw HaCommandTimeoutException(type)

/** The socket looked open, but Home Assistant didn't answer a ping on it. */
class NoAnswerException : IllegalStateException("No answer to a ping")

/**
 * The entity registry display list's `ec`: an index into Home Assistant's entity categories
 * (`config`, `diagnostic`), or null for an entity without one.
 */
internal fun entityCategoryOf(element: kotlinx.serialization.json.JsonElement?): String? =
  when ((element as? JsonPrimitive)?.intOrNull) {
    0 -> "config"
    1 -> "diagnostic"
    else -> (element as? JsonPrimitive)?.takeIf { it.isString }?.content
  }
