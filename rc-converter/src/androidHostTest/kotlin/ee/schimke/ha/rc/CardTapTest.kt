package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.MESSAGE_CARD_TYPE
import ee.schimke.ha.rc.cards.UnsupportedCardConverter
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val CardTapTest by testSuite {
  test("a Markdown card shows the entities its template reads") {
    val details =
      shown(
        """{"type":"markdown","title":"Boiler","content":"{% set s = states('sensor.boiler') %}{{ s }} {{ states.switch.pump.state }} 'not.an_entity'"}""",
      )
    assertEquals("Boiler", details.title)
    assertEquals(listOf("sensor.boiler", "switch.pump"), details.entityIds)
    assertEquals("/history?entity_id=sensor.boiler,switch.pump", details.historyPath)
  }

  test("a history graph shows its series, its names and its hours") {
    val details =
      shown(
        """{"type":"history-graph","hours_to_show":48,"entities":[{"entity":"sensor.boiler","name":"Flow"},"switch.pump"]}""",
      )
    assertEquals(
      listOf(CardSeries("sensor.boiler", "Flow"), CardSeries("switch.pump", "Pump")),
      details.series,
    )
    assertEquals(48, details.hours)
    assertEquals("Flow, Pump", details.title)
  }

  test("a card's own tap_action comes first") {
    assertEquals(
      CardTap.Run(HaAction.Navigate("/lovelace/heating")),
      tap(
        """{"type":"markdown","content":"{{ states('sensor.boiler') }}","tap_action":{"action":"navigate","navigation_path":"/lovelace/heating"}}""",
      ),
    )
  }

  test("a card that asks for no action has none") {
    assertNull(
      tap(
        """{"type":"markdown","content":"{{ states('sensor.boiler') }}","tap_action":{"action":"none"}}""",
      ),
    )
  }

  test("a card with no entity has none") {
    assertNull(tap("""{"type":"clock"}"""))
    assertNull(tap("""{"type":"heading","heading":"Rooms"}"""))
    assertNull(tap("""{"type":"markdown","content":"Hello at 10.30"}"""))
  }

  test("an action's target is not on the card") {
    val details =
      shown(
        """{"type":"glance","entities":[{"entity":"sensor.boiler","tap_action":{"action":"toggle","entity":"switch.pump"}}]}""",
      )
    assertEquals(listOf("sensor.boiler"), details.entityIds)
  }

  test("a stack shows what is in it, without what its conditions hide") {
    val details =
      shown(
        """{"type":"vertical-stack","cards":[
          {"type":"tile","entity":"sensor.boiler"},
          {"type":"conditional","conditions":[{"entity":"switch.pump","state":"off"}],
           "card":{"type":"tile","entity":"switch.pump"}},
          {"type":"gauge","entity":"climate.hall"}]}""",
      )
    assertEquals(listOf("sensor.boiler", "climate.hall"), details.entityIds)
  }

  test("a card hidden in a stack isn't in its details") {
    val details =
      shown(
        """{"type":"grid","cards":[
          {"type":"tile","entity":"sensor.boiler"},
          {"type":"tile","entity":"switch.pump",
           "visibility":[{"condition":"state","entity":"switch.pump","state":"off"}]}]}""",
      )
    assertEquals(listOf("sensor.boiler"), details.entityIds)
  }

  test("an entity filter in a stack adds only the rows it shows") {
    val details =
      shown(
        """{"type":"vertical-stack","cards":[
          {"type":"tile","entity":"climate.hall"},
          {"type":"entity-filter","entities":["sensor.boiler","switch.pump"],
           "state_filter":["Heating"]}]}""",
      )
    assertEquals(listOf("climate.hall", "sensor.boiler"), details.entityIds)
  }

  test("a Remote Compose card shows its inner card's") {
    val details =
      shown(
        """{"type":"custom:remote-compose-card","design_id":"pack:thermostat-controls-round","card":{"type":"thermostat","entity":"climate.hall"}}""",
      )
    assertEquals(listOf("climate.hall"), details.entityIds)
  }

  test("an area card goes where it says") {
    assertEquals(
      CardTap.Run(HaAction.Navigate("/lovelace/hall")),
      tap("""{"type":"area","area":"hall","navigation_path":"/lovelace/hall"}"""),
    )
  }

  // A converter for a new kind of card fails here until it has a tap, or a reason for none.
  for (type in defaultRegistry().supported().sorted()) {
    test("a tap on a $type card") {
      if (type in NOTHING_TO_OPEN) return@test
      val config = SAMPLES[type] ?: """"entity":"sensor.boiler""""
      assertNotNull(tap("""{"type":"$type",$config}"""))
    }
  }
}

