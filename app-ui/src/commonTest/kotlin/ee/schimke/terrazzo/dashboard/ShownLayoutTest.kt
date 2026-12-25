package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.shared.dashboardGroups
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

/** What a dashboard's `visibility:` leaves of its layout. */
val ShownLayoutTest by testSuite {
  test("hidden cards and sections leave no trace") {
    val view = buildDashboardLayout(dashboard).shown(snapshot("locked")).views.single()
    assertNull(view.header)
    val section = view.sections.single()
    // Its place as configured, which pins and the agent name it by.
    assertEquals(2, section.index)
    assertEquals(listOf("light.hall"), section.cards.map { it.entity })
    // Pinning the section still takes every card.
    assertEquals(3, section.authoredCards.size)
    // A hidden heading card doesn't name the section.
    assertEquals("Section 3", resolveSectionHeading(section, section.index).title)
  }

  test("they return when their conditions hold") {
    val layout = buildDashboardLayout(dashboard)
    val fresh = layout.shown(snapshot("unlocked", hall = "on", width = 1400f)).views.single()
    assertEquals(listOf(0, 1, 2), fresh.sections.map { it.index })
    assertEquals(3, fresh.sections.last().cards.size)
  }

  test("an equal layout until something flips") {
    val layout = buildDashboardLayout(dashboard)
    val states = snapshot("locked")
    val other = states.copy(states = states.states + ("light.x" to EntityState("light.x", "on")))
    assertEquals(layout.shown(states), layout.shown(other))
  }

  test("the web pages groups follow the same conditions") {
    fun groups(snapshot: HaSnapshot) =
      dashboardGroups(dashboard.views.single(), "home", 0, snapshot)
    val group = groups(snapshot("locked")).single()
    assertNull(group.title)
    // The card keeps the key its place in the configuration gives it.
    assertEquals(1, group.cards.single().first.cardIndex)
    assertEquals(
      listOf("Alarm", "Desk", "Away"),
      groups(snapshot("unlocked", hall = "on", width = 1400f)).map { it.title },
    )
  }
}

private val dashboard = Json {
  ignoreUnknownKeys = true
}
  .decodeFromString<Dashboard>(
    """{"views":[{"type":"sections",
          "header":{"card":{"type":"markdown","content":"Hi",
            "visibility":[{"condition":"user","users":["someone"]}]}},
          "sections":[
            {"title":"Alarm","cards":[{"type":"tile","entity":"lock.front"}],
             "visibility":[{"condition":"state","entity":"lock.front","state":"unlocked"}]},
            {"title":"Desk","cards":[{"type":"tile","entity":"light.desk",
             "visibility":[{"condition":"screen","media_query":"(min-width: 1024px)"}]}]},
            {"cards":[
              {"type":"heading","heading":"Away",
               "visibility":[{"condition":"state","entity":"lock.front","state":"unlocked"}]},
              {"type":"tile","entity":"light.hall"},
              {"type":"tile","entity":"light.porch",
               "visibility":[{"condition":"state","entity":"light.hall","state":"on"}]}]}
          ]}]}""",
  )

private fun snapshot(lock: String, hall: String = "off", width: Float = 411f) =
  HaSnapshot(
    states =
      listOf(EntityState("lock.front", lock), EntityState("light.hall", hall)).associateBy {
        it.entityId
      },
    userId = "me",
    windowWidthDp = width,
  )

private val ee.schimke.ha.model.CardConfig.entity
  get() = (raw["entity"] as? kotlinx.serialization.json.JsonPrimitive)?.content
