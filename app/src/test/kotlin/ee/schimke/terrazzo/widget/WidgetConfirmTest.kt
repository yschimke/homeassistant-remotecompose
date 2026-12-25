package ee.schimke.terrazzo.widget

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A high-risk widget tap's confirmation ([WidgetConfirmActivity]): what it runs and asks. */
val WidgetConfirmTest by testSuite {
  testFixture {
    object {
      val unlock = HaAction.CallService("lock", "unlock", "lock.front_door")
    }
  } asContextForEach
    {
      test("it runs toggles and service calls only") {
        assertTrue(WidgetConfirmActivity.confirms(unlock))
        assertTrue(WidgetConfirmActivity.confirms(HaAction.Toggle("cover.garage")))
        // Alarm panels pair their code in the receiver; the panel's code is its own check.
        assertFalse(
          WidgetConfirmActivity.confirms(HaAction.AlarmIntent("alarm_control_panel.a", "disarm")),
        )
        assertFalse(WidgetConfirmActivity.confirms(HaAction.MoreInfo("lock.front_door")))
      }

      test("it asks by the entitys name and the actions verb") {
        val snapshot =
          HaSnapshot(
            states =
              mapOf(
                "lock.front_door" to
                  EntityState(
                    "lock.front_door",
                    "locked",
                    JsonObject(mapOf("friendly_name" to JsonPrimitive("Front door"))),
                  ),
              ),
          )
        assertEquals("Unlock Front door?", widgetConfirmPrompt(unlock, snapshot))
        // The dashboard's own words win.
        assertEquals(
          "Let them in?",
          widgetConfirmPrompt(
            unlock.copy(confirmation = ActionConfirmation("Let them in?")),
            snapshot,
          ),
        )
        // No snapshot on disk yet: the entity id is still a name.
        assertEquals("Unlock lock.front_door?", widgetConfirmPrompt(unlock, null))
        assertEquals(
          "Open cover.garage?",
          widgetConfirmPrompt(HaAction.CallService("cover", "open_cover", "cover.garage"), null),
        )
      }
    }
}
