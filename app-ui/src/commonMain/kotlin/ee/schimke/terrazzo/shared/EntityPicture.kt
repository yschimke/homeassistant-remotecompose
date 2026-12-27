package ee.schimke.terrazzo.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.HaConfig
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cardPictureEntityIds
import ee.schimke.ha.rc.components.parseHaAspectRatio
import ee.schimke.ha.rc.formatState
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.*
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.decodeToImageBitmap

internal data class EntityPictureKey(val path: String, val revision: String)

/** Authenticated HA pictures stay local; no credentials or image URLs go to the design server. */
internal class EntityPictureClient(
  private val config: HaConfig,
  private val tokenProvider: (suspend () -> String)? = null,
  engine: HttpClientEngine? = null,
) {
  private val http =
    if (engine == null) HttpClient { followRedirects = false }
    else HttpClient(engine) { followRedirects = false }

  suspend fun load(key: EntityPictureKey): ByteArray {
    val target = entityPictureUrl(config.baseUrl, key)
    val response = http.get(target) { bearerAuth(tokenProvider?.invoke() ?: config.accessToken) }
    check(response.status.isSuccess())
    return response.bodyAsBytes()
  }

  fun close() = http.close()
}

internal fun entityPictureUrl(base: String, key: EntityPictureKey): Url {
  val origin = Url(base)
  require(origin.protocol in listOf(URLProtocol.HTTP, URLProtocol.HTTPS))
  require(!key.path.startsWith("//"))
  val url =
    when {
      key.path.startsWith("/") ->
        URLBuilder(origin)
          .apply {
            encodedPath = key.path.substringBefore('?')
            encodedParameters.clear()
            key.path
              .substringAfter('?', "")
              .takeIf { it.isNotEmpty() }
              ?.let { encodedParameters.appendAll(parseQueryString(it, decode = false)) }
          }
          .build()
      else -> Url(key.path)
    }
  require(url.protocol == origin.protocol && url.host == origin.host && url.port == origin.port)
  require(url.user == null && url.password == null)
  return URLBuilder(url).apply { parameters.append("terrazzo_frame", key.revision) }.build()
}

internal fun entityPictureKey(entity: EntityState?): EntityPictureKey? {
  if (entity == null || entity.state in setOf("unknown", "unavailable")) return null
  val picture =
    (entity.attributes["entity_picture"] as? JsonPrimitive)?.contentOrNull?.takeIf {
      it.isNotBlank()
    } ?: return null
  // An image entity's state is its image timestamp. A fresh state or token must fetch a fresh
  // frame.
  return EntityPictureKey(picture, "${entity.state}|${entity.lastUpdated ?: ""}")
}

internal fun isEntityPictureCard(card: CardConfig): Boolean {
  val id = (card.raw["entity"] as? JsonPrimitive)?.contentOrNull ?: return false
  return card.type == "picture-entity" ||
    (id.substringBefore('.') in setOf("image", "camera") &&
      card.type in setOf("entity", "tile", "sensor"))
}

@Composable
internal fun EntityPictureCard(
  card: CardConfig,
  snapshot: HaSnapshot,
  cache: DashboardLoadCache<EntityPictureKey, ImageBitmap>,
  onMoreInfo: (String) -> Unit,
  /** The card's live camera, when it asks for one and this host plays them. */
  video: CameraVideo? = null,
) {
  val id = (card.raw["entity"] as? JsonPrimitive)?.contentOrNull
  val entity = snapshot.states[id]
  // The camera whose picture the card shows in place of its entity's own.
  val camera =
    (card.raw["camera_image"] as? JsonPrimitive)?.contentOrNull?.takeIf {
      card.type == "picture-entity"
    }
  val name =
    (card.raw["name"] as? JsonPrimitive)?.contentOrNull
      ?: (entity?.attributes?.get("friendly_name") as? JsonPrimitive)?.contentOrNull
      ?: id
      ?: "Image"
  val key = entityPictureKey(if (camera == null) entity else snapshot.states[camera])
  // The last frame stays up while the next loads (a camera's every few seconds): no blank between.
  var image by remember(id, camera) { mutableStateOf(key?.let { cache.peek(it) }) }
  var failed by remember(key) { mutableStateOf(false) }
  // A camera with only video answers a still with a placeholder: not shown while the video comes.
  val awaitingVideo = video == CameraVideo.Connecting
  LaunchedEffect(key, cache, awaitingVideo) {
    if (awaitingVideo) return@LaunchedEffect
    if (key == null) image = null
    else
      try {
        image = cache.get(key)
        if (isCameraFrame(key.path)) cache.forget(key)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        failed = true
      }
  }
  val tapAction = card.raw["tap_action"] as? JsonObject
  val tap = (tapAction?.get("action") as? JsonPrimitive)?.contentOrNull
  val details = (tapAction?.get("entity") as? JsonPrimitive)?.contentOrNull ?: id
  val tapModifier =
    if (details != null && tap in setOf(null, "more-info"))
      Modifier.clickable(role = Role.Button) { onMoreInfo(details) }
    else Modifier
  OutlinedCard(Modifier.fillMaxWidth().entityDetails(id, onMoreInfo).then(tapModifier)) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if ((card.raw["show_name"] as? JsonPrimitive)?.booleanOrNull != false)
        Text(name, style = MaterialTheme.typography.titleSmall)
      val aspect =
        parseHaAspectRatio((card.raw["aspect_ratio"] as? JsonPrimitive)?.contentOrNull) ?: (4f / 3f)
      Box(Modifier.fillMaxWidth().aspectRatio(aspect), contentAlignment = Alignment.Center) {
        val bitmap =
          when {
            video is CameraVideo.Playing -> video.frame
            awaitingVideo -> null
            else -> image
          }
        if (bitmap != null) {
          Image(bitmap, name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
          val warning =
            when {
              video is CameraVideo.Playing -> null
              video == CameraVideo.Failed -> "Couldn't play the live video · trying again"
              // The newest frame didn't come: the one shown is older, and says so.
              failed -> "Couldn't refresh · showing an earlier picture"
              else -> null
            }
          if (warning != null)
            Surface(
              Modifier.align(Alignment.BottomStart).padding(8.dp),
              shape = MaterialTheme.shapes.small,
              color = MaterialTheme.colorScheme.errorContainer,
            ) {
              Text(
                warning,
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
            }
        } else
          Text(
            when {
              awaitingVideo -> "Connecting to the camera…"
              key == null || failed -> "Preview unavailable"
              else -> "Loading preview…"
            },
            style = MaterialTheme.typography.bodyMedium,
          )
      }
      // An entity beside the picture (a door's status) has something to say; a camera's own state
      // ("streaming") hasn't.
      if (
        camera != null &&
          camera != id &&
          entity != null &&
          (card.raw["show_state"] as? JsonPrimitive)?.booleanOrNull != false
      )
        Text(formatState(entity, snapshot), style = MaterialTheme.typography.bodyMedium)
    }
  }
}

