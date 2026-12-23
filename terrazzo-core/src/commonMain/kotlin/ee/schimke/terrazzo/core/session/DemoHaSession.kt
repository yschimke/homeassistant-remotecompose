package ee.schimke.terrazzo.core.session

import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.Section
import ee.schimke.ha.model.View
import ee.schimke.ha.model.ViewHeader
import ee.schimke.ha.model.historyAttributesOf
import ee.schimke.ha.room.HaArea
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Session for the "Demo mode" toggle — no login, and in shipped builds no network. The benchmark
 * build reads the same data through a loopback Home Assistant (`network`), so its memory
 * calibrations see what a real server costs.
 *
 * Delegates to [DemoData] for dashboards and state so pinned home-screen widgets (which don't hold
 * a session) can render against the same fake data just by calling `DemoData.snapshot()`.
 */
class DemoHaSession(
  private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
  /**
   * Demo-mode action sink. Defaults to the process-scoped router so pinned widgets (which build
   * their own [DemoHaSession]) share the same overrides as the foreground dashboard. Tests pass an
   * isolated instance.
   */
  val actionRouter: DemoActionRouter = DemoData.actionRouter,
  /**
   * The live session demo mode really reads through: a [LiveHaSession] on the in-process demo
   * server (`DemoHaServer`), so a demo session connects, parses and allocates what a real one does.
   * Null keeps everything in process (tests, previews, and platforms without the server).
   */
  private val network: HaSession? = null,
) : HaSession {
  override val baseUrl: String = DemoData.BASE_URL
  override val connectionStatus: StateFlow<SessionConnectionStatus> =
    network?.connectionStatus ?: MutableStateFlow(SessionConnectionStatus.Connected)

  /**
   * In process, refresh every second so demo-mode taps produce visible motion — cover animations
   * sample at a sub-second cadence, and a one-second dashboard refresh keeps the UI on the leading
   * edge of that without burning battery (the active surface is one user-driven screen, not a
   * background widget). Over the network the server pushes `state_changed` events instead.
   */
  override val refreshIntervalMillis: Long? = if (network == null) 1_000L else null

  override val accessToken: String?
    get() = network?.accessToken

  override val liveStates: StateFlow<HaSnapshot?>
    get() = network?.liveStates ?: super.liveStates

  override suspend fun connect() {
    network?.connect()
  }

  override suspend fun disconnect() {
    network?.disconnect()
  }

  override suspend fun listDashboards(): List<DashboardSummary> =
    network?.listDashboards()?.map {
      // The server lists the default board as Home Assistant does; demo mode names it null.
      if (it.urlPath == DEFAULT_URL_PATH) it.copy(urlPath = null) else it
    } ?: DemoData.dashboards

  override suspend fun loadDashboard(urlPath: String?): Pair<Dashboard, HaSnapshot> =
    network?.loadDashboard(urlPath) ?: dashboardNow(urlPath)

  /** What the first frame paints before the network answers: the same data, read in process. */
  override fun dashboardsNow(): List<DashboardSummary> = DemoData.dashboards

  override fun dashboardNow(urlPath: String?): Pair<Dashboard, HaSnapshot> =
    DemoData.dashboard(urlPath) to DemoData.snapshot(clock(), actionRouter)

  override suspend fun fetchHistory(
    entityIds: List<String>,
    hours: Int,
  ): Map<String, List<HistoryPoint>> =
    network?.fetchHistory(entityIds, hours) ?: DemoData.history(entityIds, hours, clock())

  override suspend fun callService(
    domain: String,
    service: String,
    entityId: String?,
    serviceData: JsonObject,
  ) {
    network?.callService(domain, service, entityId, serviceData)
  }

  override suspend fun loadSnapshot(): HaSnapshot =
    network?.loadSnapshot() ?: loadDashboard(null).second

  override suspend fun close() {
    network?.close()
  }

  private companion object {
    const val DEFAULT_URL_PATH = "lovelace"
  }
}

