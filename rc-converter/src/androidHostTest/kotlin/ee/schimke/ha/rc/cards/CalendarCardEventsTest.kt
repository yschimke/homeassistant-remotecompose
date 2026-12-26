package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A calendar card's events, from the lists the host reads. */
val CalendarCardEventsTest by testSuite {
  test("the events of every calendar, soonest first") {
    val data = calendarData(card(""), snapshot)
    assertEquals(
      listOf("Sat 26 Dec 11:13" to "Swim", "Sun 27 Dec" to "Holiday", "Mon 28 Dec 09:00" to "Work"),
      data.events.map { it.whenLabel to it.summary },
    )
    assertEquals("Next 7 days", data.rangeLabel)
  }

  test("a day view says today") {
    assertEquals(
      "Today",
      calendarData(card(""","initial_view":"dayGridDay""""), snapshot).rangeLabel,
    )
  }
}

private fun card(more: String): CardConfig {
  val raw: JsonObject =
    Json.parseToJsonElement(
        """{"type":"calendar","entities":["calendar.a","calendar.b"]$more}""",
      )
      .jsonObject
  return CardConfig(type = raw.getValue("type").jsonPrimitive.content, raw = raw)
}

private val snapshot =
  HaSnapshot(
    states = listOf("calendar.a", "calendar.b").associateWith { EntityState(it, "off") },
    listItems =
      mapOf(
        "calendar.a" to
          events(
            """{"summary":"Swim","start":"2026-12-26T11:13:06.202815"}""",
            """{"summary":"Work","start":"2026-12-28T09:00"}""",
          ),
        "calendar.b" to events("""{"summary":"Holiday","start":"2026-12-27"}"""),
      ),
  )

private fun events(vararg events: String): JsonArray =
  Json.decodeFromString(events.joinToString(",", "[", "]"))