/** A clock, a web page, a message to send and a card we can't draw have no entity to open. */
private val NOTHING_TO_OPEN =
  setOf(CardTypes.CLOCK, CardTypes.IFRAME, MESSAGE_CARD_TYPE, UnsupportedCardConverter().cardType)

private const val LIST = """"entities":["sensor.boiler","climate.hall"]"""

private const val PRINTER = """"printer":"p1s""""

/** What names the entities, for the cards that don't have one `entity`. */
private val SAMPLES =
  mapOf(
    CardTypes.ENTITIES to LIST,
    CardTypes.GLANCE to LIST,
    CardTypes.HISTORY_GRAPH to LIST,
    CardTypes.STATISTICS_GRAPH to LIST,
    CardTypes.LOGBOOK to LIST,
    CardTypes.MAP to LIST,
    CardTypes.CALENDAR to LIST,
    CardTypes.AREA to LIST,
    CardTypes.PICTURE_GLANCE to LIST,
    CardTypes.ENTITY_FILTER to """$LIST,"state_filter":["Heating"]""",
    CardTypes.HEADING to
      """"heading":"Boiler","badges":[{"type":"entity","entity":"sensor.boiler"}]""",
    CardTypes.MARKDOWN to """"content":"{{ states('sensor.boiler') }}"""",
    CardTypes.PICTURE to
      """"image":"/a.png","tap_action":{"action":"navigate","navigation_path":"/a"}""",
    CardTypes.PICTURE_ELEMENTS to
      """"image":"/a.png","elements":[{"type":"state-icon","entity":"sensor.boiler"}]""",
    CardTypes.VERTICAL_STACK to """"cards":[{"type":"tile","entity":"sensor.boiler"}]""",
    CardTypes.HORIZONTAL_STACK to """"cards":[{"type":"tile","entity":"sensor.boiler"}]""",
    CardTypes.GRID to """"cards":[{"type":"tile","entity":"sensor.boiler"}]""",
    CardTypes.CONDITIONAL to
      """"conditions":[{"entity":"switch.pump","state":"on"}],"card":{"type":"tile","entity":"switch.pump"}""",
    "custom:remote-compose-card" to """"card":{"type":"tile","entity":"sensor.boiler"}""",
  ) +
    defaultRegistry()
      .supported()
      .filter { it.startsWith("custom:ha-bambulab") }
      .map { it to PRINTER }

private fun tap(json: String): CardTap? = cardTap(card(json), home)

private fun shown(json: String): CardDetails = assertIs<CardTap.Show>(tap(json)).details

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json).jsonObject
  return CardConfig(raw.getValue("type").jsonPrimitive.content, raw)
}

private val home =
  HaSnapshot(
    listOf(
        EntityState("sensor.boiler", "Heating"),
        EntityState(
          "switch.pump",
          "on",
          JsonObject(mapOf("friendly_name" to JsonPrimitive("Pump"))),
        ),
        EntityState("climate.hall", "heat"),
        EntityState("sensor.p1s_print_status", "running"),
        EntityState("sensor.p1s_bed_temperature", "60"),
        EntityState("sensor.p1s_ams_1_tray_1", "PLA"),
      )
      .associateBy { it.entityId },
  )