internal fun decodeEntityPicture(bytes: ByteArray): ImageBitmap = bytes.decodeToImageBitmap()

/** How often a camera on screen gets a fresh frame. */
internal const val CAMERA_FRAME_MS: Long = 5_000L

/**
 * [snapshot] with each of [cameras] on frame [tick]: a parameter on its picture's path, which Home
 * Assistant ignores, so the picture is fetched afresh. Home Assistant changes a camera's
 * `entity_picture` only when it rotates the token, every five minutes, so without it a camera would
 * show one still that long. Tick 0 is the snapshot's own picture.
 */
internal fun withCameraFrame(snapshot: HaSnapshot, cameras: Set<String>, tick: Long): HaSnapshot {
  if (tick == 0L || cameras.isEmpty()) return snapshot
  var changed = false
  val states =
    snapshot.states.mapValues { (id, entity) ->
      if (id !in cameras) return@mapValues entity
      val picture =
        (entity.attributes["entity_picture"] as? JsonPrimitive)?.contentOrNull
          ?: return@mapValues entity
      // Moved on already, by the chat this card is in.
      if (isCameraFrame(picture)) return@mapValues entity
      changed = true
      val separator = if ('?' in picture) '&' else '?'
      entity.copy(
        attributes =
          JsonObject(
            entity.attributes +
              ("entity_picture" to
                JsonPrimitive("$picture${separator}$CAMERA_FRAME_PARAMETER$tick")),
          ),
      )
    }
  return if (changed) snapshot.copy(states = states) else snapshot
}

private const val CAMERA_FRAME_PARAMETER = "terrazzo_tick="

/** Whether [path] is one frame of a camera ([withCameraFrame]), which is never asked for again. */
internal fun isCameraFrame(path: String): Boolean = CAMERA_FRAME_PARAMETER in path

/** The cameras whose picture [card] draws. */
internal fun cardCameras(card: CardConfig): Set<String> =
  (cardPictureEntityIds(card) +
      listOfNotNull((card.raw["entity"] as? JsonPrimitive)?.contentOrNull))
    .filterTo(mutableSetOf()) { it.startsWith("camera.") }

/** The longest a camera's next frame waits for the one before it. */
private const val CAMERA_FRAME_WAIT_MS = 60_000L

private const val CAMERA_FRAME_POLL_MS = 250L

/**
 * [snapshot] with [cameras] moved on a frame every [CAMERA_FRAME_MS] while shown. A frame still on
 * its way from [cache] is waited for, and shown for as long, before the next is asked for: a camera
 * that takes longer than that to answer would otherwise never have a frame shown.
 */
@Composable
internal fun rememberCameraFrames(
  snapshot: HaSnapshot,
  cameras: Set<String>,
  cache: DashboardLoadCache<EntityPictureKey, ImageBitmap>?,
): HaSnapshot {
  // Each tick is the wall-clock time, the first frame's too: a frame never reuses one an earlier
  // visit to this camera fetched, which the picture cache, outliving the card, would answer with
  // that visit's picture.
  var tick by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
  LaunchedEffect(cameras.isNotEmpty(), cache) {
    if (cameras.isEmpty()) return@LaunchedEffect
    while (true) {
      delay(CAMERA_FRAME_MS)
      val shown = "$CAMERA_FRAME_PARAMETER$tick"
      fun loading() = cache?.isLoading { it.path.endsWith(shown) } == true
      if (loading()) {
        withTimeoutOrNull(CAMERA_FRAME_WAIT_MS) { while (loading()) delay(CAMERA_FRAME_POLL_MS) }
        delay(CAMERA_FRAME_MS)
      }
      tick = Clock.System.now().toEpochMilliseconds()
    }
  }
  return remember(snapshot, cameras, tick) { withCameraFrame(snapshot, cameras, tick) }
}
