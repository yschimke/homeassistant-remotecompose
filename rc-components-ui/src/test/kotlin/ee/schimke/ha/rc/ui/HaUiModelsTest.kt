@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The plain→Remote conversion is the only Tier-2 surface that's exercisable without an Android
 * instrumentation env. The composables themselves need a running RemoteCompose document host to be
 * useful; those land in `previews/` next to the existing Tier-1 fixtures.
 */
val HaUiModelsTest by testSuite {
  test("toggle accent is on marks toggleable and seeds initial state") {
    val remote = accentOn.toRemote()
    assertTrue(remote.toggleable, "isOn != null implies toggleable")
    assertEquals(true, remote.initiallyOn)
  }

  test("toggle accent readonly drops toggleable flag") {
    val remote = accentReadOnly.toRemote()
    assertFalse(remote.toggleable, "isOn = null must produce a non-toggleable accent")
    assertEquals(false, remote.initiallyOn)
  }

  test("tile ui data round trips simple fields") {
    val ui =
      HaTileUiData(
        name = "Kitchen",
        state = "On",
        icon = Icons.Filled.Lightbulb,
        accent = accentOn,
        tapAction = HaAction.Toggle("light.kitchen"),
      )
    val remote = ui.toRemote()
    assertEquals(ui.name, remote.name)
    assertEquals(ui.state, remote.state.constantValueOrNull)
    assertEquals(ui.icon, remote.icon)
    assertEquals(ui.tapAction, remote.tapAction)
  }

  test("entities ui data carries each row through") {
    val ui =
      HaEntitiesUiData(
        title = "Living Room",
        rows =
          List(3) {
            HaEntityRowUiData(
              name = "Lamp $it",
              state = "On",
              icon = Icons.Filled.Lightbulb,
              accent = accentOn,
            )
          },
      )
    val remote = ui.toRemote()
    assertEquals(3, remote.rows.size)
    remote.rows.forEachIndexed { i, row ->
      assertEquals("Lamp $i", row.name)
      assertTrue(row.accent.toggleable)
    }
  }
}

private val accentOn =
  HaToggleAccentUi(
    activeAccent = Color(0xFFFFC107),
    inactiveAccent = Color(0xFF8F8F8F),
    isOn = true,
  )

private val accentReadOnly =
  HaToggleAccentUi(
    activeAccent = Color(0xFF607D8B),
    inactiveAccent = Color(0xFF607D8B),
    isOn = null,
  )
