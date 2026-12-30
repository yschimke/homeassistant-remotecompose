@file:OptIn(ExperimentalCoroutinesApi::class)

package ee.schimke.terrazzo.video

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.CommandNotSentException
import ee.schimke.ha.client.HaCommandTimeoutException
import ee.schimke.ha.rc.liveViewCameras
import ee.schimke.terrazzo.shared.VideoRetry
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

val LiveVideosTest by testSuite {
  testFixture {
    object {
      var connections = 0

      var open = 0

      var sink: VideoSink? = null

      val allowed = CompletableDeferred<Unit>()

      val connected = MutableStateFlow(true)

      fun TestScope.videos(play: suspend (VideoSink) -> Unit = { awaitCancellation() }) =
        LiveVideos(backgroundScope, allowed::await, connected) { _, to ->
          connections++
          open++
          sink = to
          try {
            play(to)
          } finally {
            open--
          }
        }
    }
  } asContextForEach
    {
      test("a card and a sheet share one connection that outlives a brief gap") { execution ->
        execution.testScope.run {
          val videos = videos()
          val seen = mutableListOf<VideoStatus>()
          val card = launch { videos.video("camera.door").status.collect(seen::add) }
          runCurrent()
          val sheet = launch { videos.video("camera.door").status.collect {} }
          runCurrent()
          // Portrait once turned upright.
          repeat(3) { sink!!.onFrame(VideoFrame(Buffer(640, 360), 90, 0)) }
          runCurrent()
          assertEquals(listOf(VideoStatus.Connecting, VideoStatus.Playing(360, 640)), seen)
          assertEquals(setOf("camera.door"), videos.playing.value)

          card.cancel()
          sheet.cancel()
          advanceTimeBy(LiveVideos.LINGER / 2)
          val back = launch { videos.video("camera.door").status.collect {} }
          advanceTimeBy(LiveVideos.LINGER * 2)
          assertEquals(1, connections)
          assertEquals(1, open)

          back.cancel()
          advanceTimeBy(LiveVideos.LINGER * 2)
          assertEquals(0, open)
          assertEquals(emptySet(), videos.playing.value)
        }
      }

      test("a lost camera is tried again and one without web rtc is not") { execution ->
        execution.testScope.run {
          val videos = videos {
            if (connections == 1) throw IOException("lost")
            else throw NoWebRtcException("camera.door")
          }
          val seen = mutableListOf<VideoStatus>()
          val follower = launch { videos.video("camera.door").status.collect(seen::add) }
          runCurrent()
          assertEquals(VideoStatus.Failed(), seen.last())
          assertEquals(mapOf("camera.door" to VideoStatus.Failed()), videos.problems.value)
          advanceTimeBy(VideoRetry.WAITS.last() * 10)
          assertEquals(VideoStatus.Unsupported, seen.last())
          // It never had live video, so stills are no problem to report.
          assertEquals(emptyMap(), videos.problems.value)
          assertEquals(2, connections)
          follower.cancel()
        }
      }

      test("nothing is tried, or called a problem, until Home Assistant is there") { execution ->
        execution.testScope.run {
          connected.value = false
          val videos = videos()
          val follower = launch { videos.video("camera.door").status.collect {} }
          advanceTimeBy(VideoRetry.WAITS.last() * 2)
          assertEquals(0, connections)
          assertEquals(emptyMap(), videos.problems.value)
          connected.value = true
          runCurrent()
          assertEquals(1, connections)
          follower.cancel()
        }
      }

      test("a video lost with Home Assistant is back as soon as it is") { execution ->
        execution.testScope.run {
          val lost = CompletableDeferred<Unit>()
          val videos = videos {
            if (connections > 1) awaitCancellation()
            lost.await()
            throw CommandNotSentException("Connection closed")
          }
          val follower = launch { videos.video("camera.door").status.collect {} }
          runCurrent()
          sink!!.onFrame(VideoFrame(Buffer(640, 360), 0, 0))
          runCurrent()
          assertEquals(setOf("camera.door"), videos.playing.value)
          // The video ends a moment before the session says it is disconnected.
          lost.complete(Unit)
          runCurrent()
          connected.value = false
          advanceTimeBy(VideoRetry.WAITS.last() * 2)
          assertEquals(emptySet(), videos.playing.value)
          assertEquals(emptyMap(), videos.problems.value)
          assertEquals(1, connections)
          connected.value = true
          runCurrent()
          assertEquals(2, connections)
          follower.cancel()
        }
      }

      test("a camera Home Assistant doesn't answer for says so and is tried again") { execution ->
        execution.testScope.run {
          val videos = videos {
            if (connections == 1) throw HaCommandTimeoutException("camera/webrtc/offer")
            else awaitCancellation()
          }
          val follower = launch { videos.video("camera.door").status.collect {} }
          runCurrent()
          assertEquals(
            mapOf("camera.door" to VideoStatus.Failed("Home Assistant didn't answer")),
            videos.problems.value,
          )
          advanceTimeBy(VideoRetry.WAITS.first() * 1.1)
          assertEquals(2, connections)
          follower.cancel()
        }
      }

      test("a video that crashed the app isn't tried until allowed") { execution ->
        execution.testScope.run {
          val videos = videos {
            if (connections == 1) throw VideoCrashedException() else awaitCancellation()
          }
          val follower = launch { videos.video("camera.door").status.collect {} }
          advanceTimeBy(VideoRetry.WAITS.last() * 10)
          assertEquals(mapOf("camera.door" to VideoStatus.Crashed), videos.problems.value)
          assertEquals(1, connections)
          allowed.complete(Unit)
          runCurrent()
          assertEquals(2, connections)
          sink!!.onFrame(VideoFrame(Buffer(640, 360), 0, 0))
          runCurrent()
          assertEquals(emptyMap(), videos.problems.value)
          follower.cancel()
        }
      }

      test("a camera that never sends a frame fails") { execution ->
        execution.testScope.run {
          val videos = videos()
          val seen = mutableListOf<VideoStatus>()
          val follower = launch { videos.video("camera.door").status.collect(seen::add) }
          advanceTimeBy(LiveVideos.FIRST_FRAME_TIMEOUT * 1.1)
          assertEquals(VideoStatus.Failed("no picture came from the camera"), seen.last())
          assertEquals(0, open)
          follower.cancel()
        }
      }

      test("only a live view asks for video") {
        fun cameras(json: String) =
          Json.parseToJsonElement(json).jsonObject.let {
            liveViewCameras(ee.schimke.ha.model.CardConfig("picture-entity", it))
          }
        assertEquals(
          setOf("camera.back_door"),
          cameras(
            """{"type":"picture-entity","entity":"sensor.door","camera_image":"camera.back_door","camera_view":"live"}""",
          ),
        )
        assertEquals(
          setOf("camera.yard"),
          cameras(
            """{"type":"vertical-stack","cards":[
          {"type":"picture-entity","entity":"camera.yard","camera_view":"live"},
          {"type":"picture-entity","entity":"camera.garage","camera_view":"auto"}]}""",
          ),
        )
        assertEquals(emptySet(), cameras("""{"type":"picture-entity","entity":"camera.yard"}"""))
      }

      test("a picture url names its camera") {
        assertEquals(
          "camera.door",
          cameraOfPicture(
            "https://ha.example/api/camera_proxy/camera.door?token=t&terrazzo_frame=l1",
          ),
        )
        assertNull(cameraOfPicture("https://ha.example/api/image_proxy/image.door?token=t"))
        assertNull(cameraOfPicture("/api/camera_proxy/camera.door"))
      }

      test("frames convert to their colours") {
        fun plane(vararg values: Int) =
          ByteBuffer.wrap(ByteArray(values.size) { values[it].toByte() })
        // White, black / red (BT.601's 81, 90, 240) needs its own colour plane sample, so 2x2 at
        // once.
        assertEquals(
          listOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt()),
          argbPixels(2, 1, plane(235, 16), 2, plane(128), 1, plane(128), 1).toList(),
        )
        assertEquals(
          0xFFFF0000.toInt(),
          argbPixels(1, 1, plane(81), 1, plane(90), 1, plane(240), 1).single(),
        )
      }
    }
}

private class Buffer(private val width: Int, private val height: Int) : VideoFrame.Buffer {
  override fun getWidth() = width

  override fun getHeight() = height

  override fun toI420(): VideoFrame.I420Buffer? = null

  override fun retain() = Unit

  override fun release() = Unit

  override fun cropAndScale(x: Int, y: Int, w: Int, h: Int, sw: Int, sh: Int) = this
}
