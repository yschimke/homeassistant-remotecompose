package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val HomeImagesTest by testSuite {
  val camera = "/api/camera_proxy/camera.door?token=t"
  for ((name, url, frame, expected) in
    listOf(
      Quad("a camera's next frame is asked for anew", camera, 5L, "$camera&frame=5"),
      Quad("a camera's first picture keeps its address", camera, 0L, camera),
      Quad(
        "an album's cover is left alone",
        "/api/media_player_proxy/a",
        5L,
        "/api/media_player_proxy/a",
      ),
    )) {
    test(name) { assertEquals(expected, url.atFrame(frame)) }
    test("$name, and is known as the same picture") {
      assertEquals(url, url.atFrame(frame).withoutFrame())
    }
  }
}

private data class Quad(val name: String, val url: String, val frame: Long, val expected: String)
