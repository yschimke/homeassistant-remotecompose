package ee.schimke.terrazzo.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * The Security dashboard's garage tile, drawn as the built-in card because its `user:` design
 * couldn't load, keeps its `cover-open-close` buttons, and they run the cover's own services.
 */
@OptIn(ExperimentalTestApi::class)
val FallbackTileCoverFeaturesTest by testSuite {
  test("fallback tile keeps cover open close buttons") {
    runComposeUiTest {
      val card =
        Json.decodeFromString<CardConfig>(
          """
          |{"type":"tile","entity":"cover.garage_door","name":"Garage Door","icon":"mdi:garage",
          |"features":[{"type":"cover-open-close"}],"features_position":"inline",
          |"tap_action":{"action":"more-info"}}
          """
            .trimMargin(),
        )
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "cover.garage_door" to
                EntityState(
                  "cover.garage_door",
                  "closed",
                  JsonObject(mapOf("device_class" to JsonPrimitive("garage"))),
                ),
            ),
        )
      val calls = mutableListOf<String>()
      setContent {
        MaterialTheme {
          NativeCard(
            card,
            snapshot,
            onMoreInfo = {},
            onService = { domain, service, data ->
              calls += "$domain.$service ${data["entity_id"]?.jsonPrimitive?.content}"
            },
            toggle = {},
          )
        }
      }
      onNodeWithText("Garage Door").assertExists()
      onNodeWithText("Open").assertIsEnabled()
      onNodeWithText("Close").assertIsNotEnabled()
      onNodeWithText("Stop").assertIsNotEnabled()
      // A test-only fake: nothing here reaches a Home Assistant.
      onNodeWithText("Open").performClick()
      runOnIdle { assertEquals(listOf("cover.open_cover cover.garage_door"), calls) }
    }
  }
}
