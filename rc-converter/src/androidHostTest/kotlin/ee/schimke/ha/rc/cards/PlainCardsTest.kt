package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Cards for a player without converters: which have a design, and what is pushed into it. */
val PlainCardsTest by testSuite {
  val snapshot =
    HaSnapshot(
      states =
        listOf(
            state(
              "climate.study",
              "heat",
              """{"current_temperature": 19.5, "hvac_action": "heating"}""",
            ),
            state("select.mode", "eco", """{"options": ["eco", "boost"]}"""),
            state("input_text.note", "milk"),
            state("light.hall", "on"),
            state("update.router", "on", """{"latest_version": "2.4"}"""),
          )
          .associateBy { it.entityId },
    )

  test("a climate tile has a design and its own secondary line") {
    val card =
      plain(
        """{"type": "tile", "entity": "climate.study", "features": [{"type": "climate-hvac-modes"}]}""",
      )
    val properties = assertNotNull(tile.designProperties(card, snapshot))
    assertEquals("heat", properties["mode"])
    assertEquals("heating", properties["hvac_action"])
    assertEquals(
      "Heat · 19.5 °C",
      tile.designBindings(card, snapshot)?.strings?.get("climate.s0.state_label"),
    )
    val template = assertNotNull(tile.designTemplate(properties))
    assertEquals(properties, tile.designProperties(plain(template.card.raw), template.snapshot))
  }

  test("a tile keeps where its state goes") {
    val card = plain("""{"type": "tile", "entity": "light.hall", "state_position": "below"}""")
    assertEquals("below", tile.designProperties(card, snapshot)?.get("state_position"))
  }

  test("a tile shows the content it is set to") {
    val card =
      plain("""{"type": "tile", "entity": "update.router", "state_content": ["latest_version"]}""")
    assertNotNull(tile.designProperties(card, snapshot))
    assertEquals(
      "2.4",
      tile.designBindings(card, snapshot)?.strings?.get("update.s0.state_label"),
    )
  }

  test("a plain tile keeps the design it had") {
    val card = """{"type": "tile", "entity": "light.hall"}"""
    assertEquals(
      tile.designProperties(card(card), snapshot),
      tile.designProperties(plain(card), snapshot),
    )
    assertNull(tile.designBindings(plain(card), snapshot))
  }

  test("a list has rows of any domain and none without an entity") {
    val card =
      plain(
        """{"type": "entities", "state_color": true, "entities": ["select.mode", {"type": "divider"},
          {"entity": "input_text.note", "secondary_info": "last-changed"}, "light.hall"]}""",
      )
    assertEquals(3, card.raw["entities"]!!.jsonArray.size)
    val properties = assertNotNull(EntitiesCardConverter().designProperties(card, snapshot))
    assertEquals("3", properties["count"])
    assertEquals("select", properties["e0.domain"])
    assertNotNull(EntitiesCardConverter().designTemplate(properties))
  }

  test("a row that shows something else than its entitys state has no design") {
    val card =
      plain(
        """{"type": "entities", "entities": [{"type": "attribute", "entity": "climate.study",
          "attribute": "current_temperature"}]}""",
      )
    assertNull(EntitiesCardConverter().designProperties(card, snapshot))
  }

  test("only a plain card has these designs") {
    for (entity in listOf("climate.study", "select.mode")) {
      val tileCard = card("""{"type": "tile", "entity": "$entity"}""")
      assertNull(tile.designProperties(tileCard, snapshot), entity)
      val list = card("""{"type": "entities", "entities": ["$entity"]}""")
      assertNull(EntitiesCardConverter().designProperties(list, snapshot), entity)
    }
  }

  test("the cards in a stack are plain too") {
    val stack =
      plain(
        """{"type": "vertical-stack", "cards": [{"type": "tile", "entity": "climate.study"},
          {"type": "heading", "heading": "Study"}]}""",
      )
    assertNotNull(VerticalStackCardConverter().designProperties(stack, snapshot))
  }
}

private val tile = TileCardConverter()

private fun card(json: String) = card(Json.parseToJsonElement(json).jsonObject)

private fun card(raw: JsonObject) =
  CardConfig(type = raw.getValue("type").let { Json.decodeFromJsonElement(it) }, raw = raw)

private fun plain(json: String) = plain(Json.parseToJsonElement(json).jsonObject)

private fun plain(raw: JsonObject) = card(PlainCards.of(raw))

private fun state(id: String, state: String, attributes: String = "{}") =
  EntityState(id, state, Json.parseToJsonElement(attributes).jsonObject)
