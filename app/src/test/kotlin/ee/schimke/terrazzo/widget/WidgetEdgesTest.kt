package ee.schimke.terrazzo.widget

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What redraws a widget at once, matching the integration's `state_wakes.py`. */
val WidgetEdgesTest by testSuite {
  test("a movement starting or ending is visible") {
    val closed = state("cover.garage", "closed")
    val opening = state("cover.garage", "opening")
    val open = state("cover.garage", "open")
    assertTrue(WidgetEdges.isVisible("cover.garage", closed, opening))
    assertTrue(WidgetEdges.isVisible("cover.garage", opening, open))
    assertTrue(WidgetEdges.isMoving(opening))
    assertFalse(WidgetEdges.isMoving(open))
  }

  test("a moving covers position is visible and a still ones is not") {
    fun at(state: String, position: Int, extra: Int = 0) =
      EntityState(
        entityId = "cover.garage",
        state = state,
        attributes =
          buildJsonObject {
            put("current_position", position)
            put("signal", extra)
          },
      )
    assertTrue(WidgetEdges.isVisible("cover.garage", at("opening", 10), at("opening", 20)))
    assertFalse(WidgetEdges.isVisible("cover.garage", at("opening", 10), at("opening", 10, 1)))
    assertFalse(WidgetEdges.isVisible("cover.garage", at("open", 40), at("open", 41)))
  }

  test("a state flipping is visible") {
    assertTrue(
      WidgetEdges.isVisible("light.porch", state("light.porch", "off"), state("light.porch", "on")),
    )
    assertTrue(
      WidgetEdges.isVisible(
        "sensor.power",
        state("sensor.power", "120"),
        state("sensor.power", "unavailable"),
      ),
    )
  }

  test("attributes and numbers ticking are not") {
    val on = state("light.porch", "on")
    assertFalse(WidgetEdges.isVisible("light.porch", on, on.copy(attributes = on.attributes)))
    assertFalse(
      WidgetEdges.isVisible(
        "sensor.power",
        state("sensor.power", "120.5"),
        state("sensor.power", "121"),
      ),
    )
    // Only some domains move: a sensor reading "opening" is just a state.
    assertFalse(WidgetEdges.isMoving(state("sensor.door", "opening")))
    assertTrue(WidgetEdges.movesDomain("cover.garage"))
    assertTrue(WidgetEdges.movesDomain("lock.front_door"))
    assertTrue(WidgetEdges.movesDomain("valve.garden"))
    assertTrue(WidgetEdges.movesDomain("alarm_control_panel.home"))
    assertFalse(WidgetEdges.movesDomain("light.porch"))
    assertFalse(WidgetEdges.movesDomain("sensor.door"))
  }
}

private fun state(id: String, state: String) = EntityState(entityId = id, state = state)
