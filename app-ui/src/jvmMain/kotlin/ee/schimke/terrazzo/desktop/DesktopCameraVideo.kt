package ee.schimke.terrazzo.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import dev.onvoid.webrtc.CreateSessionDescriptionObserver
import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCConfiguration
import dev.onvoid.webrtc.RTCDataChannelInit
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCIceServer
import dev.onvoid.webrtc.RTCOfferOptions
import dev.onvoid.webrtc.RTCPeerConnection
import dev.onvoid.webrtc.RTCPeerConnectionState
import dev.onvoid.webrtc.RTCRtpTransceiverDirection
import dev.onvoid.webrtc.RTCRtpTransceiverInit
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.SetSessionDescriptionObserver
import dev.onvoid.webrtc.media.FourCC
import dev.onvoid.webrtc.media.MediaType
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import dev.onvoid.webrtc.media.video.VideoBufferConverter
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.VideoTrackSink
import ee.schimke.ha.client.CameraWebRtc
import ee.schimke.ha.client.WebRtcCandidate
import ee.schimke.ha.client.WebRtcClientConfig
import ee.schimke.ha.client.WebRtcSignal
import ee.schimke.terrazzo.shared.CameraVideoPlayer
import ee.schimke.terrazzo.shared.NoCameraVideoException
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/**
 * Plays cameras' WebRTC video in the desktop app, as the phone app's `WebRtcPlayer` does. The
 * native library and its threads are loaded on the first video, not at app start.
 */
internal object DesktopCameraVideo : CameraVideoPlayer {
  // Headless: the sound is never played, and no speaker or microphone is opened.
  private val factory by lazy { PeerConnectionFactory(HeadlessAudioDeviceModule()) }

  override suspend fun play(
    signals: CameraWebRtc,
    entityId: String,
    onFrame: (ImageBitmap) -> Unit,
  ) {
    val config =
      signals.clientConfig(entityId)
        ?: throw NoCameraVideoException("$entityId has no WebRTC stream")
    withContext(Dispatchers.IO) {
      val events = ConnectionEvents()
      val connection = connections(entityId).createPeerConnection(rtcConfiguration(config), events)
      val sink = PictureSink(onFrame)
      var track: VideoTrack? = null
      try {
        // Audio, then video, then data is the order Nest wants its offer in, and it refuses one
        // without audio.
        val receive =
          RTCRtpTransceiverInit().apply { direction = RTCRtpTransceiverDirection.RECV_ONLY }
        connection.addTransceiver(MediaType.AUDIO, receive)
        track = connection.addTransceiver(MediaType.VIDEO, receive).receiver.track as VideoTrack
        track.addSink(sink)
        config.dataChannel?.let { connection.createDataChannel(it, RTCDataChannelInit()) }
        val offer = connection.offer()
        connection.setLocal(offer)
        negotiate(connection, events, signals, entityId, offer.sdp)
      } finally {
        withContext(NonCancellable) {
          track?.removeSink(sink)
          connection.close()
        }
      }
    }
  }

  /** The native library, which a system can lack a part of: then no camera plays here. */
  private fun connections(entityId: String): PeerConnectionFactory =
    try {
      factory
    } catch (e: LinkageError) {
      println("Terrazzo: this computer can't play live cameras · $e")
      throw NoCameraVideoException("Can't play $entityId here", e)
    }

  private suspend fun negotiate(
    connection: RTCPeerConnection,
    events: ConnectionEvents,
    signals: CameraWebRtc,
    entityId: String,
    offer: String,
  ): Unit = coroutineScope {
    val sessionId = CompletableDeferred<String>()
    launch { throw events.lost.await() }
    launch {
      // Those found before Home Assistant names the session wait for it.
      val session = sessionId.await()
      for (candidate in events.candidates) {
        try {
          signals.addCandidate(entityId, session, candidate)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // Best effort: the camera may be reachable without this one.
        }
      }
    }
    // The camera's candidates that come before its answer, which the connection can't take yet.
    val early = mutableListOf<RTCIceCandidate>()
    var answered = false
    signals.offer(entityId, offer).collect { signal ->
      when (signal) {
        is WebRtcSignal.Session -> sessionId.complete(signal.id)
        is WebRtcSignal.Answer -> {
          connection.setRemote(RTCSessionDescription(RTCSdpType.ANSWER, signal.sdp))
          answered = true
          early.forEach(connection::addIceCandidate)
          early.clear()
        }
        is WebRtcSignal.Candidate -> {
          val candidate =
            signal.candidate.run {
              RTCIceCandidate(sdpMid.orEmpty(), sdpMLineIndex ?: 0, candidate)
            }
          if (answered) connection.addIceCandidate(candidate) else early += candidate
        }
        is WebRtcSignal.Error -> throw IOException("${signal.code}: ${signal.message}")
      }
    }
    throw IOException("Home Assistant ended the stream")
  }

