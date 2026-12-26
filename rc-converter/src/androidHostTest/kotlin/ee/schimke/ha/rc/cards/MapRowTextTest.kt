package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a map card says under each name ([mapRowText]). */
val MapRowTextTest by testSuite {
  val cases =
    listOf(
      Triple("person.ann", "home", "51.5") to "Home",
      Triple("person.ann", "not_home", "51.5") to "Away",
      Triple("device_tracker.phone", "Work", "51.5") to "Work",
      Triple("person.ann", "home", "<redacted>") to "Home",
      Triple("person.ann", "unknown", "51.5") to "51.5, 51.5",
      Triple("person.ann", "unknown", "<redacted>") to null,
      Triple("zone.office", "2", "51.5") to "51.5, 51.5",
    )
  for ((entity, place) in cases) {
    val (id, state, position) = entity
    test("$id that is $state at $position says $place") {
      assertEquals("Name" to place, mapRowText(id, snapshot(id, state, position)))
    }
  }
}

private fun snapshot(id: String, state: String, position: String) =
  HaSnapshot(
    mapOf(
      id to
        EntityState(
          id,
          state,
          JsonObject(
            mapOf(
              "friendly_name" to JsonPrimitive("Name"),
              "latitude" to JsonPrimitive(position),
              "longitude" to JsonPrimitive(position),
            ),
          ),
        ),
    ),
  )
