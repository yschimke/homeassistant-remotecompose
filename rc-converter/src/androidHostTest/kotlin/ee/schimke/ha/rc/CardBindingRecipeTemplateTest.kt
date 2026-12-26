package ee.schimke.ha.rc

import androidx.test.core.app.ApplicationProvider
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.CardBindingRecipe
import ee.schimke.ha.design.CardBindingRecipes
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.gaugeRangeText
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A template captured from a converter with a [CardBindingRecipe] carries it, so a host without the
 * converters can compute the card-level bindings ([CardConverter.designRecipe]).
 */
val CardBindingRecipeTemplateTest by testSuite {
  robolectricTestSuite<CardBindingRecipeTemplateTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class CardBindingRecipeTemplateTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val registry = defaultRegistry()

        fun template(card: CardConfig, snapshot: HaSnapshot): ByteArray {
          val key =
            assertNotNull(
              CardDesignTemplates.keyFor(card, snapshot, ThemeStyle.entries.first(), false),
            )
          return CardDesignTemplates.capture(
              ApplicationProvider.getApplicationContext(),
              key,
              registry,
            )
            .bytes
        }
      }
    } asContextForEach
      {
        test("gauge template carries its recipe") {
          val card =
            CardConfig(
              "gauge",
              buildJsonObject {
                put("type", "gauge")
                put("entity", "sensor.cpu")
              },
            )
          val bytes = template(card, HaSnapshot(states = mapOf(cpu.entityId to cpu)))
          assertEquals(CardBindingRecipes.GAUGE.toJson(), embeddedRecipe(bytes))
        }

        test("tile template has no recipe") {
          val light = EntityState("light.kitchen", "on")
          val card =
            CardConfig(
              "tile",
              buildJsonObject {
                put("type", "tile")
                put("entity", light.entityId)
              },
            )
          assertNull(
            embeddedRecipe(template(card, HaSnapshot(states = mapOf(light.entityId to light)))),
          )
        }

        test("a metered sensor tile carries the tile recipe") {
          val card =
            CardConfig(
              "tile",
              buildJsonObject {
                put("type", "tile")
                put("entity", cpu.entityId)
              },
            )
          val snapshot = HaSnapshot(states = mapOf(cpu.entityId to cpu))
          assertEquals(CardBindingRecipes.TILE.toJson(), embeddedRecipe(template(card, snapshot)))
          // The host computes the same values the embedded recipe gives.
          assertEquals(
            CardBindingRecipes.TILE.evaluate(card, snapshot),
            registry.converterFor("tile")?.designBindings(card, snapshot),
          )
        }

        test("a cover tile carries the cover recipe") {
          val garage =
            EntityState(
              "cover.garage_door",
              "open",
              JsonObject(mapOf("current_position" to JsonPrimitive(70))),
            )
          val card =
            CardConfig(
              "tile",
              buildJsonObject {
                put("type", "tile")
                put("entity", garage.entityId)
              },
            )
          val snapshot = HaSnapshot(states = mapOf(garage.entityId to garage))
          assertEquals(CardBindingRecipes.COVER.toJson(), embeddedRecipe(template(card, snapshot)))
          // The position its state line reads, as the host computes it.
          val bindings = registry.converterFor("tile")?.designBindings(card, snapshot)
          assertEquals(CardBindingRecipes.COVER.evaluate(card, snapshot), bindings)
          assertEquals(70f, bindings?.floats?.get("cover.s0.current_position"))
        }

        test("gauge recipe matches the converters bindings") {
          val card =
            CardConfig(
              "gauge",
              buildJsonObject {
                put("type", "gauge")
                put("entity", "sensor.cpu")
                put("min", 20)
                put("max", "90.25")
                put("severity", buildJsonObject { put("red", 80) })
              },
            )
          val bindings =
            assertNotNull(
              registry
                .converterFor("gauge")
                ?.designBindings(card, HaSnapshot(states = mapOf(cpu.entityId to cpu))),
            )
          assertEquals(20f, bindings.floats["card.min"])
          assertEquals(90.25f, bindings.floats["card.max"])
          assertEquals(80f, bindings.floats["card.severity_red"])
          assertEquals(1e30f, bindings.floats["card.severity_green"])
          assertEquals(64f, bindings.floats["sensor.s0.numeric_state"])
          assertEquals(gaugeRangeText(20.0, 90.25, "%"), bindings.strings["card.range"])
        }

        /** The live render's range line and the recipe's must be the same text. */
        test("range text agrees with the recipe") {
          for (value in
            listOf(0.0, -0.04, -0.05, -0.5, 0.25, 0.15, 1.05, 12.34, 99.95, -12.25, 1e6)) {
            assertEquals(
              gaugeRangeText(value, value, "u"),
              CardBindingRecipe.rangeText(value, value, "u"),
              "$value",
            )
          }
        }
      }
  })

/** The recipe a template's bytes carry, or null when it has none. */
private fun embeddedRecipe(bytes: ByteArray): JsonObject? {
  val operations = RcDocumentCodec.decode(bytes, RcWireLimits()).operations
  val variable =
    operations.filterIsInstance<RcNamedVariable>().firstOrNull {
      it.name.removePrefix("USER:") == CardBindingRecipe.BINDING
    } ?: return null
  val text = operations.filterIsInstance<RcTextData>().first { it.id == variable.id }.text
  return Json.parseToJsonElement(text) as JsonObject
}

private val cpu by lazy {
  EntityState(
    "sensor.cpu",
    "64",
    JsonObject(mapOf("unit_of_measurement" to JsonPrimitive("%"))),
  )
}