/**
 * Fake dashboard + entity state for demo mode. Powered by the seven captured Lovelace dashboards
 * under `terrazzo-core/src/androidMain/resources/dashboards/<name>/` — scrubbed twice (the
 * `homeassistant-agents` repo's `_sanitize.py` for IPs/MACs/tokens/lat-lon, then this repo's
 * `terrazzo-core/scripts/scrub-demo-dashboards.py` for entity-id serials and friendly-name leaks).
 *
 * Numeric sensor values drift on a per-minute cadence so the in-app demo and pinned widgets show
 * animation — see [snapshot]. Toggle states (lights, switches) flip on a few different cadences
 * too.
 */
object DemoData {
  const val BASE_URL: String = "demo://terrazzo"

  fun isDemo(baseUrl: String?): Boolean = baseUrl == BASE_URL

  /**
   * Process-scoped router shared by every [DemoHaSession] (foreground dashboards and pinned
   * widgets) so an action fired on one surface is visible on the others.
   */
  val actionRouter: DemoActionRouter = DemoActionRouter()

  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
  }

  /** Captured boards bundled in resources, in dashboard-picker order. */
  private val BOARDS: List<DemoBoard> =
    listOf(
      DemoBoard(slug = "security", title = "Security"),
      DemoBoard(slug = "3d_printing", title = "3D Printing"),
      DemoBoard(slug = "climate", title = "Climate"),
      DemoBoard(slug = "energy", title = "Energy"),
      DemoBoard(slug = "github", title = "GitHub"),
      DemoBoard(slug = "meshcore", title = "Meshcore"),
      DemoBoard(slug = "networks", title = "Networks"),
    )

  val dashboards: List<DashboardSummary> = BOARDS.mapIndexed { i, b ->
    DashboardSummary(
      urlPath = if (i == 0) null else b.slug.replace('_', '-'),
      title = b.title,
      icon = null,
    )
  }

  /**
   * Pre-loaded dashboards (config + entity state) per slug. Reading resources is JVM-cheap but we
   * cache anyway since the picker flips between boards frequently.
   */
  private val cachedDashboards: Map<String, Dashboard> = BOARDS.associate { b ->
    b.slug to loadDashboard(b)
  }

  private val baseStates: Map<String, EntityState> =
    BOARDS.flatMap { b -> loadStates(b).entries }.associate { it.key to it.value }

  /**
   * The demo house's rooms, so the room controls have somewhere to stand: each climate zone, the
   * garage the security board watches and the workshop the printers are in.
   */
  val areas: Map<String, HaArea> =
    listOf(
        HaArea("downstairs", "Downstairs"),
        HaArea("upstairs", "Upstairs"),
        HaArea("kids_room", "Kids' room"),
        HaArea("garage", "Garage"),
        HaArea("workshop", "Workshop"),
      )
      .associateBy { it.id }

  /** The room each demo entity is in ([areas]); what a live registry's `area_id` would say. */
  private val demoAreaOf: Map<String, String> =
    mapOf(
      "climate.downstairs" to "downstairs",
      "climate.upstairs" to "upstairs",
      "climate.kids_room" to "kids_room",
      "cover.garage_door_garage_door_2" to "garage",
      "light.garage_door_garage_door_light" to "garage",
      "fan.a1mini_sn1_cooling_fan" to "workshop",
      "light.a1mini_sn1_chamber_light" to "workshop",
      "light.p2s_sn2_chamber_light" to "workshop",
    )

  /**
   * Which device each entity belongs to, from each board's `devices.json` where it has one, with
   * the room [demoAreaOf] puts it in.
   */
  private val baseDevices: Map<String, ee.schimke.ha.design.DeviceInfo> = run {
    val devices = BOARDS.flatMap { b -> loadDevices(b).entries }.associate { it.key to it.value }
    devices +
      demoAreaOf.mapValues { (id, area) ->
        (devices[id] ?: ee.schimke.ha.design.DeviceInfo()).copy(areaId = area)
      }
  }

  fun dashboard(urlPath: String?): Dashboard {
    val slug = urlPathToSlug(urlPath)
    return cachedDashboards[slug] ?: cachedDashboards[BOARDS.first().slug]!!
  }

  fun snapshot(
    nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    router: DemoActionRouter = actionRouter,
  ): HaSnapshot {
    val drifted = baseStates.mapValues { (id, st) -> drift(id, st, nowMs) }
    val withOverrides = router.snapshotOverrides(drifted, nowMs)
    return HaSnapshot(states = withOverrides, devices = baseDevices, areas = areas)
  }

  /**
   * Synthesize a plausible history series for [entityIds] by sampling the same [drift] curve
   * backwards in time. Numeric sensors trace the sinusoid the live demo animates; on/off entities
   * reproduce the toggle cadence as a step series. Unknown entities yield no points. Sampled at
   * ~15-minute resolution, clamped to a sane point count so a 7-day window doesn't produce
   * thousands of samples.
   */
  fun history(
    entityIds: List<String>,
    hours: Int,
    nowMs: Long = Clock.System.now().toEpochMilliseconds(),
  ): Map<String, List<HistoryPoint>> {
    val pointCount = (hours * 4).coerceIn(12, 96)
    val stepMs = (hours * 3_600_000L / pointCount).coerceAtLeast(1L)
    return entityIds.associateWith { id ->
      val base = baseStates[id] ?: return@associateWith emptyList()
      (pointCount downTo 0).map { k ->
        val t = nowMs - k * stepMs
        val state = drift(id, base, t)
        val attributes =
          if (id.startsWith("climate.") && k > 0) heatingAt(state.attributes, k * stepMs)
          else state.attributes
        HistoryPoint(
          ts = Instant.fromEpochMilliseconds(t),
          state = state.state,
          attributes = historyAttributesOf(id, attributes),
        )
      }
    }
  }

  /**
   * A demo thermostat's temperatures [agoMs] before its [now] attributes: the room rises while it
   * heats and falls while it rests, every four hours, under a target set back by 2° for eight hours
   * of each day.
   */
  private fun heatingAt(now: JsonObject, agoMs: Long): JsonObject {
    val room = now["current_temperature"]?.jsonPrimitive?.doubleOrNull ?: return now
    val target = now["temperature"]?.jsonPrimitive?.doubleOrNull ?: return now
    val hoursAgo = agoMs / 3_600_000.0
    val intoSetBack = hoursAgo % 24 - 8
    val setBack = intoSetBack in 0.0..8.0
    val dip = if (setBack) 1.2 * sin(intoSetBack / 8 * PI) else 0.0
    val cycle = hoursAgo / 4 * 2 * PI
    val attributes = now.toMutableMap()
    attributes["current_temperature"] =
      JsonPrimitive(fixedDecimals(room - 0.7 * sin(cycle) - dip, 1).toDouble())
    attributes["temperature"] = JsonPrimitive(if (setBack) target - 2 else target)
    // Time runs against `hoursAgo`, so the room warms where the cycle's slope is positive.
    attributes["hvac_action"] = JsonPrimitive(if (cos(cycle) > 0) "heating" else "idle")
    return JsonObject(attributes)
  }

  /**
   * The bundled Lovelace config for [urlPath], as Home Assistant's `lovelace/config` answers it:
   * the raw JSON text, for the demo server to send. Null when the board has no captured config.
   */
  fun rawDashboardConfig(urlPath: String?): String? =
    readResource("/dashboards/${urlPathToSlug(urlPath)}/lovelace_config.json")

  private fun urlPathToSlug(urlPath: String?): String {
    if (urlPath == null) return BOARDS.first().slug
    return BOARDS.firstOrNull { it.slug.replace('_', '-') == urlPath || it.slug == urlPath }?.slug
      ?: BOARDS.first().slug
  }

  private fun loadDashboard(b: DemoBoard): Dashboard {
    val text = readResource("/dashboards/${b.slug}/lovelace_config.json") ?: return emptyBoard(b)
    return parseDashboard(text, b.title)
  }

  private fun loadStates(b: DemoBoard): Map<String, EntityState> {
    val text = readResource("/dashboards/${b.slug}/entity_states.json") ?: return emptyMap()
    return parseStates(text)
  }

  private fun loadDevices(b: DemoBoard): Map<String, ee.schimke.ha.design.DeviceInfo> {
    val text = readResource("/dashboards/${b.slug}/devices.json") ?: return emptyMap()
    return parseDevices(text)
  }

  private fun emptyBoard(b: DemoBoard): Dashboard = Dashboard(title = b.title)

  private fun readResource(path: String): String? = demoDashboardFile(path)

  private fun parseDashboard(text: String, fallbackTitle: String): Dashboard {
    val root = Json.parseToJsonElement(text).jsonObject
    val title = root["title"]?.jsonPrimitive?.content ?: fallbackTitle
    val views = (root["views"] as? JsonArray)?.map { parseView(it.jsonObject) } ?: emptyList()
    return Dashboard(title = title, views = views)
  }

  private fun parseView(obj: JsonObject): View {
    val title = obj["title"]?.jsonPrimitive?.content
    val type = obj["type"]?.jsonPrimitive?.content
    val maxColumns = obj["max_columns"]?.jsonPrimitive?.content?.toIntOrNull()
    val cards = (obj["cards"] as? JsonArray)?.mapNotNull { it.toCardConfig() } ?: emptyList()
    val sections =
      (obj["sections"] as? JsonArray)?.mapNotNull { el ->
        val s = el as? JsonObject ?: return@mapNotNull null
        Section(
          type = s["type"]?.jsonPrimitive?.content,
          title = s["title"]?.jsonPrimitive?.content,
          cards = (s["cards"] as? JsonArray)?.mapNotNull { c -> c.toCardConfig() } ?: emptyList(),
          columnSpan = s["column_span"]?.jsonPrimitive?.content?.toIntOrNull(),
          rowSpan = s["row_span"]?.jsonPrimitive?.content?.toIntOrNull(),
        )
      } ?: emptyList()
    return View(
      title = title,
      // A card's `navigate` action names its view by this path.
      path = obj["path"]?.jsonPrimitive?.content,
      type = type,
      maxColumns = maxColumns,
      denseSectionPlacement =
        obj["dense_section_placement"]?.jsonPrimitive?.content?.toBooleanStrictOrNull(),
      header = ViewHeader.fromJson(obj["header"]),
      cards = cards,
      sections = sections,
    )
  }

  private fun kotlinx.serialization.json.JsonElement.toCardConfig(): CardConfig? {
    val obj = this as? JsonObject ?: return null
    val type = obj["type"]?.jsonPrimitive?.content ?: return null
    return CardConfig(type = type, raw = obj)
  }

  /**
   * The demo's device registry, `devices.json` beside the states: entity id → [DeviceInfo] (which
   * device it belongs to), as `HaClient.fetchDevices` reports it from a live Home Assistant. Cards
   * configured by device (the Bambu Lab cards' `printer:`) find their entities through it.
   */
  private fun parseDevices(text: String): Map<String, ee.schimke.ha.design.DeviceInfo> = Json {
    ignoreUnknownKeys = true
  }
    .decodeFromString(
      kotlinx.serialization.serializer<Map<String, ee.schimke.ha.design.DeviceInfo>>(),
      text,
    )

  private fun parseStates(text: String): Map<String, EntityState> {
    val root = Json.parseToJsonElement(text).jsonObject
    return root.entries
      .mapNotNull { (id, el) ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val state = obj["state"]?.jsonPrimitive?.content ?: return@mapNotNull null
        val attrs = (obj["attributes"] as? JsonObject) ?: JsonObject(emptyMap())
        id to EntityState(entityId = id, state = state, attributes = attrs)
      }
      .toMap()
  }

  /**
   * Per-minute drift: numeric sensors get a small sinusoidal offset keyed by the entity id and the
   * minute-bucket of `nowMs`, so each minute brings new but plausible values. Lights and switches
   * toggle on coarser cadences (5/8/15 minutes) so the user sees the dashboard "live" without a
   * jittery, fast feel.
   */
  private fun drift(entityId: String, base: EntityState, nowMs: Long): EntityState {
    val minute = (nowMs / 60_000L).toInt()
    val phase = (entityId.hashCode().toLong() and 0xFFFFL).toDouble()
    val seed = (minute + phase / 1000.0)
    val unit = base.attributes["unit_of_measurement"]?.jsonPrimitive?.content
    val deviceClass = base.attributes["device_class"]?.jsonPrimitive?.content

    val originalNumber = base.state.toDoubleOrNull()
    val newState: String? =
      when {
        originalNumber != null && unit != null -> {
          val amplitude =
            when (deviceClass) {
              "battery" -> 1.0
              "humidity",
              "moisture" -> 1.5
              "temperature" -> 0.4
              "power",
              "energy",
              "current",
              "voltage" -> originalNumber * 0.08 + 5.0
              "pressure" -> 0.6
              "illuminance" -> originalNumber * 0.12 + 1.0
              else -> originalNumber * 0.05 + 0.5
            }
          val drifted =
            clampForDeviceClass(
              deviceClass = deviceClass,
              unit = unit,
              originalNumber = originalNumber,
              value = originalNumber + amplitude * sin(seed * 0.7),
            )
          formatLikeOriginal(base.state, drifted)
        }
        base.state == "on" || base.state == "off" -> {
          if (entityId.startsWith("light.")) {
            val toggle = (minute + (phase.toLong() % 7)) % 8 == 0L
            if (toggle) flipBinary(base.state) else null
          } else if (entityId.startsWith("switch.")) {
            val toggle = (minute + (phase.toLong() % 5)) % 15 == 0L
            if (toggle) flipBinary(base.state) else null
          } else null
        }
        else -> null
      }
    val withState =
      if (newState != null && newState != base.state) {
        base.copy(state = newState)
      } else base
    if (!entityId.startsWith("camera.")) return withState

    // A camera's picture is a new frame every ten seconds, like a real `camera_proxy` URL whose
    // token rotates. The app serves the demo-host URL from a generated stand-in image (with the
    // frame's time burned in as an on-screen display), so the card itself carries nothing
    // demo-specific.
    val attrs = withState.attributes.toMutableMap()
    attrs["entity_picture"] = JsonPrimitive(cameraPictureUrl(entityId, nowMs))
    return withState.copy(attributes = JsonObject(attrs))
  }

  /** Length of one demo camera frame: the picture URL changes this often. */
  const val CAMERA_FRAME_MILLIS: Long = 10_000L

  /**
   * The server-relative `entity_picture` of demo camera [entityId] at [nowMs]. Resolved against
   * [BASE_URL] like any Home Assistant picture; the `frame` query is the frame's start time divided
   * by [CAMERA_FRAME_MILLIS].
   */
  fun cameraPictureUrl(entityId: String, nowMs: Long): String =
    "/api/camera_proxy/$entityId?token=demo&frame=${nowMs / CAMERA_FRAME_MILLIS}"

  private fun formatLikeOriginal(original: String, value: Double): String {
    val dotIndex = original.indexOf('.')
    val decimals = if (dotIndex == -1) 0 else original.length - dotIndex - 1
    return if (decimals == 0) value.roundToInt().toString() else fixedDecimals(value, decimals)
  }

  /**
   * [value] with exactly [decimals] digits after a `.`, rounded half up: Home Assistant's own
   * notation for a state, whatever the device locale (`String.format` would write `21,5` on a
   * German phone, and is JVM-only).
   */
  internal fun fixedDecimals(value: Double, decimals: Int): String {
    var factor = 1L
    repeat(decimals) { factor *= 10 }
    val scaled = (abs(value) * factor).roundToLong()
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    val fraction = (scaled % factor).toString().padStart(decimals, '0')
    return "$sign${scaled / factor}.$fraction"
  }

  private fun flipBinary(state: String): String = if (state == "on") "off" else "on"

  private fun clampForDeviceClass(
    deviceClass: String?,
    unit: String?,
    originalNumber: Double,
    value: Double,
  ): Double =
    when {
      deviceClass == "battery" || deviceClass == "humidity" || deviceClass == "moisture" ->
        value.coerceIn(0.0, 100.0)
      unit == "%" && originalNumber in 0.0..100.0 -> value.coerceIn(0.0, 100.0)
      deviceClass == "illuminance" ||
        deviceClass == "power" ||
        deviceClass == "energy" ||
        deviceClass == "current" ||
        deviceClass == "voltage" -> value.coerceAtLeast(0.0)
      deviceClass == "pressure" -> value.coerceAtLeast(900.0)
      else -> value
    }

  private data class DemoBoard(val slug: String, val title: String)
}
