package ee.schimke.terrazzo.core.session

import ee.schimke.ha.model.EntityState
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.uri
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Demo mode's Home Assistant: an in-process server on loopback that serves [DemoData] over Home
 * Assistant's own protocol, so a demo session runs the same code a real one does — the WebSocket,
 * JSON parsing of a full `get_states` snapshot, `state_changed` events, token refresh, and images
 * fetched over HTTP and decoded — and allocates what a real installation allocates. Without it,
 * demo mode's memory use understated a real server's by about a third (#1936).
 *
 * It answers the commands a dashboard reads with: auth, `get_states`, `subscribe_events`
 * (`state_changed` on a [tickMillis] cadence, for entities whose demo values moved), Lovelace
 * dashboards and configs, the entity, device and area registries, `get_config`, history and
 * `call_service` (into [router], which the dashboard's own demo taps also use). Anything else is
 * refused as `unknown_command`, as a Home Assistant without the Terrazzo integration refuses it.
 * `POST /auth/token` mints access tokens; `GET` of any other path serves [images].
 *
 * Bound to 127.0.0.1 on a free port, and every socket must present a token this server minted. The
 * data is the same demo data the app bundles.
 */
class DemoHaServer(
  /**
   * The picture for a request's path and query (`/api/camera_proxy/camera.x?frame=12`), or null.
   */
  private val images: (pathAndQuery: String) -> DemoImage? = { null },
  private val clock: () -> Long = { System.currentTimeMillis() },
  private val router: DemoActionRouter = DemoData.actionRouter,
  private val tickMillis: Long = 1_000L,
) {
  /** An encoded picture, as an HTTP response carries it. */
  class DemoImage(val bytes: ByteArray, val contentType: String)

  private val random = SecureRandom()
  private val tokens: MutableSet<String> = ConcurrentHashMap.newKeySet()

  /** A token the first connect can present; later ones come from `POST /auth/token`. */
  val initialToken: String = mintToken()

  private var server: EmbeddedServer<*, *>? = null

  @Volatile private var port: Int = 0

  /** Where the server listens, once [start]ed. */
  val url: String
    get() = "http://127.0.0.1:$port"

  /** Starts the server if it isn't running; idempotent. */
  @Synchronized
  fun start(): DemoHaServer {
    if (server != null) return this
    val started = embeddedServer(CIO, host = "127.0.0.1", port = 0) { module() }.start(wait = false)
    port = runBlocking { started.engine.resolvedConnectors().first().port }
    server = started
    return this
  }

  @Synchronized
  fun stop() {
    server?.stop(gracePeriodMillis = 100, timeoutMillis = 500)
    server = null
  }

  /** A new access token, as `POST /auth/token` hands out. */
  fun mintToken(): String {
    val bytes = ByteArray(24).also(random::nextBytes)
    return bytes.joinToString("") { "%02x".format(it) }.also(tokens::add)
  }

  private fun Application.module() {
    install(WebSockets)
    routing {
      post("/auth/token") {
        val body = buildJsonObject {
          put("access_token", mintToken())
          put("token_type", "Bearer")
          put("expires_in", TOKEN_LIFETIME_SECONDS)
        }
        call.respondText(body.toString(), ContentType.Application.Json)
      }
      webSocket("/api/websocket") { serve() }
      get("{path...}") {
        val image = images(call.request.uri)
        if (image == null) {
          call.respondText("Not found", status = HttpStatusCode.NotFound)
        } else {
          call.respondBytes(image.bytes, ContentType.parse(image.contentType))
        }
      }
    }
  }

  private suspend fun DefaultWebSocketServerSession.serve() {
    val sendLock = Mutex()
    suspend fun reply(message: JsonObject) = sendLock.withLock {
      send(Frame.Text(message.toString()))
    }

    reply(
      buildJsonObject {
        put("type", "auth_required")
        put("ha_version", HA_VERSION)
      },
    )
    val auth = (incoming.receive() as? Frame.Text)?.readText()?.let(::parse) ?: return
    if (auth["access_token"]?.jsonPrimitive?.contentOrNull !in tokens) {
      reply(
        buildJsonObject {
          put("type", "auth_invalid")
          put("message", "Invalid access token")
        },
      )
      return
    }
    reply(
      buildJsonObject {
        put("type", "auth_ok")
        put("ha_version", HA_VERSION)
      },
    )

    val subscriptions = mutableListOf<Job>()
    try {
      for (frame in incoming) {
        val command = (frame as? Frame.Text)?.readText()?.let(::parse) ?: continue
        val id = command["id"]?.jsonPrimitive?.int ?: continue
        val type = command["type"]?.jsonPrimitive?.contentOrNull
        val result: JsonElement? =
          when (type) {
            "get_states" -> statesJson()
            "subscribe_events" -> {
              if (command["event_type"]?.jsonPrimitive?.contentOrNull == "state_changed") {
                subscriptions += launch { streamStateChanges(id, ::reply) }
              }
              JsonNull
            }
            "unsubscribe_events" -> JsonNull
            "lovelace/dashboards/list" -> dashboardsJson()
            "lovelace/config" -> dashboardConfig(command["url_path"]?.jsonPrimitive?.contentOrNull)
            "config/entity_registry/list_for_display" -> entityRegistryJson()
            "config/device_registry/list" -> JsonArray(emptyList())
            "config/area_registry/list" -> areasJson()
            "get_config" -> configJson()
            "history/history_during_period" -> historyJson(command)
            "recorder/get_statistics_metadata" -> statisticsMetadataJson(command)
            "recorder/statistics_during_period" -> statisticsJson(command)
            "call_service" -> {
              callService(command)
              buildJsonObject { put("context", contextJson()) }
            }
            "persistent_notification/get",
            "logbook/get_events" -> JsonArray(emptyList())
            else -> null
          }
        reply(
          if (result != null) {
            buildJsonObject {
              put("id", id)
              put("type", "result")
              put("success", true)
              put("result", result)
            }
          } else {
            buildJsonObject {
              put("id", id)
              put("type", "result")
              put("success", false)
              put(
                "error",
                buildJsonObject {
                  put("code", "unknown_command")
                  put("message", "Unknown command.")
                },
              )
            }
          },
        )
      }
    } finally {
      subscriptions.forEach { it.cancel() }
    }
  }

  /** `state_changed` events for each entity whose demo value moved since the last tick. */
  private suspend fun kotlinx.coroutines.CoroutineScope.streamStateChanges(
    subscriptionId: Int,
    reply: suspend (JsonObject) -> Unit,
  ) {
    var last = DemoData.snapshot(clock(), router).states
    while (isActive) {
      delay(tickMillis)
      val nowMs = clock()
      val now = DemoData.snapshot(nowMs, router).states
      for ((entityId, state) in now) {
        val old = last[entityId]
        if (old == state) continue
        reply(
          buildJsonObject {
            put("id", subscriptionId)
            put("type", "event")
            put(
              "event",
              buildJsonObject {
                put("event_type", "state_changed")
                put(
                  "data",
                  buildJsonObject {
                    put("entity_id", entityId)
                    put("old_state", old?.let { stateJson(it, nowMs) } ?: JsonNull)
                    put("new_state", stateJson(state, nowMs))
                  },
                )
                put("origin", "LOCAL")
                put("time_fired", Instant.fromEpochMilliseconds(nowMs).toString())
                put("context", contextJson())
              },
            )
          },
        )
      }
      last = now
    }
  }

  private fun statesJson(): JsonArray {
    val nowMs = clock()
    return JsonArray(DemoData.snapshot(nowMs, router).states.values.map { stateJson(it, nowMs) })
  }

  private fun stateJson(state: EntityState, nowMs: Long): JsonObject = buildJsonObject {
    val fallback = Instant.fromEpochMilliseconds(nowMs).toString()
    put("entity_id", state.entityId)
    put("state", state.state)
    put("attributes", state.attributes)
    put("last_changed", state.lastChanged?.toString() ?: fallback)
    put("last_updated", state.lastUpdated?.toString() ?: fallback)
    put("context", contextJson())
  }

  private fun contextJson(): JsonObject = buildJsonObject {
    put("id", mintId())
    put("parent_id", JsonNull)
    put("user_id", JsonNull)
  }

  private fun mintId(): String {
    val bytes = ByteArray(13).also(random::nextBytes)
    return bytes.joinToString("") { "%02x".format(it) }
  }

  /** Every demo board. The first is the default dashboard, which HA lists as `lovelace`. */
  private fun dashboardsJson(): JsonArray =
    JsonArray(
      DemoData.dashboards.map { summary ->
        buildJsonObject {
          put("url_path", summary.urlPath ?: DEFAULT_URL_PATH)
          put("title", summary.title)
          put("mode", "storage")
          put("require_admin", false)
          put("show_in_sidebar", true)
        }
      },
    )

  private fun dashboardConfig(urlPath: String?): JsonElement? {
    val path = urlPath?.takeUnless { it == DEFAULT_URL_PATH }
    return DemoData.rawDashboardConfig(path)?.let(::parse)
  }

  private fun entityRegistryJson(): JsonObject {
    val devices = DemoData.snapshot(clock(), router).devices
    return buildJsonObject {
      put(
        "entities",
        buildJsonArray {
          for ((entityId, info) in devices) {
            add(
              buildJsonObject {
                put("ei", entityId)
                info.integration?.let { put("pl", it) }
                info.translationKey?.let { put("tk", it) }
                info.displayPrecision?.let { put("dp", it) }
                info.deviceId?.let { put("di", it) }
                info.areaId?.let { put("ai", it) }
              },
            )
          }
        },
      )
    }
  }

  private fun areasJson(): JsonArray =
    JsonArray(
      DemoData.areas.values.map { area ->
        buildJsonObject {
          put("area_id", area.id)
          put("name", area.name)
          put("floor_id", area.floorId?.let(::JsonPrimitive) ?: JsonNull)
          area.icon?.let { put("icon", it) }
          put("aliases", JsonArray(area.aliases.map(::JsonPrimitive)))
        }
      },
    )

  private fun configJson(): JsonObject = buildJsonObject {
    put("version", HA_VERSION)
    put("location_name", "Demo home")
    put("time_zone", "UTC")
    put("unit_system", buildJsonObject { put("temperature", "°C") })
    put("components", JsonArray(emptyList()))
  }

  /** History as [DemoData.history] samples it, with attributes unless `no_attributes` is asked. */
  private fun historyJson(command: JsonObject): JsonObject {
    val attributes = command["no_attributes"]?.jsonPrimitive?.booleanOrNull != true
    val ids = command["entity_ids"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
    val start = command["start_time"]?.jsonPrimitive?.contentOrNull?.let(Instant::parse)
    val nowMs = clock()
    val hours =
      start?.let { ((nowMs - it.toEpochMilliseconds()) / 3_600_000L).toInt().coerceAtLeast(1) }
        ?: 24
    val history = DemoData.history(ids.orEmpty(), hours, nowMs)
    return buildJsonObject {
      for ((entityId, points) in history) {
        put(
          entityId,
          buildJsonArray {
            for (point in points) {
              add(
                buildJsonObject {
                  put("s", point.state)
                  if (attributes) put("a", point.attributes)
                  put("lu", point.ts.toEpochMilliseconds() / 1000.0)
                },
              )
            }
          },
        )
      }
    }
  }

  /** What each asked-for demo sensor's statistics are: every one is a measurement. */
  private fun statisticsMetadataJson(command: JsonObject): JsonArray {
    val states = DemoData.snapshot(clock(), router).states
    return buildJsonArray {
      for (id in command.ids("statistic_ids")) {
        val unit = states[id]?.attributes?.get("unit_of_measurement") ?: continue
        add(
          buildJsonObject {
            put("statistic_id", id)
            put("name", JsonNull)
            put("source", "recorder")
            put("has_sum", false)
            put("unit_class", JsonNull)
            put("statistics_unit_of_measurement", unit)
          },
        )
      }
    }
  }

  /** The demo history of each sensor, as the recorder's hourly, daily or longer statistics. */
  private fun statisticsJson(command: JsonObject): JsonObject {
    val start = Instant.parse(command.getValue("start_time").jsonPrimitive.content)
    val end = command["end_time"]?.jsonPrimitive?.contentOrNull?.let(Instant::parse)
    val nowMs = clock()
    val hours = ((nowMs - start.toEpochMilliseconds()) / 3_600_000L).toInt().coerceAtLeast(1)
    val bucketMs =
      when (command["period"]?.jsonPrimitive?.contentOrNull) {
        "5minute" -> 300_000L
        "hour" -> 3_600_000L
        "day" -> 86_400_000L
        "week" -> 7 * 86_400_000L
        else -> 30 * 86_400_000L
      }
    return buildJsonObject {
      for ((id, points) in DemoData.history(command.ids("statistic_ids"), hours, nowMs)) {
        val buckets =
          points
            .filter { it.ts >= start && (end == null || it.ts < end) }
            .mapNotNull { p -> p.state.toDoubleOrNull()?.let { p.ts.toEpochMilliseconds() to it } }
            .groupBy({ (ts, _) -> ts / bucketMs * bucketMs }, { (_, value) -> value })
        put(
          id,
          buildJsonArray {
            for ((at, values) in buckets.toSortedMap()) {
              add(
                buildJsonObject {
                  put("start", at)
                  put("end", at + bucketMs)
                  put("mean", values.average())
                  put("min", values.min())
                  put("max", values.max())
                },
              )
            }
          },
        )
      }
    }
  }

  private fun JsonObject.ids(key: String): List<String> =
    this[key]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()

  /** Toggles, covers and set points, through [router], the same way a demo tap changes them. */
  private fun callService(command: JsonObject) {
    val domain = command["domain"]?.jsonPrimitive?.contentOrNull ?: return
    val service = command["service"]?.jsonPrimitive?.contentOrNull ?: return
    val target =
      (command["target"] as? JsonObject)?.get("entity_id")
        ?: (command["service_data"] as? JsonObject)?.get("entity_id")
    val entityIds =
      when (target) {
        is JsonArray -> target.mapNotNull { it.jsonPrimitive.contentOrNull }
        null -> emptyList()
        else -> listOfNotNull(target.jsonPrimitive.contentOrNull)
      }
    val nowMs = clock()
    val states = DemoData.snapshot(nowMs, router).states
    for (entityId in entityIds) {
      val state = states[entityId] ?: continue
      when {
        domain == "cover" -> {
          val coverCommand =
            when (service) {
              "open_cover" -> CoverCommand.Open
              "close_cover" -> CoverCommand.Close
              "stop_cover" -> CoverCommand.Stop
              else -> continue
            }
          router.requestCover(entityId, coverCommand, nowMs, state.demoCoverPositionPercent())
        }
        domain == "climate" || domain == "humidifier" ->
          (command["service_data"] as? JsonObject)?.let {
            router.applySetPoint(entityId, service, it)
          }
        service == "toggle" -> router.applyToggle(entityId, state.state)
        service == "turn_on" && state.state != "on" -> router.applyToggle(entityId, state.state)
        service == "turn_off" && state.state == "on" -> router.applyToggle(entityId, state.state)
      }
    }
  }

  private fun parse(text: String): JsonObject? = runCatching {
    json.parseToJsonElement(text).jsonObject
  }
    .getOrNull()

  private companion object {
    const val HA_VERSION = "2026.12.0"
    const val DEFAULT_URL_PATH = "lovelace"
    const val TOKEN_LIFETIME_SECONDS = 1800
    val json = Json { ignoreUnknownKeys = true }
  }
}
