package ee.schimke.terrazzo.video

import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/** How a camera's video is doing. */
sealed interface VideoStatus {
  data object Connecting : VideoStatus

  /** Frames are arriving, [width] by [height] as they are seen (after rotation). */
  data class Playing(val width: Int, val height: Int) : VideoStatus

  /** It couldn't be reached or was lost; it is tried again after a while. */
  data object Failed : VideoStatus

  /** The camera has no WebRTC stream. */
  data object Unsupported : VideoStatus

  /** Live video crashed the app earlier ([VideoCrashGuard]); it waits to be allowed again. */
  data object Crashed : VideoStatus
}

/**
 * One session's live camera videos. A camera has one connection however many places show it (its
 * dashboard card and the sheet opened from it), up while any of them follows its [LiveVideo.status]
 * and for [LINGER] after, so a card scrolled off and back, or a sheet opening over it, doesn't
 * start the camera again.
 *
 * [connect] plays a camera into a sink until cancelled, and throws when it can't
 * ([NoWebRtcException] when it never will, [VideoCrashedException] when it mustn't until
 * [awaitAllowed] returns).
 */
class LiveVideos(
  private val scope: CoroutineScope,
  private val awaitAllowed: suspend () -> Unit = { awaitCancellation() },
  private val connect: suspend (entityId: String, sink: VideoSink) -> Unit,
) {
  private val videos = mutableMapOf<String, LiveVideo>()
  private val _playing = MutableStateFlow<Set<String>>(emptySet())

  /** The cameras whose video is arriving now. */
  val playing: StateFlow<Set<String>> = _playing.asStateFlow()

  private val _problems = MutableStateFlow<Map<String, VideoStatus>>(emptyMap())

  /**
   * The cameras asked for whose video should play and doesn't: [VideoStatus.Failed], also while it
   * is tried again, or [VideoStatus.Crashed].
   */
  val problems: StateFlow<Map<String, VideoStatus>> = _problems.asStateFlow()

  fun video(entityId: String): LiveVideo =
    synchronized(videos) {
      videos.getOrPut(entityId) {
        LiveVideo(
          scope,
          connect = { sink -> connect(entityId, sink) },
          awaitAllowed = awaitAllowed,
          onStatus = { status -> onStatus(entityId, status) },
        )
      }
    }

  /** [status] is null once nothing follows the video. */
  private fun onStatus(entityId: String, status: VideoStatus?) {
    _playing.update { if (status is VideoStatus.Playing) it + entityId else it - entityId }
    when (status) {
      VideoStatus.Failed,
      VideoStatus.Crashed -> _problems.update { it + (entityId to status) }
      // A retry after a failure: still a problem until it plays.
      VideoStatus.Connecting -> Unit
      is VideoStatus.Playing,
      VideoStatus.Unsupported,
      null -> _problems.update { it - entityId }
    }
  }

  companion object {
    /** How long a connection stays up with nothing showing it. */
    val LINGER: Duration = 5.seconds

    /** How long a camera has to show its first frame. */
    val FIRST_FRAME_TIMEOUT: Duration = 20.seconds

    /** How long after a failure the camera is tried again. */
    val RETRY: Duration = 30.seconds
  }
}

/** One camera's video: connected while [status] is collected, its frames going to each sink. */
class LiveVideo
internal constructor(
  scope: CoroutineScope,
  private val connect: suspend (VideoSink) -> Unit,
  private val awaitAllowed: suspend () -> Unit,
  private val onStatus: (VideoStatus?) -> Unit,
) {
  private val sinks = CopyOnWriteArraySet<VideoSink>()

  val status: Flow<VideoStatus> = channelFlow {
    playUntilUnsupported()
  }
    .conflate()
    .distinctUntilChanged()
    .onEach { onStatus(it) }
    .onCompletion { onStatus(null) }
  // A follower arriving after a stop starts from Connecting, not the last run's status.
  .shareIn(
      scope,
      SharingStarted.WhileSubscribed(
        stopTimeoutMillis = LiveVideos.LINGER.inWholeMilliseconds,
        replayExpirationMillis = 0,
      ),
      replay = 1,
    )

  fun addSink(sink: VideoSink) {
    sinks.add(sink)
  }

  fun removeSink(sink: VideoSink) {
    sinks.remove(sink)
  }

  private suspend fun ProducerScope<VideoStatus>.playUntilUnsupported() {
    while (true) {
      send(VideoStatus.Connecting)
      try {
        playOnce()
        send(VideoStatus.Failed)
      } catch (_: NoWebRtcException) {
        send(VideoStatus.Unsupported)
        return
      } catch (_: VideoCrashedException) {
        send(VideoStatus.Crashed)
        awaitAllowed()
        continue
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        send(VideoStatus.Failed)
      }
      delay(LiveVideos.RETRY)
    }
  }

  private suspend fun ProducerScope<VideoStatus>.playOnce() {
    val statuses = this
    coroutineScope {
      val firstFrame = CompletableDeferred<Unit>()
      val deadline = launch {
        withTimeoutOrNull(LiveVideos.FIRST_FRAME_TIMEOUT) { firstFrame.await() }
          ?: throw IOException("No video from the camera")
      }
      connect { frame ->
        firstFrame.complete(Unit)
        // Called for every frame; only a change of size gets past distinctUntilChanged.
        statuses.trySend(frame.playing())
        sinks.forEach { it.onFrame(frame) }
      }
      deadline.cancel()
    }
  }
}

private fun VideoFrame.playing() = VideoStatus.Playing(rotatedWidth, rotatedHeight)
