package ee.schimke.ha.rc.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

val HaWearBackgroundTest by testSuite {
  for (style in HaUberTheme.all) {
    test("every style but classic brings its own container: ${style.id}") {
      val background = style.wearBackground()
      if (style == HaUberTheme.Classic) assertNull(background)
      else assertEquals(style.palette(darkTheme = true).cardBackground, background?.base, style.id)
    }
  }

  test("every style looks different on the watch") {
    val looks = HaUberTheme.all.map { it.wearBackground() to it.wearLevelLook() }
    assertEquals(HaUberTheme.all.size, looks.toSet().size)
  }

  for (style in HaUberTheme.all) {
    test("a fill level keeps its styles text readable: ${style.id}") {
      val look = style.wearLevelLook()
      // A ring lies in the container's padding, outside the text.
      if (look.ringDp > 0f) return@test
      val palette = style.palette(darkTheme = true)
      val filled = lerp(style.wearBackground()!!.base, look.color, look.alpha)
      assertTrue(contrast(palette.primaryText, filled) >= 4.5f, "${style.id} primary text")
      assertTrue(contrast(palette.secondaryText, filled) >= 3f, "${style.id} secondary text")
      assertTrue(look.alpha > 0f, "${style.id} fill shows")
      // Where the marker crosses text, over the fill.
      val marked = 1f - (1f - look.alpha) * (1f - look.markerAlpha)
      val ruled = lerp(style.wearBackground()!!.base, look.color, marked)
      assertTrue(contrast(palette.primaryText, ruled) >= 4.5f, "${style.id} text across the marker")
      assertTrue(contrast(palette.secondaryText, ruled) >= 3f, "${style.id} secondary across it")
    }
  }

  test("levels are batteries humidity and percentages") {
    assertEquals(
      HaMeasureKind.Battery,
      HaWearLevel.of("sensor.phone", "battery", "%", 40f)?.kind,
    )
    assertEquals(true, HaWearLevel.of("sensor.bath", "humidity", "%", 60f)?.vertical)
    assertEquals(false, HaWearLevel.of("sensor.cpu", null, "%", 12f)?.vertical)
    // Not sensors, or not a reading on a 0–100 scale of its own: no level.
    assertNull(HaWearLevel.of("sensor.out", "temperature", "°C", 4f))
    assertNull(HaWearLevel.of("light.kitchen", null, "%", 50f))
    assertNull(HaWearLevel.of("sensor.power", "power", "W", 900f))
    assertNull(HaWearLevel.of("sensor.text", null, null, Float.NaN))
  }

  test("kits show on the watch as themselves not as the style they extend") {
    for (kit in HaUberTheme.kits) {
      val base = HaUberTheme.byId(kit.extends!!)
      // Classic keeps the watch's own surface (null); every other base is compared in black, so
      // only the layers, edge and level, not the palette, can tell the two apart.
      val baseBackground = base.wearBackground()?.copy(base = Color.Black)
      assertTrue(
        kit.wearBackground()!!.copy(base = Color.Black) != baseBackground ||
          kit.wearLevelLook().copy(color = Color.Black, alpha = 0f) !=
            base.wearLevelLook().copy(color = Color.Black, alpha = 0f),
        "${kit.id} has its own container, not ${base.id}'s in other colours",
      )
    }
    // The grammar decides the level: segments for Engineered, a pointer ring for Cockpit, a
    // gradient sweep for Aurora.
    assertEquals(24, HaUberTheme.Engineered.wearLevelLook().segments)
    assertTrue(HaUberTheme.Cockpit.wearLevelLook().pointer)
    assertTrue(HaUberTheme.Aurora.wearLevelLook().sweep.size > 2)
  }

  for (style in HaUberTheme.bespoke) {
    test("bespoke styles keep their familys container: ${style.id}") {
      assertEquals(FamilyWearContainer.of(style.visuals), style.wearContainer(), style.id)
    }
  }
}
