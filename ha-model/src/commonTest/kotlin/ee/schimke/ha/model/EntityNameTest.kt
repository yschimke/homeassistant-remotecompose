package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

val EntityNameTest by testSuite {
  mapOf(
      "Garage Door Garage Door" to "Garage Door",
      "Garage Door garage door" to "Garage Door",
      "Garage Door Obstruction" to "Garage Door Obstruction",
      "Door Garage Door" to "Door Garage Door",
      "Bora Bora" to "Bora Bora",
      "Hall" to "Hall",
      " " to "cover.door",
    )
    .forEach { (name, shown) ->
      test("'$name' is shown as '$shown'") {
        val entity =
          EntityState("cover.door", "open", buildJsonObject { put("friendly_name", name) })
        assertEquals(shown, entity.displayName)
      }
    }

  test("an entity without a name is shown by its id") {
    assertEquals("cover.door", EntityState("cover.door", "open").displayName)
  }
}
