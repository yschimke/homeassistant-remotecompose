package ee.schimke.terrazzo.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.text.format.DateFormat
import android.util.Log
import ee.schimke.ha.client.CameraWebRtc
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.defaultTapActionFor
import ee.schimke.terrazzo.core.logs.referencedEntities
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.terrazzoGraph
import ee.schimke.terrazzo.video.liveCameraOf
import ee.schimke.terrazzo.video.liveViewCameras
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * How a launcher widget shows a WebRTC camera (`docs/architecture/live-cameras.md`): a widget can't
 * play video, so while a session follows the widgets' states ([LiveWidgetUpdates.follow]), one
 * frame is taken from the video, kept, and drawn in place of the camera's still, with the time it
 * was taken after the card's name.
 *
 * Only for a card with `camera_view: live`, as on the dashboard: any other camera's still is its
 * own picture already.
 */
internal object WidgetCameraFrames {
  private const val TAG = "WidgetCameraFrames"

  /** The closest together a camera is asked for frames: each is a new connection to it. */
  const val MIN_INTERVAL_MS = 60_000L

  /** How long a camera has to connect and show one, well inside a background window. */
  private val TIMEOUT = 15.seconds

  internal var clock: () -> Long = System::currentTimeMillis

  /** One frame of a camera's video; replaced in tests, which have no native library. */
  internal var takeFrame: suspend (Context, CameraWebRtc, String) -> Bitmap = ::playOneFrame

  internal fun resetForTest() {
    clock = System::currentTimeMillis
    takeFrame = ::playOneFrame
    updating.clear()
  }

  /**
   * Takes a frame of each live camera on the widgets of [session]'s Home Assistant that read one of
   * [changed] (every widget for null). Returns the cameras with a new one. A camera that can't be
   * reached keeps its last.
   */
  suspend fun sample(context: Context, session: HaSession, changed: Set<String>?): Set<String> {
    val signals = session.cameraWebRtc ?: return emptySet()
    val graph = context.terrazzoGraph()
    val cameras =
      graph.widgetStore.installed
        .first()
        .filter { it.baseUrl == session.baseUrl }
        .filter { changed == null || referencedEntities(it.card).any(changed::contains) }
        .flatMapTo(mutableSetOf()) { liveViewCameras(it.card) }
    return sample(context, session, signals, cameras, MIN_INTERVAL_MS)
  }

  /**
   * A frame of each live camera on [card] because its widget was tapped, however recent the last.
   */
  suspend fun sampleNow(context: Context, session: HaSession, card: CardConfig): Set<String> {
    val signals = session.cameraWebRtc ?: return emptySet()
    return sample(context, session, signals, liveViewCameras(card), minIntervalMs = 0)
  }

  private suspend fun sample(
    context: Context,
    session: HaSession,
    signals: CameraWebRtc,
    cameras: Set<String>,
    minIntervalMs: Long,
  ): Set<String> {
    val frames = context.terrazzoGraph().haImageStack.cameraFrames
    return withContext(Dispatchers.IO) {
      cameras
        .filter { camera ->
          val last = frames.takenAtMs(session.baseUrl, camera)
          last == null || clock() - last !in 0 until minIntervalMs
        }
        .map { camera ->
          async {
            val bitmap = frameOrNull(context, signals, camera) ?: return@async null
            try {
              frames.put(session.baseUrl, camera, bitmap, clock())
              camera
            } catch (failure: java.io.IOException) {
              Log.w(TAG, "Couldn't keep a camera's frame", failure)
              null
            }
          }
        }
        .awaitAll()
        .filterNotNull()
        .toSet()
    }
  }

  private suspend fun frameOrNull(
    context: Context,
    signals: CameraWebRtc,
    camera: String,
  ): Bitmap? =
    try {
      withTimeoutOrNull(TIMEOUT) { takeFrame(context, signals, camera) }
        .also { if (it == null) Log.w(TAG, "No frame from a camera in $TIMEOUT") }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Couldn't take a camera's frame", failure)
      null
    }

  private suspend fun playOneFrame(
    context: Context,
    signals: CameraWebRtc,
    camera: String,
  ): Bitmap = context.terrazzoGraph().webRtcPlayer.oneFrame(signals, camera)

  private val updating = ConcurrentHashMap.newKeySet<Int>()

  /** Marks widget [widgetId] as being refreshed, or no longer. Returns whether that is a change. */
  fun updating(widgetId: Int, on: Boolean): Boolean =
    if (on) updating.add(widgetId) else updating.remove(widgetId)

  /**
   * What a tap on a live camera's picture does on its widget: takes a new frame. Written into that
   * picture's own config ([asWidget]) as more-info on an entity no home has, so a tap on another
   * part of the widget that shows the same entity keeps opening its details.
   */
  val REFRESH_TAP: HaAction = HaAction.MoreInfo("terrazzo.refresh_camera")

  private val refreshTapConfig = buildJsonObject {
    put("action", "more-info")
    put("entity", "terrazzo.refresh_camera")
  }

  /**
   * [card] as widget [widgetId] draws it. After the name of each picture whose camera has a frame
   * in [takenAtMs] comes the time it was taken ("Back door · 09:17", with the date once it isn't
   * today's), so an old frame isn't taken for now, or "updating…" while a tap refreshes it; a card
   * that hides its name hides these too. A live `picture-entity` whose tap would open details has
   * [REFRESH_TAP] instead.
   */
  fun asWidget(
    context: Context,
    card: CardConfig,
    snapshot: HaSnapshot,
    takenAtMs: Map<String, Long>,
    widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
  ): CardConfig {
    if (liveViewCameras(card).isEmpty()) return card
    val isUpdating = widgetId in updating
    fun visit(element: JsonElement): JsonElement =
      when (element) {
        is JsonArray -> JsonArray(element.map(::visit))
        is JsonObject -> {
          val drawn = element.mapValuesTo(LinkedHashMap()) { visit(it.value) }
          val camera = liveCameraOf(element)
          if (camera != null) {
            val note =
              if (isUpdating) "updating…" else takenAtMs[camera]?.let { timeText(context, it) }
            val key = if (element.text("type") == "picture-glance") "title" else "name"
            val name =
              element.text(key) ?: if (key == "name") element.entityName(snapshot) else null
            if (note != null && name != null) drawn[key] = JsonPrimitive("$name · $note")
            if (element.opensDetails()) drawn["tap_action"] = refreshTapConfig
          }
          JsonObject(drawn)
        }
        else -> element
      }
    return card.copy(raw = visit(card.raw) as JsonObject)
  }

  private fun JsonObject.entityName(snapshot: HaSnapshot): String? {
    val id = text("entity") ?: return null
    val name = snapshot.states[id]?.attributes?.get("friendly_name") as? JsonPrimitive
    return name?.contentOrNull ?: id
  }

  /** Whether a tap on this `picture-entity` opens an entity's details, as configured or not. */
  private fun JsonObject.opensDetails(): Boolean {
    if (text("type") != "picture-entity") return false
    val tap = this["tap_action"] as? JsonObject
    return if (tap != null) tap.text("action") == "more-info"
    else defaultTapActionFor(text("entity")) is HaAction.MoreInfo
  }

  /** [atMs] in the phone's own time format, after its day and month unless that is today. */
  private fun timeText(context: Context, atMs: Long): String {
    val time = DateFormat.getTimeFormat(context).format(Date(atMs))
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate()
    if (day == Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()) return time
    val locale = Locale.getDefault()
    val pattern = DateFormat.getBestDateTimePattern(locale, "dMMM")
    return "${day.format(DateTimeFormatter.ofPattern(pattern, locale))}, $time"
  }

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