  private fun rtcConfiguration(config: WebRtcClientConfig) =
    RTCConfiguration().apply {
      iceServers =
        config.iceServers.map { server ->
          RTCIceServer().apply {
            urls = server.urls
            username = server.username
            password = server.credential
          }
        }
    }
}

/** What the native connection reports, from its own threads. */
private class ConnectionEvents : PeerConnectionObserver {
  val candidates = Channel<WebRtcCandidate>(Channel.UNLIMITED)
  val lost = CompletableDeferred<IOException>()

  override fun onIceCandidate(candidate: RTCIceCandidate) {
    candidates.trySend(WebRtcCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex))
  }

  override fun onConnectionChange(state: RTCPeerConnectionState) {
    if (state == RTCPeerConnectionState.FAILED) {
      lost.complete(IOException("The connection to the camera failed"))
    }
  }
}

/** Hands the video's frames on as pictures, on the decoder's thread. */
private class PictureSink(private val onFrame: (ImageBitmap) -> Unit) : VideoTrackSink {
  private var lastNs: Long? = null

  override fun onVideoFrame(frame: VideoFrame) {
    try {
      val now = System.nanoTime()
      // Most cameras send 30 frames a second, each a picture of its own to copy and upload.
      if (lastNs?.let { now - it < MIN_INTERVAL_NS } == true) return
      lastNs = now
      onFrame(frame.toImageBitmap())
    } finally {
      frame.release()
    }
  }

  private companion object {
    /** Every other frame of a 30-a-second video, with room for jitter. */
    const val MIN_INTERVAL_NS = 50_000_000L
  }
}

/** The largest side a picture is kept at: a wide card on a dense screen. */
private const val MAX_DIMENSION_PX = 1_280

/** The frame as a picture, upright and no larger than [MAX_DIMENSION_PX] a side. */
internal fun VideoFrame.toImageBitmap(): ImageBitmap {
  val scale = minOf(1f, MAX_DIMENSION_PX.toFloat() / maxOf(buffer.width, buffer.height))
  // Even sides, which I420's half-size colour planes need.
  val width = (buffer.width * scale).toInt().coerceAtLeast(2) and 1.inv()
  val height = (buffer.height * scale).toInt().coerceAtLeast(2) and 1.inv()
  val pixels = ByteArray(width * height * 4)
  val scaled = buffer.cropAndScale(0, 0, buffer.width, buffer.height, width, height)
  try {
    // libyuv names a pixel by its little-endian word: its ARGB is Skia's BGRA bytes.
    VideoBufferConverter.convertFromI420(scaled, pixels, FourCC.ARGB)
  } finally {
    scaled.release()
  }
  val turned = rotation == 90 || rotation == 270
  val upright = if (rotation == 0) pixels else rotated(pixels, width, height, rotation)
  val info =
    ImageInfo(
      if (turned) height else width,
      if (turned) width else height,
      ColorType.BGRA_8888,
      ColorAlphaType.OPAQUE,
    )
  return Bitmap()
    .apply {
      installPixels(info, upright, info.minRowBytes)
      setImmutable()
    }
    .asComposeImageBitmap()
}

/** [pixels], 4 bytes each, turned [degrees] (90, 180 or 270) clockwise. */
internal fun rotated(pixels: ByteArray, width: Int, height: Int, degrees: Int): ByteArray {
  val turned = ByteArray(pixels.size)
  val rowPixels = if (degrees == 180) width else height
  for (y in 0 until height) for (x in 0 until width) {
    val (toX, toY) =
      when (degrees) {
        90 -> height - 1 - y to x
        180 -> width - 1 - x to height - 1 - y
        else -> y to width - 1 - x
      }
    pixels.copyInto(
      turned,
      (toY * rowPixels + toX) * 4,
      (y * width + x) * 4,
      (y * width + x) * 4 + 4,
    )
  }
  return turned
}

private suspend fun RTCPeerConnection.offer(): RTCSessionDescription =
  suspendCancellableCoroutine { continuation ->
    createOffer(
      RTCOfferOptions(),
      object : CreateSessionDescriptionObserver {
        override fun onSuccess(description: RTCSessionDescription) =
          continuation.resume(description)

        override fun onFailure(error: String?) =
          continuation.resumeWithException(IOException("No offer: $error"))
      },
    )
  }

private suspend fun RTCPeerConnection.setLocal(description: RTCSessionDescription) =
  set("Offer refused") { setLocalDescription(description, it) }

private suspend fun RTCPeerConnection.setRemote(description: RTCSessionDescription) =
  set("Answer refused") { setRemoteDescription(description, it) }

private suspend fun set(refusal: String, start: (SetSessionDescriptionObserver) -> Unit): Unit =
  suspendCancellableCoroutine { continuation ->
    start(
      object : SetSessionDescriptionObserver {
        override fun onSuccess() = continuation.resume(Unit)

        override fun onFailure(error: String?) =
          continuation.resumeWithException(IOException("$refusal: $error"))
      },
    )
  }
