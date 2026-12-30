package ee.schimke.terrazzo.video

import android.content.Context
import android.graphics.Bitmap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.ha.client.CameraWebRtc
import ee.schimke.ha.client.WebRtcCandidate
import ee.schimke.ha.client.WebRtcClientConfig
import ee.schimke.ha.client.WebRtcSignal
import ee.schimke.terrazzo.core.di.AppScope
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
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

/** The camera has no WebRTC stream, so trying again won't help. */
class NoWebRtcException(entityId: String) : IOException("$entityId has no WebRTC stream")

/**
 * Plays cameras' WebRTC streams. One per process: the native library, its threads and the GL
 * context the decoder and every view share are made on the first stream, not at app start.
 */
@SingleIn(AppScope::class)
@Inject
class WebRtcPlayer(private val context: Context, private val guard: VideoCrashGuard) {

  private val eglLazy = lazy { EglBase.create() }

  /** The GL context decoded frames live in, which a view drawing them must share. */
  val eglContext: EglBase.Context
    get() = eglLazy.value.eglBaseContext

  private val factory by lazy {
    PeerConnectionFactory.initialize(
      PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
        .createInitializationOptions(),
    )
    PeerConnectionFactory.builder()
      .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglContext))
      .createPeerConnectionFactory()
  }

  /**
   * Plays [entityId]'s stream into [sink], set up through [signals], until cancelled. Throws when
   * the camera has none ([NoWebRtcException]), video is off because it crashed the app
   * ([VideoCrashedException]), or the camera refuses, can't be reached, or the stream is lost.
   * Silent: the sound is asked for, since Nest refuses an offer without it, but never played.
   */
  suspend fun play(signals: CameraWebRtc, entityId: String, sink: VideoSink) {
    val config = signals.clientConfig(entityId) ?: throw NoWebRtcException(entityId)
    withContext(Dispatchers.IO) { guard.whilePlaying { connect(signals, entityId, config, sink) } }
  }

  private suspend fun connect(
    signals: CameraWebRtc,
    entityId: String,
    config: WebRtcClientConfig,
    sink: VideoSink,
  ) {
    val events = ConnectionEvents()
    val factory =
      try {
        factory
      } catch (e: LinkageError) {
        throw IOException("The video library doesn't load", e)
      }
    val connection =
      factory.createPeerConnection(rtcConfiguration(config), events)
        ?: throw IOException("Couldn't make a connection")
    try {
      // Before the offer, so nothing starts the phone's sound.
      connection.setAudioPlayout(false)
      // Audio, then video, then data is the order Nest wants its offer in.
      val receive =
        RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
      connection.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, receive)
      val video = connection.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, receive)
      (video.receiver.track() as VideoTrack).addSink { frame ->
        // On the library's thread, where anything thrown aborts the app.
        try {
          sink.onFrame(frame)
        } catch (e: Throwable) {
          events.lost.complete(IOException("Couldn't show the camera's video", e))
        }
      }
      config.dataChannel?.let { connection.createDataChannel(it, DataChannel.Init()) }
      val offer = connection.offer()
      connection.setLocal(offer)
      negotiate(connection, events, signals, entityId, offer.description)
    } finally {
      withContext(NonCancellable) { connection.dispose() }
    }
  }

  /** Plays [entityId]'s stream only until its first frame, which is returned. Throws as [play]. */
  suspend fun oneFrame(signals: CameraWebRtc, entityId: String): Bitmap = coroutineScope {
    val frame = CompletableDeferred<Bitmap>()
    val playing = launch {
      play(signals, entityId) {
        if (!frame.isCompleted) frame.complete(it.toBitmap(VideoPictures.MAX_DIMENSION_PX))
      }
    }
    frame.await().also { playing.cancel() }
  }

  private suspend fun negotiate(
    connection: PeerConnection,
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
        // Best effort: the camera may be reachable without this one.
        runCatchingIo { signals.addCandidate(entityId, session, candidate) }
      }
    }
    // The camera's candidates that come before its answer, which the connection can't take yet.
    val early = mutableListOf<IceCandidate>()
    var answered = false
    signals.offer(entityId, offer).collect { signal ->
      when (signal) {
        is WebRtcSignal.Session -> sessionId.complete(signal.id)
        is WebRtcSignal.Answer -> {
          connection.setRemote(SessionDescription(SessionDescription.Type.ANSWER, signal.sdp))
          answered = true
          early.forEach(connection::addIceCandidate)
          early.clear()
        }
        is WebRtcSignal.Candidate -> {
          val candidate = signal.candidate.toIce()
          if (answered) connection.addIceCandidate(candidate) else early += candidate
        }
        is WebRtcSignal.Error -> throw CameraVideoException(signal.message.ifBlank { signal.code })
      }
    }
    throw IOException("Home Assistant ended the stream")
  }

  private fun rtcConfiguration(config: WebRtcClientConfig) =
    PeerConnection.RTCConfiguration(
        config.iceServers.map { server ->
          PeerConnection.IceServer.builder(server.urls)
            .apply {
              server.username?.let(::setUsername)
              server.credential?.let(::setPassword)
            }
            .createIceServer()
        },
      )
      .apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
}

