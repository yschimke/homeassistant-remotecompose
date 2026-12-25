package ee.schimke.terrazzo.assistant

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

val AssistantEntitiesTest by testSuite {
  test("an exact name comes first then prefixes then the rest") {
    assertEquals(
      listOf(
        "light.kitchen",
        "light.kitchen_ceiling",
        "sensor.kitchen_temperature",
        "switch.kitchen_kettle",
      ),
      AssistantEntities.search(house, "Kitchen", domain = null).map { it.entityId },
    )
  }

  test("every word must match the name or id") {
    assertEquals(
      listOf("switch.kitchen_kettle"),
      AssistantEntities.search(house, "kettle kitchen", null).map { it.entityId },
    )
    assertEquals(emptyList(), AssistantEntities.search(house, "kitchen garage", null))
  }

  test("a domain filters and blank arguments list everything") {
    assertEquals(
      // By name; light.hall has none, so its id stands in.
      listOf("light.kitchen", "light.kitchen_ceiling", "light.hall"),
      AssistantEntities.search(house, " ", "Light").map { it.entityId },
    )
    assertEquals(house.size, AssistantEntities.search(house, null, null).size)
    assertEquals(2, AssistantEntities.search(house, null, null, limit = 2).size)
  }

  test("names fall back to the entity id and units are read") {
    assertEquals("light.hall", AssistantEntities.name(house[4]))
    assertEquals("Kitchen", AssistantEntities.name(house[1]))
    assertEquals("°C", AssistantEntities.unit(house[3]))
    assertNull(AssistantEntities.unit(house[1]))
  }

  test("locks and alarm panels are read only") {
    assertNotNull(AssistantEntities.writeRefusal("lock.front_door"))
    assertNotNull(AssistantEntities.writeRefusal("alarm_control_panel.home"))
    assertNull(AssistantEntities.writeRefusal("light.kitchen"))
    assertNull(AssistantEntities.writeRefusal("scene.movie"))
  }
}

private fun entity(
  id: String,
  name: String? = null,
  state: String = "off",
  unit: String? = null,
) =
  EntityState(
    entityId = id,
    state = state,
    attributes =
      buildJsonObject {
        name?.let { put("friendly_name", JsonPrimitive(it)) }
        unit?.let { put("unit_of_measurement", JsonPrimitive(it)) }
      },
  )

private val house =
  listOf(
    entity("light.kitchen_ceiling", "Kitchen ceiling"),
    entity("light.kitchen", "Kitchen"),
    entity("switch.kitchen_kettle", "Kettle"),
    entity("sensor.kitchen_temperature", "Kitchen temperature", "21.5", "°C"),
    entity("light.hall"),
    entity("lock.front_door", "Front door", "locked"),
  )
