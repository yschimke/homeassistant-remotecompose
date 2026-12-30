package ee.schimke.terrazzo.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ee.schimke.ha.client.CameraWebRtc
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Plays cameras' WebRTC video: what a host that can gives [TerrazzoMultiplatformApp]. */
interface CameraVideoPlayer {
  /**
   * Plays [entityId]'s video, set up through [signals], handing each picture to [onFrame] (on any
   * thread) until cancelled. Throws [NoCameraVideoException] when the camera has none, and anything
   * else when it can't be reached or is lost.
   */
  suspend fun play(signals: CameraWebRtc, entityId: String, onFrame: (ImageBitmap) -> Unit)
}

/** There is no video to play, so trying again won't help. */
class NoCameraVideoException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** How a camera's video is doing. */
internal sealed interface CameraVideo {
  data object Connecting : CameraVideo

  /** [frame] is the video's latest picture. */
  class Playing(val frame: ImageBitmap) : CameraVideo

  /** It couldn't be reached or was lost; it is tried again after a while. */
  data object Failed : CameraVideo

  /** The camera has no WebRTC video: its stills are all there is. */
  data object Unsupported : CameraVideo
}

/** The connection's live camera videos; null where the host can't play them. */
internal val LocalCameraVideos = staticCompositionLocalOf<CameraVideos?> { null }

/**
 * One connection's live camera videos. A camera is connected to once however many cards show it,
 * while any of them follows [video] and for [LINGER] after, so a card scrolled off and back doesn't
 * start the camera again. For the UI thread only.
 */
internal class CameraVideos(
  private val scope: CoroutineScope,
  /** Whether Home Assistant is there to set a video up. */
  private val connected: Flow<Boolean> = MutableStateFlow(true),
  private val connect: suspend (entityId: String, onFrame: (ImageBitmap) -> Unit) -> Unit,
) {
  private val videos = mutableMapOf<String, Flow<CameraVideo>>()
  private val frames = mutableMapOf<String, ImageBitmap>()

  /** [entityId]'s video, connected while collected. */
  fun video(entityId: String): Flow<CameraVideo> =
    videos.getOrPut(entityId) {
      channelFlow { playUntilUnsupported(entityId) }
        .conflate()
        .onEach {
          if (it is CameraVideo.Playing) frames[entityId] = it.frame else frames.remove(entityId)
        }
        .onCompletion { frames.remove(entityId) }
        // A follower arriving after a stop starts from Connecting, not the last run's picture.
        .shareIn(
          scope,
          SharingStarted.WhileSubscribed(
            stopTimeoutMillis = LINGER.inWholeMilliseconds,
            replayExpirationMillis = 0,
          ),
          replay = 1,
        )
    }

  /** The latest picture of [entityId]'s video, if it is playing. */
  fun frame(entityId: String): ImageBitmap? = frames[entityId]

  private suspend fun ProducerScope<CameraVideo>.playUntilUnsupported(entityId: String) {
    val retry = VideoRetry(connected)
    while (true) {
      send(CameraVideo.Connecting)
      retry.awaitConnection()
      val firstFrame = CompletableDeferred<Unit>()
      try {
        playOnce(entityId, firstFrame)
      } catch (e: CancellationException) {
        throw e
      } catch (e: NoCameraVideoException) {
        send(CameraVideo.Unsupported)
        return
      } catch (e: Exception) {
        println("Terrazzo: couldn't play $entityId's video · $e")
      }
      send(CameraVideo.Failed)
      retry.awaitNext(played = firstFrame.isCompleted)
    }
  }

  private suspend fun ProducerScope<CameraVideo>.playOnce(
    entityId: String,
    firstFrame: CompletableDeferred<Unit>,
  ) {
    val states = this
    coroutineScope {
      val deadline = launch {
        withTimeoutOrNull(FIRST_FRAME_TIMEOUT) { firstFrame.await() }
          ?: error("No video from the camera")
      }
      connect(entityId) { frame ->
        firstFrame.complete(Unit)
        states.trySend(CameraVideo.Playing(frame))
      }
      deadline.cancel()
    }
  }

  companion object {
    /** How long a connection stays up with nothing showing it. */
    val LINGER: Duration = 5.seconds

    /** How long a camera has to show its first picture. */
    val FIRST_FRAME_TIMEOUT: Duration = 20.seconds
  }
}

/**
 * [camera]'s video, played while this is on screen and its window isn't minimized. Null without a
 * camera, or where the host plays none.
 */
@Composable
internal fun rememberCameraVideo(camera: String?): CameraVideo? {
  val videos = LocalCameraVideos.current
  if (camera == null || videos == null) return null
  var video by remember(videos, camera) { mutableStateOf<CameraVideo>(CameraVideo.Connecting) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(videos, camera, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      videos.video(camera).collect { video = it }
    }
  }
  return video
}

/** Plays each of [cameras]' video while on screen, for [pictureOr] to take pictures from. */
@Composable
internal fun PlayCameraVideos(cameras: Set<String>) {
  val videos = LocalCameraVideos.current ?: return
  if (cameras.isEmpty()) return
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(videos, cameras, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      for (camera in cameras) launch { videos.video(camera).collect {} }
    }
  }
}

/** The picture [key] names: from its camera's video while that plays, else [load]ed. */
internal suspend fun CameraVideos?.pictureOr(
  key: EntityPictureKey,
  load: suspend () -> ImageBitmap,
): ImageBitmap = cameraOfPicture(key.path)?.let { this?.frame(it) } ?: load()

/** The camera whose still [path] is (`/api/camera_proxy/camera.door?…`), else null. */
internal fun cameraOfPicture(path: String): String? {
  val prefix = "/api/camera_proxy/"
  if (!path.startsWith(prefix)) return null
  return path.removePrefix(prefix).substringBefore('?').takeIf { it.isNotEmpty() && '/' !in it }
}
