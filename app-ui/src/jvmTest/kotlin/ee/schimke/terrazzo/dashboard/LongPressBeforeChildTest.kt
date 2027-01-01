package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

/**
 * A press whose release reaches the card before its own timeout could run, as when the main thread
 * was busy for the whole press: the scene is never rendered and no time passes between the events.
 * Only their own times tell a hold from a tap.
 */
@OptIn(ExperimentalComposeUiApi::class)
val LongPressBeforeChildTest by testSuite {
  listOf(
      Press("a tap is the card's own", heldMs = 80, Offset.Zero, listOf("tap")),
      Press(
        "a hold is a long press and not a tap",
        heldMs = 700,
        Offset.Zero,
        listOf("long press"),
      ),
      Press("a hold that moved is left to the card", heldMs = 700, Offset(150f, 0f), listOf("tap")),
    )
    .forEach { press ->
      test("while the app is busy, ${press.name}") {
        val heard = mutableListOf<String>()
        val scene =
          ImageComposeScene(200, 200) {
            Box(Modifier.fillMaxSize().longPressBeforeChild { heard += "long press" }) {
              Box(Modifier.fillMaxSize().clickable { heard += "tap" })
            }
          }
        try {
          scene.render()
          val at = Offset(20f, 20f)
          scene.sendPointerEvent(
            PointerEventType.Press,
            at,
            timeMillis = 1_000,
            type = PointerType.Touch,
          )
          scene.sendPointerEvent(
            PointerEventType.Release,
            at + press.moved,
            timeMillis = 1_000 + press.heldMs,
            type = PointerType.Touch,
          )
          assertEquals(press.heard, heard)
        } finally {
          scene.close()
        }
      }
    }
}

private class Press(
  val name: String,
  val heldMs: Long,
  val moved: Offset,
  val heard: List<String>,
)
