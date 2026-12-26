package ee.schimke.terrazzo.desktop

import androidx.compose.ui.input.key.Key
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val WindowCommandTest by testSuite {
  mapOf(
      Key.One to WindowCommand.Home,
      Key.E to WindowCommand.Edit,
      Key.K to WindowCommand.Find,
      Key.F to WindowCommand.Find,
      Key.J to WindowCommand.Chat,
      Key.Comma to WindowCommand.Settings,
      Key.Q to WindowCommand.Quit,
    )
    .forEach { (key, command) ->
      test("Ctrl and $key asks for $command, and $key alone types") {
        assertEquals(command, windowCommand(key, ctrl = true, otherModifier = false))
        assertNull(windowCommand(key, ctrl = false, otherModifier = false))
        assertNull(windowCommand(key, ctrl = true, otherModifier = true))
      }
    }

  test("F11 toggles full screen") {
    assertEquals(
      WindowCommand.FullScreen,
      windowCommand(Key.F11, ctrl = false, otherModifier = false),
    )
    assertNull(windowCommand(Key.F11, ctrl = true, otherModifier = false))
  }

  mapOf(
      "(<<uint32 1>>,)" to true,
      "(<<uint32 2>>,)" to false,
      "(<<uint32 0>>,)" to false,
      "" to null,
    )
    .forEach { (reply, dark) ->
      test("the portal's reply '$reply' reads as dark: $dark") {
        assertEquals(dark, prefersDark(reply))
      }
    }
}
