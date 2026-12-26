package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A single-entity card names its entity in a Wear Small container
 * (`docs/architecture/card-information-hierarchy.md`): an icon alone leaves two buttons, or two
 * lights, on one watch looking the same. The button's name sits beside its icon and keeps its live
 * `<id>.is_on` / `<id>.state` bindings; the light's name takes its dial's mode-chip line.
 */
@Suppress("RestrictedApi")
val WearSmallNamesTest by testSuite {
  robolectricTestSuite<WearSmallNamesTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

@Suppress("RestrictedApi")
internal class WearSmallNamesTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val registry = defaultRegistry()

        /** [card] in a Wear slot's [heightDp] content box: both Wear tiers are recorded. */
        fun wearCapture(card: CardConfig, heightDp: Int = 44): ByteArray = runBlocking {
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val density = context.resources.displayMetrics.density
          captureSingleRemoteDocument(
              context = context,
              creationDisplayInfo =
                RemoteCreationDisplayInfo(
                  (184 * density).toInt(),
                  (heightDp * density).toInt(),
                  context.resources.configuration.densityDpi,
                ),
              profile = androidX,
            ) {
              ProvideCardSizeMode(CardSizeMode.Fixed) {
                ProvideFixedCanvasAxis(BreakpointAxis.Height) {
                  registry.get(card.type)!!.Render(card, snapshot)
                }
              }
            }
            .bytes
        }
      }
    } asContextForEach
      {
        /**
         * Both Wear tiers are recorded and their text shares one string, so this checks the name
         * and its live look, not which tier draws it: `WearButtonSmall` in `wear/` shows the Small
         * one.
         */
        test("wear button names its entity") {
          val bytes = wearCapture(card("button"))
          assertTrue("Kitchen light" in text(bytes), "the friendly name is drawn")
          assertTrue(
            "light.kitchen.is_on" in names(bytes),
            "the accent stays live: ${names(bytes)}",
          )
        }

        test("wear button prefers the card name") {
          assertTrue("Pantry" in text(wearCapture(card("button", "name" to "Pantry"))))
        }

        test("wear button state is the live binding") {
          val names = names(wearCapture(card("button", "show_state" to true)))
          assertTrue("light.kitchen.state" in names, "show_state binds the host's state: $names")
        }

        /**
         * The thermostat's dial names its entity on a watch and keeps every reading live: the
         * value, the target and (Wear Large keeps it under the name) the mode chip are still the
         * host's bindings.
         */
        test("wear thermostat names its entity") {
          val bytes = wearCapture(entityCard("thermostat", "climate.hall"))
          assertTrue("Hall" in text(bytes), "the thermostat's name is drawn")
          val names = names(bytes)
          for (attribute in
            listOf("current_temperature_label", "temperature_label", "hvac_action_label")) {
            assertTrue(
              "climate.hall.attributes.$attribute" in names,
              "$attribute stays live: $names",
            )
          }
          assertTrue(
            "Landing" in
              text(wearCapture(entityCard("thermostat", "climate.hall", "name" to "Landing"))),
          )
        }

        test("wear humidifier names its entity") {
          val bytes = wearCapture(entityCard("humidifier", "humidifier.bedroom"))
          assertTrue("Bedroom" in text(bytes), "the humidifier's name is drawn")
          val names = names(bytes)
          for (attribute in listOf("current_humidity_label", "humidity_label", "action_label")) {
            assertTrue(
              "humidifier.bedroom.attributes.$attribute" in names,
              "$attribute stays live: $names",
            )
          }
        }

        test("wear light names its entity") {
          assertTrue(
            "Kitchen light" in text(wearCapture(card("light"))),
            "the light's name is drawn",
          )
          assertTrue("Lounge" in text(wearCapture(card("light", "name" to "Lounge"))))
        }
      }
  })

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        "light.kitchen" to
          EntityState(
            "light.kitchen",
            "on",
            JsonObject(mapOf("friendly_name" to JsonPrimitive("Kitchen light"))),
          ),
        "climate.hall" to
          EntityState(
            "climate.hall",
            "heat",
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Hall"),
                "current_temperature" to JsonPrimitive(20.5),
                "temperature" to JsonPrimitive(21.5),
                "hvac_action" to JsonPrimitive("heating"),
              ),
            ),
          ),
        "humidifier.bedroom" to
          EntityState(
            "humidifier.bedroom",
            "on",
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Bedroom"),
                "current_humidity" to JsonPrimitive(38),
                "humidity" to JsonPrimitive(45),
              ),
            ),
          ),
      ),
  )
}

private fun card(type: String, vararg extra: Pair<String, Any>) =
  entityCard(type, "light.kitchen", *extra)

private fun entityCard(type: String, entity: String, vararg extra: Pair<String, Any>) =
  CardConfig(
    type = type,
    raw =
      buildJsonObject {
        put("type", type)
        put("entity", entity)
        extra.forEach { (key, value) ->
          when (value) {
            is Boolean -> put(key, value)
            else -> put(key, value.toString())
          }
        }
      },
  )

private fun names(bytes: ByteArray): List<String> =
  RcDocumentCodec.decode(bytes, RcWireLimits()).namedVariables.map { it.name.removePrefix("USER:") }

private fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8)
