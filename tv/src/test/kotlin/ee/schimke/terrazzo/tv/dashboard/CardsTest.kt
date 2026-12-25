package ee.schimke.terrazzo.tv.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.GridPlacement
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.SectionsGridLayout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json).jsonObject
  return CardConfig(raw.text("type")!!, raw)
}

private fun entity(id: String, state: String, attributes: String = "{}", changed: Long? = null) =
  EntityState(
    id,
    state,
    Json.parseToJsonElement(attributes).jsonObject,
    changed?.let(Instant::fromEpochSeconds),
  )

private fun home(vararg states: EntityState) = HaSnapshot(states.associateBy { it.entityId })

val CardsTest by testSuite {
  test("a navigate card leads to its dashboard and view") {
    assertEquals(Place("dashboard-rooms", "sleep"), leadsTo("/dashboard-rooms/sleep?x=1"))
    assertEquals(Place("dashboard-rooms", null), leadsTo("/dashboard-rooms"))
    assertEquals(Place(null, "0"), leadsTo("/lovelace/0"))
    assertEquals(Place("dashboard-rooms", "sleep"), leadsTo("sleep"))
  }

  test("other cards lead nowhere") {
    assertNull(leadsTo("/config/devices"))
    assertNull(cardDestination(card("""{"type":"tile"}"""), null, dashboards))
    val url = """{"type":"button","tap_action":{"action":"url","url_path":"https://x.example"}}"""
    assertNull(cardDestination(card(url), null, dashboards))
  }

  test("a card is named by its title or its entity") {
    val snapshot = home(entity("light.hall", "on", """{"friendly_name":"Hall light"}"""))
    assertEquals("Doors", cardTitle(card("""{"type":"entities","title":"Doors"}"""), snapshot))
    assertEquals(
      "Hall light",
      cardTitle(card("""{"type":"tile","entity":"light.hall"}"""), snapshot),
    )
  }

  test("a group is spoken as what is on it") {
    val snapshot =
      home(
        entity("light.hall", "on", """{"friendly_name":"Hall light"}"""),
        entity("light.porch", "on", """{"friendly_name":"Porch light"}"""),
      )
    val group =
      """{"type":"grid","cards":[{"type":"tile","entity":"light.hall"},""" +
        """{"type":"tile","entity":"light.porch"}]}"""
    assertEquals("Hall light, Porch light", cardSpokenName(card(group), snapshot))
    fun note(content: String) =
      cardSpokenName(card("""{"type":"markdown","content":"$content"}"""), snapshot)
    assertEquals("Energy", note("{% set a = 1 %}\\n## <ha-icon icon='x'></ha-icon> Energy\\nNow"))
    assertEquals("Open P2s detail", note("[Open P2s detail →](/dashboard-bambu/p2s)"))
    assertEquals("clock card", cardSpokenName(card("""{"type":"clock"}"""), snapshot))
  }

  test("locks and alarms are only shown") {
    val snapshot =
      home(
        entity("lock.front", "locked"),
        entity("alarm_control_panel.home", "disarmed"),
        entity("sensor.temperature", "20"),
        entity("light.gone", "unavailable"),
      )
    snapshot.states.keys.forEach { assertNull(entityControls(it, snapshot), it) }
  }

  test("a light has on off and brightness") {
    val on = home(entity("light.hall", "on", """{"brightness":128}"""))
    val controls = assertNotNull(entityControls("light.hall", on))
    assertEquals(listOf("On", "Off"), controls.primary.map { it.label })
    assertEquals(listOf(true, false), controls.primary.map { it.selected })
    assertEquals(
      listOf("30", "70"),
      controls.secondary.map { it.action!!.serviceData.text("brightness_pct") },
    )
    // Off, it has no brightness to change.
    val off = home(entity("light.hall", "off"))
    assertTrue(entityControls("light.hall", off)!!.secondary.isEmpty())
  }

  test("a cover offers only what it can do") {
    val controls = entityControls("cover.garage", home(entity("cover.garage", "closed")))!!.primary
    assertEquals(listOf("Open", "Stop", "Close"), controls.map { it.label })
    assertEquals("open_cover", controls[0].action!!.service)
    assertNull(controls[1].action)
    assertNull(controls[2].action)
  }

  test("the slideshow goes through every view and starts over") {
    var slide = Slide(0, 0)
    val views = listOf(2, 1)
    val seen =
      List(4) {
        slide = nextSlide(slide, views[slide.dashboard], views.size)
        slide.dashboard to slide.view
      }
    assertEquals(listOf(0 to 1, 1 to 0, 0 to 0, 0 to 1), seen)
    // One view: the same place, but a new turn.
    assertEquals(Slide(0, 0, 1), nextSlide(Slide(0, 0), 1, 1))
  }

  test("sections are drawn a row at a time") {
    fun grid(vararg placements: GridPlacement) =
      SectionsGridLayout(2, placements.toList(), 1000f, singleTrack = false)
    val rows =
      sectionRows(
        grid(
          GridPlacement(0, row = 0, column = 0, columnSpan = 1, rowSpan = 1),
          GridPlacement(1, row = 0, column = 1, columnSpan = 1, rowSpan = 1),
          GridPlacement(2, row = 1, column = 0, columnSpan = 2, rowSpan = 1),
        ),
      )
    assertEquals(listOf(listOf(0, 1), listOf(2)), rows.map { it.first })
    assertTrue(rows.all { (_, grid) -> grid.placements.all { it.row == 0 } })
    val spanning =
      grid(
        GridPlacement(0, row = 0, column = 0, columnSpan = 1, rowSpan = 2),
        GridPlacement(1, row = 0, column = 1, columnSpan = 1, rowSpan = 1),
      )
    assertEquals(listOf(listOf(0, 1)), sectionRows(spanning).map { it.first })
  }

  test("the last changes skip where the period began and dropouts") {
    fun at(second: Long, state: String) = HistoryPoint(Instant.fromEpochSeconds(second), state)
    val points =
      listOf(at(0, "off"), at(10, "on"), at(20, "unavailable"), at(30, "on"), at(40, "off"))
    // The live state is newer than the history that was read.
    val snapshot = home(entity("switch.pump", "on", """{"friendly_name":"Pump"}""", changed = 50))
    val changes = recentChanges(mapOf("switch.pump" to points), snapshot)
    assertEquals(listOf(50L, 40L, 10L), changes.map { it.at.epochSeconds })
    assertEquals(listOf("On", "Off", "On"), changes.map { it.state })
    assertEquals("Pump", changes.first().name)
    assertFalse(isReadings(points))
    assertTrue(isReadings(listOf(at(0, "20.1"), at(10, "unavailable"), at(20, "20.4"))))
  }
}

private val dashboards =
  listOf(DashboardSummary(null, "Overview"), DashboardSummary("dashboard-rooms", "Rooms"))

private fun leadsTo(path: String) =
  cardDestination(
    card("""{"type":"button","tap_action":{"action":"navigate","navigation_path":"$path"}}"""),
    "dashboard-rooms",
    dashboards,
  )
