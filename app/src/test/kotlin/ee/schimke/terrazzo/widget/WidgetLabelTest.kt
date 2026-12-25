package ee.schimke.terrazzo.widget

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

val WidgetLabelTest by testSuite {
  test("a label replaces the name") {
    assertEquals(JsonPrimitive("Lamp"), card.withLabel(" Lamp ").raw["name"])
    assertEquals(JsonPrimitive("light.desk"), card.withLabel("Lamp").raw["entity"])
  }

  test("the same label keeps the card") { assertSame(card, card.withLabel("Desk")) }

  test("a blank label falls back to the entity name") {
    assertEquals(null, card.withLabel("  ").raw["name"])
  }
}

private val card =
  CardConfig(
    "tile",
    JsonObject(mapOf("entity" to JsonPrimitive("light.desk"), "name" to JsonPrimitive("Desk"))),
  )
