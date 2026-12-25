package ee.schimke.terrazzo.glasses

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.room.DemoHouse
import kotlin.test.assertEquals

val GlassesRoomTest by testSuite {
  testFixture {
    object {
      fun reset() {
        GlassesRoom.pick(null)
        if (GlassesRoom.snapshot != DemoHouse.snapshot) {
          DemoHouse.snapshot.states.forEach { (id, state) ->
            if (GlassesRoom.snapshot.states[id]?.state != state.state) GlassesRoom.toggle(id)
          }
        }
      }
    }
  }
    .closeWith { reset() }
    .asContextForEach {
      test("picking a room shows its controls") {
        GlassesRoom.pick(DemoHouse.kitchen.id)
        assertEquals(DemoHouse.kitchen.id, GlassesRoom.state.controls?.area?.id)
        val controls = GlassesRoom.state.controls
        assertEquals(
          listOf(DemoHouse.KITCHEN_LIGHTS),
          controls?.let { it.primary + it.more }?.map { it.entityId },
        )
      }

      test("a toggle changes what both screens read") {
        GlassesRoom.toggle(DemoHouse.FAN)
        assertEquals("on", GlassesRoom.snapshot.states[DemoHouse.FAN]?.state)
        GlassesRoom.toggle(DemoHouse.FAN)
        assertEquals("off", GlassesRoom.snapshot.states[DemoHouse.FAN]?.state)
      }
    }
}
