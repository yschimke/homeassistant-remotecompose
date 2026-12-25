package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.CompositeDesign
import ee.schimke.ha.rc.cards.cardVisibilitySignature
import ee.schimke.ha.rc.cards.shownCard
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * A conditional showing or hiding changes what its card draws, so the host re-encodes on it: the
 * visibility signature moves exactly when a conditional anywhere in the card flips.
 */
val CardVisibilitySignatureTest by testSuite {
  test("a condition flipping moves the signature") {
    assertNotEquals(
      cardVisibilitySignature(grid, snapshot(door = "off")),
      cardVisibilitySignature(grid, snapshot(door = "on")),
    )
  }

  test("other state changes leave it alone") {
    // A tile's own state still arrives as a binding: no re-encode for it.
    assertEquals(
      cardVisibilitySignature(grid, snapshot(door = "off", light = "off")),
      cardVisibilitySignature(grid, snapshot(door = "off", light = "on")),
    )
  }

  test("a childs visibility counts too") {
    val stack =
      card(
        """{"type":"vertical-stack","cards":[
          {"type":"tile","entity":"light.hall"},
          {"type":"tile","entity":"binary_sensor.door",
           "visibility":[{"condition":"state","entity":"binary_sensor.door","state":"on"}]}]}""",
      )
    assertNotEquals(
      cardVisibilitySignature(stack, snapshot(door = "off")),
      cardVisibilitySignature(stack, snapshot(door = "on")),
    )
    val child = card(stack.raw.getValue("cards").jsonArray[1].toString())
    assertNull(shownCard(child, snapshot(door = "off")))
    assertEquals(child, shownCard(child, snapshot(door = "on")))
    // Its container has no design of its own, which would draw the hidden child too.
    assertNull(CompositeDesign.properties(stack, snapshot(door = "off")))
  }

  test("visibility inside a conditional counts too") {
    val stack =
      card(
        """{"type":"vertical-stack","cards":[
          {"type":"conditional","conditions":[{"entity":"light.hall","state":"off"}],
           "card":{"type":"tile","entity":"binary_sensor.door",
            "visibility":[{"condition":"state","entity":"binary_sensor.door","state":"on"}]}}]}""",
      )
    assertNotEquals(
      cardVisibilitySignature(stack, snapshot(door = "off")),
      cardVisibilitySignature(stack, snapshot(door = "on")),
    )
  }

  test("a card without conditionals has none") {
    assertNull(
      cardVisibilitySignature(card("""{"type":"tile","entity":"light.hall"}"""), snapshot("off")),
    )
  }
}

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json).jsonObject
  return CardConfig(type = (raw["type"] as JsonPrimitive).content, raw = raw)
}

private fun snapshot(door: String, light: String = "off") =
  HaSnapshot(
    states =
      listOf(EntityState("binary_sensor.door", door), EntityState("light.hall", light))
        .associateBy { it.entityId },
  )

private val grid =
  card(
    """{"type":"grid","cards":[
        {"type":"tile","entity":"light.hall"},
        {"type":"conditional","conditions":[{"entity":"binary_sensor.door","state":"on"}],
         "card":{"type":"tile","entity":"binary_sensor.door"}}]}""",
  )
