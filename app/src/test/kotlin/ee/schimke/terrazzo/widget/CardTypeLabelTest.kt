package ee.schimke.terrazzo.widget

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val CardTypeLabelTest by testSuite {
  test("a card type reads as words") {
    assertEquals("Tile card", cardTypeLabel("tile"))
    assertEquals("Weather forecast card", cardTypeLabel("weather-forecast"))
    assertEquals("Todo list card", cardTypeLabel("todo_list"))
  }

  test("a custom card keeps its own name") {
    assertEquals("Ha bambulab print status card", cardTypeLabel("custom:ha-bambulab-print-status"))
  }

  test("a type already named card is not a card card") {
    assertEquals("Mushroom light card", cardTypeLabel("custom:mushroom-light-card"))
    assertEquals("Button card", cardTypeLabel("custom:button_card"))
    assertEquals("Card", cardTypeLabel("custom:card"))
  }

  test("an empty type is still a card") {
    assertEquals("Card", cardTypeLabel(""))
    assertEquals("Card", cardTypeLabel("custom:"))
  }
}
