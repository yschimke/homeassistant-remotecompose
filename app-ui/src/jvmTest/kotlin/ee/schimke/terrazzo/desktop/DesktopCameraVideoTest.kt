package ee.schimke.terrazzo.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import dev.onvoid.webrtc.CreateSessionDescriptionObserver
import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCAnswerOptions
import dev.onvoid.webrtc.RTCConfiguration
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.SetSessionDescriptionObserver
import dev.onvoid.webrtc.media.MediaType
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import dev.onvoid.webrtc.media.video.CustomVideoSource
import dev.onvoid.webrtc.media.video.NativeI420Buffer
import dev.onvoid.webrtc.media.video.VideoFrame
import ee.schimke.ha.client.CameraWebRtc
import ee.schimke.ha.client.WebRtcCandidate
import ee.schimke.ha.client.WebRtcClientConfig
import ee.schimke.ha.client.WebRtcSignal
import ee.schimke.terrazzo.shared.NoCameraVideoException
import java.nio.ByteBuffer
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** The native library plays a stream a second connection on this computer sends, as a camera. */
val DesktopCameraVideoTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    test("a camera's H.264 video becomes pictures") {
      val camera = FakeCamera()
      val picture = CompletableDeferred<ImageBitmap>()
      val playing = launch { DesktopCameraVideo.play(camera, "camera.door", picture::complete) }
      val pixels = withTimeout(30.seconds) { picture.await() }.toPixelMap()
      playing.cancel()
      playing.join()
      // Nest's requirements of an offer: sound, then picture, then the data channel it named.
      assertEquals(
        listOf("audio", "video", "application"),
        Regex("(?m)^m=(\\w+)").findAll(camera.offer.await()).map { it.groupValues[1] }.toList(),
      )
      // The only codec Nest sends.
      assertTrue("H264/90000" in camera.answer.await())
      assertTrue("VP8/90000" !in camera.answer.await())
      assertEquals(320 to 240, pixels.width to pixels.height)
      val red = pixels[160, 120]
      assertTrue(red.red > 0.8f && red.green < 0.25f && red.blue < 0.25f, "red, was $red")
      withTimeout(5.seconds) { camera.stopped.await() }
    }

    test("a camera without WebRTC has no video") {
      val camera =
        object : CameraWebRtc {
          override suspend fun clientConfig(entityId: String) = null

          override fun offer(entityId: String, sdp: String) = emptyFlow<WebRtcSignal>()

          override suspend fun addCandidate(
            entityId: String,
            sessionId: String,
            candidate: WebRtcCandidate,
          ) = Unit
        }
      assertFailsWith<NoCameraVideoException> { DesktopCameraVideo.play(camera, "camera.yard") {} }
    }

    // A 2 x 1 picture, its left pixel 1 and its right 2.
    for ((degrees, expected) in
      mapOf(90 to listOf(1, 2), 180 to listOf(2, 1), 270 to listOf(2, 1))) test(
      "a picture turns upright from $degrees degrees",
    ) {
      fun bytes(pixels: List<Int>) = pixels.flatMap { p -> List(4) { p.toByte() } }.toByteArray()
      assertContentEquals(bytes(expected), rotated(bytes(listOf(1, 2)), 2, 1, degrees))
    }

    test("a tall frame is kept within the largest side") {
      val buffer = NativeI420Buffer.allocate(1080, 1920)
      val picture = VideoFrame(buffer, 0, 0).toImageBitmap()
      buffer.release()
      assertEquals(720 to 1280, picture.width to picture.height)
    }
  }

/** Home Assistant and the camera behind it, sending a plain red picture as H.264. */
private class FakeCamera : CameraWebRtc {
  val offer = CompletableDeferred<String>()
  val answer = CompletableDeferred<String>()
  val stopped = CompletableDeferred<Unit>()
  private val theirs = Channel<RTCIceCandidate>(Channel.UNLIMITED)

  override suspend fun clientConfig(entityId: String) =
    WebRtcClientConfig(dataChannel = "dataSendChannel")

  override suspend fun addCandidate(
    entityId: String,
    sessionId: String,
    candidate: WebRtcCandidate,
  ) {
    theirs.send(
      RTCIceCandidate(
        candidate.sdpMid.orEmpty(),
        candidate.sdpMLineIndex ?: 0,
        candidate.candidate,
      ),
    )
  }

  override fun offer(entityId: String, sdp: String): Flow<WebRtcSignal> = channelFlow {
    offer.complete(sdp)
    send(WebRtcSignal.Session("s1"))
    val factory = PeerConnectionFactory(HeadlessAudioDeviceModule())
    val source = CustomVideoSource()
    val connection =
      factory.createPeerConnection(
        RTCConfiguration(),
        object : PeerConnectionObserver {
          override fun onIceCandidate(candidate: RTCIceCandidate) {
            trySend(
              WebRtcSignal.Candidate(
                WebRtcCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex),
              ),
            )
          }
        },
      )
    try {
      connection.addTrack(factory.createVideoTrack("video", source), listOf("camera"))
      described {
        connection.setRemoteDescription(RTCSessionDescription(RTCSdpType.OFFER, sdp), it)
      }
      connection.transceivers
        .single { it.sender.track != null }
        .setCodecPreferences(
          factory.getRtpSenderCapabilities(MediaType.VIDEO).codecs.filter { it.name == "H264" },
        )
      val created = CompletableDeferred<RTCSessionDescription>()
      connection.createAnswer(
        RTCAnswerOptions(),
        object : CreateSessionDescriptionObserver {
          override fun onSuccess(description: RTCSessionDescription) {
            created.complete(description)
          }

          override fun onFailure(error: String?) {
            created.completeExceptionally(IllegalStateException("No answer: $error"))
          }
        },
      )
      described { connection.setLocalDescription(created.await(), it) }
      answer.complete(created.await().sdp)
      send(WebRtcSignal.Answer(created.await().sdp))
      launch { for (candidate in theirs) connection.addIceCandidate(candidate) }
      while (isActive) {
        val frame = VideoFrame(red(), System.nanoTime())
        source.pushFrame(frame)
        frame.release()
        delay(50.milliseconds)
      }
    } finally {
      connection.close()
      source.dispose()
      stopped.complete(Unit)
    }
  }

  private fun red(): NativeI420Buffer =
    NativeI420Buffer.allocate(320, 240).apply {
      fill(dataY, 81)
      fill(dataU, 90)
      fill(dataV, 240)
    }

  private fun fill(plane: ByteBuffer, value: Int) {
    for (i in 0 until plane.capacity()) plane.put(i, value.toByte())
  }

  private suspend fun described(start: suspend (SetSessionDescriptionObserver) -> Unit) {
    val set = CompletableDeferred<Unit>()
    start(
      object : SetSessionDescriptionObserver {
        override fun onSuccess() {
          set.complete(Unit)
        }

        override fun onFailure(error: String?) {
          set.completeExceptionally(IllegalStateException("Refused: $error"))
        }
      },
    )
    set.await()
  }
}
