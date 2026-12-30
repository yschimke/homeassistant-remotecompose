package ee.schimke.terrazzo.video

import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import ee.schimke.ha.client.CameraWebRtc
import ee.schimke.ha.client.WebRtcCandidate
import ee.schimke.ha.client.WebRtcClientConfig
import ee.schimke.ha.client.WebRtcSignal
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.VideoFrame

/** The native library plays a stream sent by a second connection on this device, as a camera. */
@RunWith(AndroidJUnit4::class)
class WebRtcPlayerTest {
  @Test
  fun aCamerasVideoBecomesItsPicture() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val player = WebRtcPlayer(context, VideoCrashGuard(context))
    val camera = FakeCamera(context)
    val pictures = VideoPictures()
    val playing = launch { player.play(camera, "camera.door", pictures.sink("camera.door")) }
    withTimeout(30.seconds) { while (pictures.get("camera.door") == null) delay(100.milliseconds) }
    val picture = pictures.get("camera.door")!!
    // Nest's requirements of an offer: sound, then picture, then the data channel it named.
    assertEquals(
      listOf("audio", "video", "application"),
      Regex("(?m)^m=(\\w+)").findAll(camera.offer.await()).map { it.groupValues[1] }.toList(),
    )
    assertEquals(320, picture.width)
    assertEquals(240, picture.height)
    val pixel = picture.getPixel(160, 120)
    assertTrue("red, was ${Integer.toHexString(pixel)}", Color.red(pixel) > 200)
    assertTrue("red, was ${Integer.toHexString(pixel)}", Color.green(pixel) < 60)
    playing.cancel()
    playing.join()
  }

  @Test
  fun oneFrameIsTakenThenTheCameraIsLeft() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val frame =
      withTimeout(30.seconds) {
        WebRtcPlayer(context, VideoCrashGuard(context)).oneFrame(FakeCamera(context), "camera.door")
      }
    assertEquals(320, frame.width)
    assertTrue(Color.red(frame.getPixel(160, 120)) > 200)
  }

  /** Home Assistant and the camera behind it, sending a plain red picture. */
  private class FakeCamera(context: android.content.Context) : CameraWebRtc {
    val offer = CompletableDeferred<String>()
    private val theirs = Channel<IceCandidate>(Channel.UNLIMITED)
    private val factory by lazy {
      PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions(),
      )
      PeerConnectionFactory.builder()
        .setVideoEncoderFactory(SoftwareVideoEncoderFactory())
        .createPeerConnectionFactory()
    }

    override suspend fun clientConfig(entityId: String) =
      WebRtcClientConfig(dataChannel = "dataSendChannel")

    override suspend fun addCandidate(
      entityId: String,
      sessionId: String,
      candidate: WebRtcCandidate,
    ) {
      theirs.send(
        IceCandidate(candidate.sdpMid, candidate.sdpMLineIndex ?: 0, candidate.candidate),
      )
    }

    override fun offer(entityId: String, sdp: String): Flow<WebRtcSignal> = channelFlow {
      offer.complete(sdp)
      send(WebRtcSignal.Session("s1"))
      val connection =
        factory.createPeerConnection(
          PeerConnection.RTCConfiguration(emptyList()),
          object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
              trySend(
                WebRtcSignal.Candidate(
                  WebRtcCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex),
                ),
              )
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
          },
        )!!
      val source = factory.createVideoSource(false)
      try {
        connection.addTrack(factory.createVideoTrack("video", source))
        connection.set(SessionDescription(SessionDescription.Type.OFFER, sdp), local = false)
        val answer = CompletableDeferred<SessionDescription>()
        connection.createAnswer(Sdp(created = answer::complete), MediaConstraints())
        connection.set(answer.await(), local = true)
        send(WebRtcSignal.Answer(answer.await().description))
        launch { for (candidate in theirs) connection.addIceCandidate(candidate) }
        while (isActive) {
          val frame = VideoFrame(red(), 0, System.nanoTime())
          source.capturerObserver.onFrameCaptured(frame)
          frame.release()
          delay(50.milliseconds)
        }
      } finally {
        connection.dispose()
        source.dispose()
      }
    }

    private fun red(): JavaI420Buffer =
      JavaI420Buffer.allocate(320, 240).apply {
        fill(dataY, 81)
        fill(dataU, 90)
        fill(dataV, 240)
      }

    private fun fill(plane: java.nio.ByteBuffer, value: Int) {
      for (i in 0 until plane.capacity()) plane.put(i, value.toByte())
    }

    private suspend fun PeerConnection.set(description: SessionDescription, local: Boolean) {
      val set = CompletableDeferred<Unit>()
      val observer = Sdp(set = { set.complete(Unit) })
      if (local) setLocalDescription(observer, description)
      else setRemoteDescription(observer, description)
      set.await()
    }
  }

  private class Sdp(
    private val created: (SessionDescription) -> Unit = {},
    private val set: () -> Unit = {},
  ) : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) = created(description)

    override fun onSetSuccess() = set()

    override fun onCreateFailure(error: String?) = error("No answer: $error")

    override fun onSetFailure(error: String?) = error("Refused: $error")
  }
}
