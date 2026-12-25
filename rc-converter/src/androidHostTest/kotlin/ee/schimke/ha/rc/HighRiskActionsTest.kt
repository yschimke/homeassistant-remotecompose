package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Which actions hold to the phone's lock mode ([HighRiskActions]), and a card's own action. */
val HighRiskActionsTest by testSuite {
  test("locks and alarm panels are always high risk") {
    assertTrue(risky(HaAction.CallService("lock", "unlock", "lock.front_door")))
    assertTrue(risky(HaAction.Toggle("lock.front_door")))
    // A generic service still names the lock.
    assertTrue(risky(HaAction.CallService("homeassistant", "toggle", "lock.front_door")))
    assertTrue(risky(HaAction.AlarmIntent("alarm_control_panel.house", "disarm", 0)))
    assertTrue(risky(HaAction.CallService("alarm_control_panel", "alarm_disarm")))
  }

  test("a cover is high risk when it opens a way in or its class is unknown") {
    assertTrue(risky(HaAction.CallService("cover", "open_cover", "cover.garage")))
    assertTrue(risky(HaAction.Toggle("cover.gate")))
    assertTrue(risky(HaAction.Toggle("cover.unknown")))
    assertFalse(risky(HaAction.CallService("cover", "open_cover", "cover.blinds")))
  }

  test("a service aimed at several entities or an area checks every target") {
    fun call(domain: String, target: JsonObject) =
      HaAction.CallService(domain, "toggle", null, target)
    val several = buildJsonObject {
      put(
        "entity_id",
        kotlinx.serialization.json.JsonArray(
          listOf(JsonPrimitive("light.hall"), JsonPrimitive("lock.front_door")),
        ),
      )
    }
    assertTrue(risky(call("homeassistant", several)))
    assertTrue(
      risky(
        call("homeassistant", buildJsonObject { put("entity_id", "light.hall, cover.garage") }),
      ),
    )
    assertFalse(
      risky(
        call("homeassistant", buildJsonObject { put("entity_id", "light.hall, cover.blinds") }),
      ),
    )
    // An area could hold a lock: a generic service aimed at one asks, a light service doesn't.
    assertTrue(risky(call("homeassistant", buildJsonObject { put("area_id", "garage") })))
    assertTrue(risky(call("cover", buildJsonObject { put("area_id", "garage") })))
    assertFalse(risky(call("light", buildJsonObject { put("area_id", "garage") })))
  }

  test("everything else runs unasked") {
    assertFalse(risky(HaAction.Toggle("light.kitchen")))
    assertFalse(risky(HaAction.CallService("script", "turn_on", "script.movie_night")))
    assertFalse(risky(HaAction.MoreInfo("lock.front_door")))
    assertFalse(risky(HaAction.Navigate("/lovelace/doors")))
    assertFalse(risky(HaAction.None))
  }

  test("a cards primary action is its tap action else the default for its entity") {
    assertEquals(
      HaAction.Toggle("light.kitchen"),
      CardDesignTemplates.primaryAction(
        CardConfig("tile", buildJsonObject { put("entity", "light.kitchen") }),
      ),
    )
    // A lock defaults to more-info, never to actuating it.
    assertEquals(
      HaAction.MoreInfo("lock.front_door"),
      CardDesignTemplates.primaryAction(
        CardConfig("tile", buildJsonObject { put("entity", "lock.front_door") }),
      ),
    )
    assertEquals(
      HaAction.None,
      CardDesignTemplates.primaryAction(
        CardConfig(
          "tile",
          buildJsonObject {
            put("entity", "light.kitchen")
            put("tap_action", buildJsonObject { put("action", "none") })
          },
        ),
      ),
    )
  }
}

private fun cover(id: String, deviceClass: String?) =
  id to
    EntityState(
      entityId = id,
      state = "closed",
      attributes =
        JsonObject(deviceClass?.let { mapOf("device_class" to JsonPrimitive(it)) }.orEmpty()),
    )

private val snapshot =
  HaSnapshot(
    states =
      mapOf(
        cover("cover.garage", "garage"),
        cover("cover.gate", "gate"),
        cover("cover.blinds", "blind"),
        cover("cover.unknown", null),
      ),
  )

private fun risky(action: HaAction) = HighRiskActions.isHighRisk(action, snapshot)
