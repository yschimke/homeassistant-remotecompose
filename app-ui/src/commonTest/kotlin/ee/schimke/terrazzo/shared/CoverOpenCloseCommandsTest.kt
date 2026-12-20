package ee.schimke.terrazzo.shared

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class CoverOpenCloseCommandsTest {
  private val card =
    Json.decodeFromString<CardConfig>(
      """
      |{"type":"tile","entity":"cover.garage_door","name":"Garage Door","icon":"mdi:garage",
      |"features":[{"type":"cover-open-close"}],"features_position":"inline",
      |"tap_action":{"action":"more-info"}}
      """
        .trimMargin(),
    )

  private fun door(state: String, vararg attrs: Pair<String, Any>) =
    EntityState(
      "cover.garage_door",
      state,
      JsonObject(
        attrs.associate { (k, v) ->
          k to if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())
        },
      ),
    )

  @Test
  fun closedDoorOffersOpenOnly() {
    val commands = coverOpenCloseCommands(card, door("closed", "device_class" to "garage"))
    assertEquals(listOf("Open", "Stop", "Close"), commands.map { it.label })
    assertEquals(listOf(true, false, false), commands.map { it.enabled })
    assertEquals(listOf("open_cover", "stop_cover", "close_cover"), commands.map { it.service })
  }

  @Test
  fun followsSupportedFeaturesAndMotion() {
    // Open and close only (1 | 2): no stop button.
    val opening = coverOpenCloseCommands(card, door("opening", "supported_features" to 3))
    assertEquals(listOf("Open", "Close"), opening.map { it.label })
    assertEquals(listOf(false, true), opening.map { it.enabled })
    val unavailable = coverOpenCloseCommands(card, door("unavailable"))
    assertTrue(unavailable.none { it.enabled })
  }

  @Test
  fun noFeatureNoButtons() {
    val plain =
      Json.decodeFromString<CardConfig>("""{"type":"tile","entity":"cover.garage_door"}""")
    assertTrue(coverOpenCloseCommands(plain, door("closed")).isEmpty())
    val light =
      Json.decodeFromString<CardConfig>(
        """{"type":"tile","entity":"light.porch","features":[{"type":"cover-open-close"}]}""",
      )
    assertTrue(coverOpenCloseCommands(light, EntityState("light.porch", "on")).isEmpty())
  }
}
