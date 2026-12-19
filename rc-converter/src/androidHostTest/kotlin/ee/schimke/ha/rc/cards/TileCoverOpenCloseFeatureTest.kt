package ee.schimke.ha.rc.cards

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The tile's `cover-open-close` feature ([TileContent.coverOpenClose]). */
class TileCoverOpenCloseFeatureTest {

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

  private fun service(action: HaAction): String? = (action as? HaAction.CallService)?.service

  @Test
  fun aClosedCoverCanOpenAndStopButNotClose() {
    val feature = assertNotNull(TileContent.coverOpenClose(cover("closed", 0)))
    assertTrue(feature.showIcons)
    assertEquals(listOf("Open", "Stop", "Close"), feature.options.map { it.label })
    assertTrue(feature.options.none { it.selected })
    assertEquals(
      listOf("open_cover", "stop_cover", null),
      feature.options.map { service(it.action) },
    )
    val open = assertIs<HaAction.CallService>(feature.options[0].action)
    assertEquals("cover", open.domain)
    assertEquals("cover.garage_door", open.entityId)
  }

  @Test
  fun aFullyOpenOrOpeningCoverCannotOpen() {
    val open = assertNotNull(TileContent.coverOpenClose(cover("open", 100)))
    assertEquals(listOf(null, "stop_cover", "close_cover"), open.options.map { service(it.action) })
    val opening = assertNotNull(TileContent.coverOpenClose(cover("opening", 40)))
    assertEquals(
      listOf(null, "stop_cover", "close_cover"),
      opening.options.map { service(it.action) },
    )
  }

  @Test
  fun withoutAPositionTheStateDecides() {
    val closed = assertNotNull(TileContent.coverOpenClose(cover("closed", null)))
    assertEquals(
      listOf("open_cover", "stop_cover", null),
      closed.options.map { service(it.action) },
    )
  }

  @Test
  fun onlySupportedMovesAreDrawnAndAnUnavailableCoverDoesNothing() {
    // Open and close only (1 + 2): no stop button.
    val noStop = assertNotNull(TileContent.coverOpenClose(cover("closed", 0, features = 3)))
    assertEquals(listOf("Open", "Close"), noStop.options.map { it.label })
    val gone = assertNotNull(TileContent.coverOpenClose(cover("unavailable", null)))
    assertTrue(gone.options.all { it.action == HaAction.None })
    assertNull(TileContent.coverOpenClose(cover("closed", 0, features = 4)))
    assertNull(
      TileContent.coverOpenClose(EntityState("light.porch", "on", JsonObject(emptyMap()))),
    )
  }
}
