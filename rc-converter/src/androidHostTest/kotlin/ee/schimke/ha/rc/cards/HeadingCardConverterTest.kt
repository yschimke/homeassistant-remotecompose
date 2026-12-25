package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaHeadingStyle
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

val HeadingCardConverterTest by testSuite {
  test("resolves optional mdi icon") {
    val card =
      CardConfig(
        type = CardTypes.HEADING,
        raw =
          buildJsonObject {
            put("type", CardTypes.HEADING)
            put("heading", "Indoor climate")
            put("heading_style", "subtitle")
            put("icon", "mdi:home-floor-l")
          },
      )
    val data = converter.headingData(card)
    assertEquals("Indoor climate", data.title)
    assertEquals(HaHeadingStyle.Subtitle, data.style)
    assertEquals("mdi:home-floor-l", assertNotNull(data.icon).name)
    // The icon is a design property: a heading with one renders from its own design.
    assertEquals("home-floor-l", converter.designProperties(card, HaSnapshot())?.get("icon"))
  }

  test("heading without icon keeps template path") {
    val card =
      CardConfig(
        type = CardTypes.HEADING,
        raw =
          buildJsonObject {
            put("type", CardTypes.HEADING)
            put("heading", "Plain")
          },
      )
    val data = converter.headingData(card)
    assertEquals("Plain", data.title)
    assertNull(data.icon)
    assertNotNull(converter.designProperties(card, HaSnapshot()))
  }
}

private val converter = HeadingCardConverter()