/** What the native connection reports, from its own threads. */
private class ConnectionEvents : PeerConnection.Observer {
  val candidates = Channel<WebRtcCandidate>(Channel.UNLIMITED)
  val lost = CompletableDeferred<IOException>()

  override fun onIceCandidate(candidate: IceCandidate) {
    candidates.trySend(
      WebRtcCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex),
    )
  }

  override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
    if (state == PeerConnection.PeerConnectionState.FAILED) {
      lost.complete(CameraVideoException("couldn't connect to the camera"))
    }
  }

  override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit

  override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit

  override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

  override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit

  override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit

  override fun onAddStream(stream: MediaStream) = Unit

  override fun onRemoveStream(stream: MediaStream) = Unit

  override fun onDataChannel(channel: DataChannel) = Unit

  override fun onRenegotiationNeeded() = Unit
}

private fun WebRtcCandidate.toIce() = IceCandidate(sdpMid.orEmpty(), sdpMLineIndex ?: 0, candidate)

private suspend fun runCatchingIo(block: suspend () -> Unit) {
  try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {}
}

private suspend fun PeerConnection.offer(): SessionDescription =
  suspendCancellableCoroutine { continuation ->
    createOffer(
      object : SdpResult() {
        override fun onCreateSuccess(description: SessionDescription) =
          continuation.resume(description)

        override fun onFailure(error: String?) =
          continuation.resumeWithException(IOException("No offer: $error"))
      },
      MediaConstraints(),
    )
  }

private suspend fun PeerConnection.setLocal(description: SessionDescription): Unit =
  suspendCancellableCoroutine { continuation ->
    setLocalDescription(
      object : SdpResult() {
        override fun onSetSuccess() = continuation.resume(Unit)

        override fun onFailure(error: String?) =
          continuation.resumeWithException(IOException("Offer refused: $error"))
      },
      description,
    )
  }

private suspend fun PeerConnection.setRemote(description: SessionDescription): Unit =
  suspendCancellableCoroutine { continuation ->
    setRemoteDescription(
      object : SdpResult() {
        override fun onSetSuccess() = continuation.resume(Unit)

        override fun onFailure(error: String?) =
          continuation.resumeWithException(IOException("Answer refused: $error"))
      },
      description,
    )
  }

private abstract class SdpResult : SdpObserver {
  abstract fun onFailure(error: String?)

  override fun onCreateSuccess(description: SessionDescription) = Unit

  override fun onSetSuccess() = Unit

  override fun onCreateFailure(error: String?) = onFailure(error)

  override fun onSetFailure(error: String?) = onFailure(error)
}
