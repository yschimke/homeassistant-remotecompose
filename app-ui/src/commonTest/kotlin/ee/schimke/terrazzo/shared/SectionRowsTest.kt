package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardKey
import kotlin.test.assertEquals
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

val SectionRowsTest by testSuite {
  test("tiles take half a section and a wide card its own row") {
    assertEquals(
      listOf(listOf(6, 6), listOf(12), listOf(6)),
      spans(card("tile"), card("tile"), card("thermostat"), card("tile")),
    )
  }

  test("a card's grid_options decide its width") {
    assertEquals(
      listOf(listOf(12), listOf(4, 8), listOf(12)),
      spans(
        card("tile", "full"),
        card("tile", "4"),
        card("history-graph", "8"),
        card("tile", "12"),
      ),
    )
  }

  test("a card is never too narrow for its name") {
    assertEquals(listOf(listOf(4)), spans(card("tile", "1")))
  }

  test("outside a section every card has its own row") {
    assertEquals(
      listOf(listOf(12), listOf(12)),
      spans(card("tile"), card("tile"), section = null),
    )
  }
}

private fun spans(vararg cards: CardConfig, section: Int? = 0): List<List<Int>> =
  sectionRows(cards.mapIndexed { i, card -> CardKey(null, null, section, i, card.type) to card })
    .map { row -> row.map { it.span } }

private fun card(type: String, columns: String? = null) =
  CardConfig(
    type,
    buildJsonObject {
      put("type", type)
      if (columns != null)
        putJsonObject("grid_options") {
          columns.toIntOrNull()?.let { put("columns", it) } ?: put("columns", columns)
        }
    },
  )
