package ee.schimke.terrazzo.widget

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An alarm panel widget's separate taps, paired into one `alarm_control_panel` call. */
val WidgetAlarmPairingTest by testSuite {
  testFixture {
    object {
      var time = 0L

      val pairing = WidgetAlarmPairing(now = { time })
    }
  } asContextForEach
    {
      test("an arm that needs no code calls at once") {
        assertEquals(
          call("arm_away"),
          pairing.accept(1, HaAction.AlarmIntent(house, "arm_away", codeLength = 0)),
        )
      }

      test("a code then the button calls with the code") {
        assertNull(pairing.accept(1, HaAction.AlarmPin(house, "1234")))
        assertEquals(
          call("disarm", "1234"),
          pairing.accept(1, HaAction.AlarmIntent(house, "disarm", codeLength = 4)),
        )
        // The pair is spent: the next tap starts again.
        assertNull(pairing.accept(1, HaAction.AlarmIntent(house, "disarm", codeLength = 4)))
      }

      test("the button then a known length code calls when it is complete") {
        assertNull(pairing.accept(1, HaAction.AlarmIntent(house, "arm_home", codeLength = 4)))
        assertEquals(call("arm_home", "4321"), pairing.accept(1, HaAction.AlarmPin(house, "4321")))
      }

      test("keys of an unknown length code call on the button after them") {
        for (key in listOf("1", "2", "9", "backspace", "3")) assertNull(
          pairing.accept(1, HaAction.AlarmKey(house, key)),
        )
        assertEquals(
          call("arm_away", "123"),
          pairing.accept(1, HaAction.AlarmIntent(house, "arm_away", codeLength = null)),
        )
      }

      test("a code left longer than the window is forgotten") {
        assertNull(pairing.accept(1, HaAction.AlarmPin(house, "1234")))
        time += WidgetAlarmPairing.PAIRING_WINDOW_MS + 1
        assertNull(pairing.accept(1, HaAction.AlarmIntent(house, "disarm", codeLength = 4)))
      }

      test("a code on one widget is not anothers code") {
        assertNull(pairing.accept(1, HaAction.AlarmPin(house, "1234")))
        assertNull(pairing.accept(2, HaAction.AlarmIntent(house, "disarm", codeLength = 4)))
      }
    }
}

private val house = "alarm_control_panel.house"

private fun call(service: String, code: String? = null) =
  HaAction.CallService(
    domain = "alarm_control_panel",
    service = "alarm_$service",
    entityId = house,
    serviceData = JsonObject(code?.let { mapOf("code" to JsonPrimitive(it)) }.orEmpty()),
  )
