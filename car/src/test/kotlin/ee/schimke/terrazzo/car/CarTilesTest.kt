package ee.schimke.terrazzo.car

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A dashboard as a car's tiles: what is on them, under which heading, and what a tap does. */
val CarTilesTest by testSuite {
  test("headings name the tiles below them through nested cards") {
    val groups =
      carGroups(
        view(
          """{"type":"heading","heading":"Hall"}""",
          """{"type":"grid","cards":[{"type":"tile","entity":"light.hall","name":"Hall lamp"}]}""",
          """{"type":"heading","heading":"Outside"}""",
          """{"type":"entities","entities":["sensor.out",{"entity":"cover.gate"}]}""",
        ),
        home(
          entity("light.hall", "on"),
          entity("sensor.out", "4.2", """{"unit_of_measurement":"°C"}"""),
          entity("cover.gate", "closed", """{"friendly_name":"Gate","device_class":"gate"}"""),
        ),
      )
    assertEquals(listOf("Hall", "Outside"), groups.map { it.title })
    val lamp = groups[0].tiles.single()
    assertEquals("Hall lamp", lamp.name)
    assertEquals("On", lamp.value)
    assertTrue(lamp.on)
    assertEquals(listOf("4.2 °C", "Closed"), groups[1].tiles.map { it.value })
    assertNull(groups[1].tiles[0].control)
  }

  test("an entity is shown once and pictures charts and missing ones not") {
    val groups =
      carGroups(
        view(
          """{"type":"tile","entity":"switch.fan"}""",
          """{"type":"button","entity":"switch.fan"}""",
          """{"type":"history-graph","entities":["sensor.power"]}""",
          """{"type":"picture-entity","entity":"camera.door"}""",
          """{"type":"tile","entity":"sensor.gone"}""",
        ),
        home(
          entity("switch.fan", "off"),
          entity("sensor.power", "3"),
          entity("camera.door", "idle"),
        ),
      )
    assertEquals(listOf("switch.fan"), groups.flatMap { it.tiles }.map { it.entityId })
  }

  test("a button says what it does rather than when it was pressed") {
    val groups =
      carGroups(
        view("""{"type":"entities","entities":["button.vent","script.leave","scene.film"]}"""),
        home(
          entity("button.vent", "2026-12-24T10:00:00+00:00"),
          entity("script.leave", "on"),
          entity("scene.film", "unknown"),
        ),
      )
    assertEquals(listOf("Press", "On", "Run"), groups.single().tiles.map { it.value })
  }

  test("conditions and visibility hold") {
    val condition = """[{"condition":"state","entity":"switch.away","state":"on"}]"""
    val config =
      view(
        """{"type":"conditional","conditions":$condition,"card":{"type":"tile","entity":"light.a"}}""",
        """{"type":"tile","entity":"light.b","visibility":$condition}""",
      )
    fun shown(away: String) =
      carGroups(
          config,
          home(entity("switch.away", away), entity("light.a", "on"), entity("light.b", "on")),
        )
        .flatMap { it.tiles }
        .map { it.entityId }
    assertEquals(emptyList(), shown("off"))
    assertEquals(listOf("light.a", "light.b"), shown("on"))
  }

  test("a card given a design is the card it wraps") {
    val groups =
      carGroups(
        view(
          """{"type":"custom:remote-compose-card","card":{"type":"tile","entity":"light.a"}}""",
        ),
        home(entity("light.a", "off")),
      )
    assertEquals("light.a", groups.single().tiles.single().entityId)
  }

  test("views are named only when there are several") {
    val config =
      dashboard(
        """{"views":[{"title":"Up","cards":[{"type":"tile","entity":"light.a"}]},
          {"title":"Down","cards":[{"type":"tile","entity":"light.b"}]}]}""",
      )
    val home = home(entity("light.a", "on"), entity("light.b", "on"))
    assertEquals(listOf("Up", "Down"), carGroups(config, home).map { it.title })
    assertEquals(
      listOf<String?>(null),
      carGroups(config.copy(views = config.views.take(1)), home).map { it.title },
    )
  }

  test("a tap does what the state calls for") {
    assertEquals("turn_off", control(entity("light.a", "on"))?.service)
    assertEquals("turn_on", control(entity("light.a", "off"))?.service)
    assertNull(control(entity("light.a", "on"))?.question)
    val blind = """{"device_class":"blind","supported_features":15}"""
    assertEquals("close_cover", control(entity("cover.b", "open", blind))?.service)
    assertEquals("open_cover", control(entity("cover.b", "closed", blind))?.service)
    assertEquals("stop_cover", control(entity("cover.b", "opening", blind))?.service)
    assertNull(control(entity("cover.b", "open", blind))?.question)
    assertNull(control(entity("cover.b", "closed", """{"supported_features":2}""")))
    assertEquals("turn_on", control(entity("scene.film", "unknown"))?.service)
    assertNull(control(entity("scene.film", "unknown"))?.question)
  }

  test("what opens the house or heats it asks first") {
    val garage = """{"device_class":"garage","supported_features":3}"""
    assertEquals("Open It?", control(entity("cover.g", "closed", garage))?.question)
    assertEquals("Press It?", control(entity("button.half_open", "unknown"))?.question)
    assertEquals("Run It?", control(entity("script.leave", "off"))?.question)
    assertEquals("Unlock It?", control(entity("lock.door", "locked"))?.question)
    assertEquals(
      "Turn off It?",
      control(entity("climate.hall", "heat", """{"supported_features":385}"""))?.question,
    )
    assertEquals(
      "Really?",
      control(
          entity("switch.pump", "on"),
          """{"tap_action":{"action":"toggle","confirmation":{"text":"Really?"}}}""",
        )
        ?.question,
    )
  }

  test("what a car may not or cannot do is only shown") {
    assertNull(control(entity("light.a", "unavailable")))
    assertNull(control(entity("lock.door", "locked", """{"code_format":"number"}""")))
    assertNull(control(entity("climate.hall", "heat", """{"supported_features":1}""")))
    assertNull(control(entity("alarm_control_panel.home", "armed_away")))
    assertNull(control(entity("media_player.tv", "playing")))
    assertNull(control(entity("light.a", "on"), """{"tap_action":{"action":"none"}}"""))
  }

  test("a long dashboard is read page by page") {
    fun tile(n: Int) = CarTile("light.$n", "$n", "On", "lightbulb", true)
    val groups = listOf(CarGroup("A", List(4, ::tile)), CarGroup("B", List(4) { tile(it + 4) }))
    fun names(page: Int) =
      carPage(groups, page, 4).groups.flatMap { group -> group.tiles.map { group.title + it.name } }
    // Three and the way on, twice, then the last two.
    assertEquals(listOf("A0", "A1", "A2"), names(0))
    assertEquals(listOf("A3", "B4", "B5"), names(1))
    assertEquals(listOf("B6", "B7"), names(2))
    assertTrue(carPage(groups, 1, 4).hasMore)
    assertFalse(carPage(groups, 2, 4).hasMore)
    assertEquals(8, carPage(groups, 0, 8).groups.sumOf { it.tiles.size })
    assertEquals(emptyList(), names(5))
  }
}

private val json = Json { ignoreUnknownKeys = true }

private fun entity(id: String, state: String, attributes: String = "{}") =
  EntityState(id, state, json.parseToJsonElement(attributes).jsonObject)

private fun home(vararg entities: EntityState) =
  HaSnapshot(states = entities.associateBy { it.entityId })

private fun dashboard(config: String) = json.decodeFromString<Dashboard>(config)

private fun view(vararg cards: String) =
  dashboard("""{"views":[{"sections":[{"cards":[${cards.joinToString(",")}]}]}]}""")

private fun control(entity: EntityState, config: String = "{}") =
  carControl(entity, "It", json.parseToJsonElement(config) as JsonObject, home(entity))
