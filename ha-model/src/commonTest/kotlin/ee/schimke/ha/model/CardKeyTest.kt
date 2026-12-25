package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

val CardKeyTest by testSuite {
  test("null paths fall back to default marker") {
    val key = CardKey(dashboardUrlPath = null, viewPath = null, cardIndex = 0, type = "tile")
    assertEquals("_default/_default/0#tile", key.toCacheKey())
  }

  test("full path without section omits section segment") {
    val key =
      CardKey(dashboardUrlPath = "lovelace", viewPath = "home", cardIndex = 2, type = "entities")
    assertEquals("lovelace/home/2#entities", key.toCacheKey())
  }

  test("section index adds prefixed segment") {
    val key =
      CardKey(
        dashboardUrlPath = "lovelace",
        viewPath = "home",
        sectionIndex = 1,
        cardIndex = 3,
        type = "button",
      )
    assertEquals("lovelace/home/s1/3#button", key.toCacheKey())
  }

  test("reordering cards changes the key") {
    val base = CardKey("lovelace", "home", sectionIndex = 0, cardIndex = 0, type = "tile")
    val moved = base.copy(cardIndex = 1)
    assertNotEquals(base.toCacheKey(), moved.toCacheKey())
  }

  test("section zero is distinct from no section") {
    val noSection = CardKey("lovelace", "home", sectionIndex = null, cardIndex = 0, type = "tile")
    val sectionZero = CardKey("lovelace", "home", sectionIndex = 0, cardIndex = 0, type = "tile")
    assertNotEquals(noSection.toCacheKey(), sectionZero.toCacheKey())
  }
}
