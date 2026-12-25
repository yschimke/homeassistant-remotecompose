package ee.schimke.terrazzo.widget

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.encodeHaAction
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

val WidgetActionRunnerTest by testSuite {
  test("a write runs only as the apps own action") {
    assertTrue(trustedWidgetAction(toggle, encodeHaAction(toggle), resolvedAction = null))
    // A design widget's resolved action is the card's own, and wins over the document's payload.
    assertTrue(
      trustedWidgetAction(
        toggle,
        encodeHaAction(HaAction.Toggle("light.s0")),
        encodeHaAction(toggle),
      ),
    )
    // Metadata the launcher filled in naming another entity, or with no payload of the app's own.
    assertFalse(
      trustedWidgetAction(HaAction.Toggle("lock.front_door"), encodeHaAction(toggle), null),
    )
    assertFalse(trustedWidgetAction(toggle, fallbackPayload = null, resolvedAction = null))
  }

  test("toggles service calls and alarm taps run") {
    assertTrue(WidgetActionRunner.runs(toggle))
    assertTrue(WidgetActionRunner.runs(HaAction.CallService("cover", "open_cover", "cover.garage")))
    // A script or scene names no entity of its own: it still runs, with nothing to show at once.
    assertTrue(WidgetActionRunner.runs(HaAction.CallService("script", "turn_on")))
    assertTrue(WidgetActionRunner.runs(HaAction.AlarmPin("alarm_control_panel.home", "1234")))
    assertTrue(
      WidgetActionRunner.runs(HaAction.AlarmIntent("alarm_control_panel.home", "arm_away")),
    )
    assertTrue(WidgetActionRunner.runs(HaAction.AlarmKey("alarm_control_panel.home", "1")))
    // These open the app (or a browser) through their own activity intent instead.
    assertFalse(WidgetActionRunner.runs(HaAction.MoreInfo("light.kitchen")))
    assertFalse(WidgetActionRunner.runs(HaAction.Url("https://example.com")))
  }

  /** The receiver pairs alarm taps as they arrive, before handing the call to its pool. */
  test("alarm taps pair in the order they arrive") {
    val house = "alarm_control_panel.prepare_test"
    for (key in listOf("1", "2", "backspace", "3")) assertNull(
      WidgetActionRunner.prepare(41, HaAction.AlarmKey(house, key)),
    )
    val call =
      assertIs<HaAction.CallService>(
        WidgetActionRunner.prepare(41, HaAction.AlarmIntent(house, "arm_away", codeLength = null)),
      )
    assertEquals("alarm_arm_away", call.service)
    assertEquals("13", call.serviceData["code"]?.toString()?.trim('"'))
    // A toggle needs no pair; a more-info isn't the runner's.
    assertEquals(toggle, WidgetActionRunner.prepare(41, toggle))
    assertNull(WidgetActionRunner.prepare(41, HaAction.MoreInfo("light.kitchen")))
  }

  test("a widget pin is trusted only for the entity the app put on it") {
    val placeholder = encodeHaAction(HaAction.AlarmPin("alarm_control_panel.home", ""))
    assertTrue(
      trustedWidgetAction(HaAction.AlarmPin("alarm_control_panel.home", "1234"), placeholder, null),
    )
    assertFalse(
      trustedWidgetAction(HaAction.AlarmPin("alarm_control_panel.shed", "1234"), placeholder, null),
    )
    // A PIN the app captured with digits is held to exactly those.
    assertFalse(
      trustedWidgetAction(
        HaAction.AlarmPin("alarm_control_panel.home", "9999"),
        encodeHaAction(HaAction.AlarmPin("alarm_control_panel.home", "1234")),
        null,
      ),
    )
  }

  test("on off actions show at once") {
    assertEquals("on", optimisticState(toggle, "off"))
    assertEquals("off", optimisticState(toggle, "on"))
    assertEquals(
      "off",
      optimisticState(HaAction.CallService("light", "turn_off", "light.kitchen"), "on"),
    )
    // A cover's motion, or a toggle of a state that isn't on/off, waits for Home Assistant.
    assertNull(
      optimisticState(HaAction.CallService("cover", "open_cover", "cover.garage"), "closed"),
    )
    assertNull(optimisticState(HaAction.Toggle("cover.garage"), "closed"))
  }

  test("a slider may move only its position within its range") {
    val own = encodeHaAction(slider)
    assertTrue(trustedWidgetAction(slider.copy(ticks = 75), own, null))
    assertTrue(trustedWidgetAction(slider.copy(ticks = 0), own, null))
    // Past either end of the slider the app drew.
    assertFalse(trustedWidgetAction(slider.copy(ticks = 101), own, null))
    assertFalse(trustedWidgetAction(slider.copy(ticks = -1), own, null))
    // Anything but the position: another field, another entity, another range or resting point.
    assertFalse(trustedWidgetAction(slider.copy(ticks = 75, field = "color_temp"), own, null))
    assertFalse(trustedWidgetAction(slider.copy(ticks = 75, entityId = "light.porch"), own, null))
    assertFalse(trustedWidgetAction(slider.copy(ticks = 75, maxTicks = 255), own, null))
    assertFalse(trustedWidgetAction(slider.copy(ticks = 75, from = 10), own, null))
    assertFalse(trustedWidgetAction(slider.copy(ticks = 75, scale = 2.0), own, null))
  }

  test("a slider released where it rested sends nothing") {
    assertNull(WidgetActionRunner.prepare(1, slider))
    val moved =
      assertIs<HaAction.CallService>(WidgetActionRunner.prepare(1, slider.copy(ticks = 62)))
    assertEquals("light", moved.domain)
    assertEquals("turn_on", moved.service)
    assertEquals(
      kotlinx.serialization.json.JsonPrimitive(62L),
      moved.serviceData["brightness_pct"],
    )
  }

  test("a locked control sends none whatever its resolved action") {
    val toggle = HaAction.Toggle("light.kitchen")
    val lockedTap =
      encodeHaAction(HaAction.None) +
        "\n--RC-METADATA-V1--\nlight.kitchen\n--RC-VALUE--\nOn\n--RC-TIME--\n10:00:00"
    // A design template's tap resolves to the card's own action, but the locked card held it back.
    assertEquals(
      HaAction.None,
      decodeDeliveredWidgetAction(lockedTap, encodeHaAction(toggle), encodeHaAction(toggle)),
    )
    assertEquals(HaAction.None, decodeDeliveredWidgetAction(lockedTap, encodeHaAction(toggle)))
    assertFalse(WidgetActionRunner.runs(HaAction.None))
  }
}

private val toggle = HaAction.Toggle("light.kitchen")

private val slider =
  HaAction.SetValue(
    domain = "light",
    service = "turn_on",
    entityId = "light.kitchen",
    field = "brightness_pct",
    min = 0.0,
    step = 1.0,
    maxTicks = 100,
    from = 30,
    ticks = 30,
  )
