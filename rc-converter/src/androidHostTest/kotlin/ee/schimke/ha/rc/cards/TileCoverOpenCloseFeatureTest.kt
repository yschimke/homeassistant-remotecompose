package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaTileFeature
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The tile's `cover-open-close` feature ([TileContent.coverOpenClose]). Which buttons show and can
 * be tapped is bound in the document; this checks the commands, the captured-state fallback a
 * widget goes by, and that the tile doesn't re-encode for them.
 */
val TileCoverOpenCloseFeatureTest by testSuite {
  test("opens stops and closes the cover") {
    val commands = commands(cover("closed", 0))
    assertEquals(listOf("Open", "Stop", "Close"), commands.map { it.label })
    val services = commands.map { assertIs<HaAction.CallService>(it.action) }
    assertEquals(listOf("open_cover", "stop_cover", "close_cover"), services.map { it.service })
    assertTrue(services.all { it.domain == "cover" && it.entityId == "cover.garage_door" })
  }

  test("the captured state disables what ha does") {
    assertEquals(listOf(true, false, false), commands(cover("closed", 0)).map { it.enabledNow })
    assertEquals(listOf(false, false, true), commands(cover("open", 100)).map { it.enabledNow })
    assertEquals(listOf(false, true, true), commands(cover("opening", 40)).map { it.enabledNow })
    assertEquals(listOf(true, true, false), commands(cover("closing", 40)).map { it.enabledNow })
    // No position: the state decides.
    assertEquals(listOf(true, false, false), commands(cover("closed", null)).map { it.enabledNow })
    assertTrue(commands(cover("unavailable", null)).none { it.enabledNow })
  }

  test("an unsupported command is never enabled") {
    // Open and close only (1 + 2), moving: stop would be enabled, but the cover can't stop.
    val commands = commands(cover("opening", 40, features = 3))
    assertEquals(listOf(false, false, true), commands.map { it.enabledNow })
  }

  test("an assumed state cover keeps every supported command") {
    val optimistic =
      EntityState(
        "cover.garage_door",
        "open",
        JsonObject(
          mapOf(
            "supported_features" to JsonPrimitive(11),
            "assumed_state" to JsonPrimitive(true),
          ),
        ),
      )
    assertEquals(listOf(true, true, true), commands(optimistic).map { it.enabledNow })
    val gone =
      EntityState(
        "cover.garage_door",
        "unavailable",
        JsonObject(mapOf("assumed_state" to JsonPrimitive(true))),
      )
    assertTrue(commands(gone).none { it.enabledNow })
  }

  test("only covers have it") {
    assertNull(
      TileContent.coverOpenClose(EntityState("light.porch", "on", JsonObject(emptyMap()))),
    )
  }

  test("a tile with only cover open close does not bake") {
    val card =
      CardConfig(
        "tile",
        JsonObject(
          mapOf(
            "type" to JsonPrimitive("tile"),
            "entity" to JsonPrimitive("cover.garage_door"),
            "features" to
              JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("cover-open-close"))))),
            "features_position" to JsonPrimitive("inline"),
          ),
        ),
      )
    val entity = cover("closed", 0)
    assertIs<HaTileFeature.Commands>(TileContent.features(card, entity).single())
    assertFalse(TileContent.bakes(card, "cover.garage_door", entity))
  }
}

private fun cover(state: String, position: Int?, features: Int = 15) =
  EntityState(
    "cover.garage_door",
    state,
    JsonObject(
      buildMap {
        put("supported_features", JsonPrimitive(features))
        put("device_class", JsonPrimitive("garage"))
        if (position != null) put("current_position", JsonPrimitive(position))
      },
    ),
  )

private fun commands(entity: EntityState) =
  assertNotNull(TileContent.coverOpenClose(entity)).commands
