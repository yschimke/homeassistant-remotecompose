package ee.schimke.terrazzo.video

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.LocalHaImageStack
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.dashboard.cameraEntities
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/**
 * The session's live camera videos; null where there is no live Home Assistant (demo, previews).
 */
val LocalLiveVideos = staticCompositionLocalOf<LiveVideos?> { null }

/** Gives [content] the [session]'s [LocalLiveVideos], stopped when it leaves. */
@Composable
fun ProvideLiveVideos(session: HaSession, content: @Composable () -> Unit) {
  val player = LocalTerrazzoGraph.current.webRtcPlayer
  val scope = rememberCoroutineScope()
  val videos =
    remember(session, player) {
      session.cameraWebRtc?.let { signals ->
        LiveVideos(scope) { entityId, sink -> player.play(signals, entityId, sink) }
      }
    }
  CompositionLocalProvider(LocalLiveVideos provides videos, content = content)
}

/**
 * Plays each of [cameras]' video while this is on screen and resumed, into the pictures the image
 * stack serves: how a dashboard card shows a WebRTC camera. Nothing for a camera without one.
 */
@Composable
internal fun PlayIntoPictures(cameras: Set<String>) {
  val videos = LocalLiveVideos.current ?: return
  val pictures = LocalHaImageStack.current?.videoPictures ?: return
  if (cameras.isEmpty()) return
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(videos, pictures, cameras, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      for (camera in cameras) launch { videos.video(camera).playInto(pictures.sink(camera)) }
    }
  }
}

/** The cameras whose video is playing into this screen now. */
@Composable
internal fun playingCameras(): Set<String> {
  val videos = LocalLiveVideos.current ?: return emptySet()
  return videos.playing.collectAsStateWithLifecycle().value
}

private suspend fun LiveVideo.playInto(sink: VideoSink) {
  addSink(sink)
  try {
    status.collect {}
  } finally {
    removeSink(sink)
  }
}

/**
 * The cameras [card] asks to show live: those of each picture card in it with Lovelace's
 * `camera_view: live`. The default, `auto`, is a still that refreshes, as on the web.
 */
internal fun liveViewCameras(card: CardConfig): Set<String> {
  val cameras = mutableSetOf<String>()
  fun visit(element: JsonElement) {
    when (element) {
      is JsonObject -> {
        liveCameraOf(element)?.let(cameras::add)
        element.values.forEach(::visit)
      }
      is JsonArray -> element.forEach(::visit)
      else -> Unit
    }
  }
  visit(card.raw)
  // Only what the card is known to draw.
  return cameras intersect cameraEntities(card)
}

/** The camera the one card config [card] asks to show live, not those of cards inside it. */
internal fun liveCameraOf(card: JsonObject): String? {
  if (card.text("camera_view") != "live") return null
  // As Lovelace picks it: the camera named for the picture, else the card's own entity.
  return (card.text("camera_image") ?: card.text("entity"))?.takeIf { it.startsWith("camera.") }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** Draws [video]'s frames at their own rate, cropped to fill. It doesn't start the video. */
@Composable
internal fun LiveVideoView(video: LiveVideo, eglContext: EglBase.Context, modifier: Modifier) {
  AndroidView(
    factory = { VideoTextureView(it, eglContext) },
    modifier = modifier,
    onRelease = VideoTextureView::release,
  ) { view ->
    view.show(video)
  }
}

/**
 * A [TextureView] rather than WebRTC's own SurfaceView, which draws in its own window and so
 * ignores a sheet's rounded corners and lags its drag.
 */
private class VideoTextureView(context: Context, eglContext: EglBase.Context) :
  TextureView(context), TextureView.SurfaceTextureListener, VideoSink {
  private val renderer = EglRenderer("LiveVideo")
  private var video: LiveVideo? = null

  init {
    renderer.init(eglContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
    surfaceTextureListener = this
    isOpaque = false
  }

  fun show(video: LiveVideo) {
    if (this.video === video) return
    this.video?.removeSink(this)
    this.video = video
    video.addSink(this)
  }

  fun release() {
    video?.removeSink(this)
    video = null
    renderer.release()
  }

  override fun onFrame(frame: VideoFrame) = renderer.onFrame(frame)

  override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
    renderer.createEglSurface(surface)
    renderer.setLayoutAspectRatio(width.toFloat() / height)
  }

  override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
    renderer.setLayoutAspectRatio(width.toFloat() / height)
  }

  override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
    // The render thread must let go of the surface before it is destroyed.
    val released = CountDownLatch(1)
    renderer.releaseEglSurface(released::countDown)
    released.await()
    return true
  }

  override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
}
