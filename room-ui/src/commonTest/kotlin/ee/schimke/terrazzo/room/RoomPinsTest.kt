package ee.schimke.terrazzo.room

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val RoomPinsTest by testSuite {
  test("pins round trip") {
    val pins =
      listOf(
        RoomPin("6f1c0c1e-0000-4000-8000-000000000001", "https://ha.local", "climate.heater"),
        RoomPin("6f1c0c1e-0000-4000-8000-000000000002", "https://ha.local", "media_player.tv"),
      )
    assertEquals(pins, decodeRoomPins(encodeRoomPins(pins)))
  }

  test("nothing or garbage decodes to no pins") {
    assertEquals(emptyList(), decodeRoomPins(null))
    assertEquals(emptyList(), decodeRoomPins("not json"))
  }

  test("the nearest pin within reach names the room") {
    val placed = listOf("climate.heater" to 2.5f, "media_player.tv" to 1.2f, "light.hall" to 9f)
    assertEquals("media_player.tv", nearestPinnedEntity(placed))
  }

  test("pins out of reach name no room") {
    assertNull(nearestPinnedEntity(listOf("light.hall" to 9f)))
    assertNull(nearestPinnedEntity(emptyList()))
  }
}
