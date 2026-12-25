package ee.schimke.ha.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val CardDesignOverridesTest by testSuite {
  test("a card override wins over its type field by field") {
    val overrides =
      CardDesignOverrides()
        .with(
          CardDesignScope.CardType,
          kitchen,
          CardDesignOverride(cardStyle = "braun", variant = "v"),
        )
        .with(CardDesignScope.Card, kitchen, CardDesignOverride(cardStyle = "lcd"))
    assertEquals(CardDesignOverride(cardStyle = "lcd", variant = "v"), overrides.forCard(kitchen))
    assertEquals(CardDesignOverride(cardStyle = "braun", variant = "v"), overrides.forCard(hall))
  }

  test("a card is recognised whatever order its fields arrive in") {
    val reordered = card("""{"entity":"climate.kitchen","type":"thermostat"}""")
    val overrides =
      CardDesignOverrides()
        .with(CardDesignScope.Card, kitchen, CardDesignOverride(cardStyle = "lcd"))
    assertEquals("lcd", overrides.forCard(reordered)?.cardStyle)
    assertNull(overrides.forCard(hall))
  }

  test("clearing an override removes it") {
    val set =
      CardDesignOverrides()
        .with(CardDesignScope.Card, kitchen, CardDesignOverride(cardStyle = "lcd"))
    assertEquals(CardDesignOverrides(), set.with(CardDesignScope.Card, kitchen, null))
    assertEquals(
      CardDesignOverrides(),
      set.with(CardDesignScope.Card, kitchen, CardDesignOverride()),
    )
  }

  test("styles and variants list what the sync must fetch") {
    val overrides =
      CardDesignOverrides()
        .with(CardDesignScope.Card, kitchen, CardDesignOverride(cardStyle = "lcd"))
        .with(CardDesignScope.CardType, hall, CardDesignOverride(variant = "garage"))
    assertEquals(setOf("lcd"), overrides.cardStyles)
    assertEquals(setOf("garage"), overrides.variants)
  }

  test("overrides round trip and survive bad input") {
    val overrides =
      CardDesignOverrides()
        .with(CardDesignScope.Card, kitchen, CardDesignOverride(cardStyle = "lcd"))
    assertEquals(overrides, CardDesignOverrides.decode(overrides.encode()))
    assertEquals(CardDesignOverrides(), CardDesignOverrides.decode("not json"))
    assertEquals(CardDesignOverrides(), CardDesignOverrides.decode(null))
  }

  test("a chosen design round trips and old files still load") {
    val overrides =
      CardDesignOverrides()
        .with(CardDesignScope.Card, kitchen, CardDesignOverride(designId = "user:boiler-dial"))
    assertEquals("user:boiler-dial", overrides.forCard(kitchen)?.designId)
    assertNull(overrides.forCard(hall))
    assertEquals(setOf("user:boiler-dial"), overrides.designIds)
    assertEquals(overrides, CardDesignOverrides.decode(overrides.encode()))
    // A file written before design ids: style and variant only.
    val fingerprint = cardFingerprint(kitchen)
    val old = """{"byCard":{"$fingerprint":{"cardStyle":"lcd","variant":"v"}}}"""
    assertEquals(
      CardDesignOverride(cardStyle = "lcd", variant = "v"),
      CardDesignOverrides.decode(old).forCard(kitchen),
    )
    // Choosing Automatic again clears the design but keeps the style.
    val styled =
      CardDesignOverrides()
        .with(
          CardDesignScope.Card,
          kitchen,
          CardDesignOverride(cardStyle = "lcd", designId = "user:boiler-dial"),
        )
    val automatic =
      styled.with(
        CardDesignScope.Card,
        kitchen,
        styled.at(CardDesignScope.Card, kitchen)?.copy(designId = null),
      )
    assertEquals(CardDesignOverride(cardStyle = "lcd"), automatic.forCard(kitchen))
    assertEquals(emptySet(), automatic.designIds)
  }
}

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json).jsonObject
  return CardConfig(type = raw["type"]!!.jsonPrimitive.content, raw = raw)
}

private val kitchen = card("""{"type":"thermostat","entity":"climate.kitchen"}""")

private val hall = card("""{"type":"thermostat","entity":"climate.hall"}""")
