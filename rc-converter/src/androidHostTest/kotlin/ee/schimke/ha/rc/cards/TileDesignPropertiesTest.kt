package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The tile's generation properties: what picks its card design template. */
val TileDesignPropertiesTest by testSuite {
  test("values never change the properties") {
    val snapshot =
      snapshotOf(
        state("light.kitchen", "on", "friendly_name" to "Kitchen"),
        state("light.hall", "off"),
      )
    val kitchen = tile.designProperties(card("light.kitchen"), snapshot)
    assertEquals("domain=light", kitchen?.shape)
    assertEquals(kitchen, tile.designProperties(card("light.hall", "name" to "Hall"), snapshot))
  }

  test("properties carry what changes the tiles look") {
    val snapshot =
      snapshotOf(
        state("binary_sensor.door", "off", "device_class" to "door"),
        state("sensor.temp", "21", "device_class" to "temperature", "icon" to "MDI:Thermometer"),
        state("switch.fan", "on", "device_class" to "outlet"),
      )
    assertEquals(
      "device_class=door;domain=binary_sensor",
      tile.designProperties(card("binary_sensor.door"), snapshot)?.shape,
    )
    assertEquals(
      "device_class=temperature;domain=sensor;icon=mdi:thermometer",
      tile.designProperties(card("sensor.temp"), snapshot)?.shape,
    )
    // A switch's device_class doesn't change its tile, so it isn't a property.
    assertEquals("domain=switch", tile.designProperties(card("switch.fan"), snapshot)?.shape)
  }

  test("unmodelled tiles have no properties") {
    val snapshot = snapshotOf(state("light.kitchen"), state("climate.living", "heat"))
    assertNull(tile.designProperties(card("light.kitchen", "vertical" to "true"), snapshot))
    assertNull(tile.designProperties(card("climate.living"), snapshot))
    // Not loaded yet: the converter renders the missing entity.
    assertNull(tile.designProperties(card("light.unknown"), snapshot))
  }

  test("a state under the name is a property and its template has it") {
    val snapshot = snapshotOf(state("light.kitchen"))
    val properties =
      tile.designProperties(card("light.kitchen", "state_position" to "below"), snapshot)
    assertEquals("domain=light;state_position=below", properties?.shape)
    assertEquals(
      "below",
      tile.designTemplate(properties!!)?.card?.raw?.get("state_position")?.jsonPrimitive?.content,
    )
    assertEquals(
      "domain=light",
      tile.designProperties(card("light.kitchen", "state_position" to "end"), snapshot)?.shape,
    )
  }

  test("config icon is a property") {
    val snapshot = snapshotOf(state("light.kitchen"))
    assertEquals(
      "card_icon=mdi:lamp;domain=light",
      tile.designProperties(card("light.kitchen", "icon" to "mdi:lamp"), snapshot)?.shape,
    )
    val input =
      assertNotNull(tile.designTemplate(DesignProperties.parse("card_icon=mdi:lamp;domain=light")))
    assertEquals("mdi:lamp", input.card.raw["icon"]?.jsonPrimitive?.content)
  }

  test("template maps properties back onto a slot entity") {
    val input =
      assertNotNull(
        tile.designTemplate(
          DesignProperties.build {
            string("domain", "sensor")
            string("device_class", "temperature")
            string("icon", "mdi:thermometer")
          },
        ),
      )
    assertEquals("sensor.s0", input.card.raw["entity"]?.jsonPrimitive?.content)
    val entity = assertNotNull(input.snapshot.states["sensor.s0"])
    assertEquals("temperature", entity.attributes["device_class"]?.jsonPrimitive?.content)
    assertEquals("mdi:thermometer", entity.attributes["icon"]?.jsonPrimitive?.content)
    // Round trip: the template's own properties are the ones it was built from.
    assertEquals(
      "device_class=temperature;domain=sensor;icon=mdi:thermometer",
      tile.designProperties(input.card, input.snapshot)?.shape,
    )
  }

  test("a metered sensor carries its unit never its value") {
    val reading = arrayOf("device_class" to "temperature", "unit_of_measurement" to "°F")
    val warm = snapshotOf(state("sensor.porch", "71.6", *reading))
    val offline = snapshotOf(state("sensor.porch", "unavailable", *reading))
    val shape = "device_class=temperature;domain=sensor;unit=°F"
    assertEquals(shape, tile.designProperties(card("sensor.porch"), warm)?.shape)
    // The glyph is decided from attributes, so an unavailable sensor keys the same template.
    assertEquals(shape, tile.designProperties(card("sensor.porch"), offline)?.shape)
    // An unclassified reading, or an energy total, draws no glyph: its unit is no property.
    val plain = snapshotOf(state("sensor.count", "3", "unit_of_measurement" to "items"))
    assertEquals("domain=sensor", tile.designProperties(card("sensor.count"), plain)?.shape)
    val energy =
      snapshotOf(
        state("sensor.meter", "12", "device_class" to "energy", "unit_of_measurement" to "kWh"),
      )
    assertEquals(
      "device_class=energy;domain=sensor",
      tile.designProperties(card("sensor.meter"), energy)?.shape,
    )
  }

  test("the template slot carries the unit") {
    val properties = DesignProperties.parse("device_class=temperature;domain=sensor;unit=°F")
    val input = assertNotNull(tile.designTemplate(properties))
    val entity = assertNotNull(input.snapshot.states["sensor.s0"])
    assertEquals("°F", entity.attributes["unit_of_measurement"]?.jsonPrimitive?.content)
    assertEquals(properties, tile.designProperties(input.card, input.snapshot))
  }

  testSuite("unavailable meter reads the same from either path") {
    for (value in listOf("unavailable", "unknown", "21.5")) {
      test(value) {
        val sensor =
          state(
            "sensor.temp",
            value,
            "device_class" to "temperature",
            "unit_of_measurement" to "°C",
          )
        val snapshot = snapshotOf(sensor)
        val pushed =
          tile.designBindings(card("sensor.temp"), snapshot)?.floats?.get("sensor.s0.numeric_state")
        assertEquals(pushed, tile.meterSeed(sensor), "state $value")
      }
    }
  }

  test("a configured colour is a property") {
    val snapshot = snapshotOf(state("binary_sensor.boiler", "on", "device_class" to "running"))
    val properties =
      assertNotNull(tile.designProperties(card("binary_sensor.boiler", "color" to "red"), snapshot))
    assertEquals("color=red;device_class=running;domain=binary_sensor", properties.shape)
    val input = assertNotNull(tile.designTemplate(properties))
    assertEquals("red", input.card.raw["color"]?.jsonPrimitive?.content)
    assertEquals(properties, tile.designProperties(input.card, input.snapshot))
  }

  test("a state glyph keys the tile and round trips") {
    val up = snapshotOf(state("sun.sun", "above_horizon"))
    val down = snapshotOf(state("sun.sun", "below_horizon"))
    val day = assertNotNull(tile.designProperties(card("sun.sun"), up))
    val night = assertNotNull(tile.designProperties(card("sun.sun"), down))
    assertEquals("domain=sun;state_icon=white-balance-sunny", day.shape)
    // Sunset changes the glyph, so the key: the host fetches the night template.
    assertEquals("domain=sun;state_icon=weather-night", night.shape)
    for (properties in listOf(day, night)) {
      val input = assertNotNull(tile.designTemplate(properties))
      assertEquals(properties, tile.designProperties(input.card, input.snapshot))
    }
  }

  test("a card icon fixes the state glyph") {
    val snapshot = snapshotOf(state("sun.sun", "below_horizon"))
    assertEquals(
      "domain=sun;state_icon=white-balance-sunny",
      tile.designProperties(card("sun.sun", "icon" to "mdi:white-balance-sunny"), snapshot)?.shape,
    )
  }

  test("state glyph domains are modelled") {
    val snapshot =
      snapshotOf(
        state("person.yuri", "home"),
        state("device_tracker.phone", "not_home"),
        state("update.core", "on"),
        state("cover.garage", "closed", "device_class" to "garage"),
        state("alarm_control_panel.home", "disarmed"),
        state("event.doorbell", "2026-10-25T10:00:00+00:00", "device_class" to "doorbell"),
        state("button.restart", "unknown"),
      )
    for (id in snapshot.states.keys) {
      val properties = assertNotNull(tile.designProperties(card(id), snapshot), id)
      val input = assertNotNull(tile.designTemplate(properties), id)
      assertEquals(properties, tile.designProperties(input.card, input.snapshot), id)
    }
    assertEquals(
      "device_class=garage",
      tile.designProperties(card("cover.garage"), snapshot)?.shape?.split(';')?.first(),
    )
  }
}

private val tile = TileCardConverter()

private fun card(entity: String, vararg extra: Pair<String, String>) =
  CardConfig(
    type = "tile",
    raw =
      buildJsonObject {
        put("type", "tile")
        put("entity", entity)
        for ((k, v) in extra) put(k, v)
      },
  )

private fun snapshotOf(vararg states: EntityState) =
  HaSnapshot(states = states.associateBy { it.entityId })

private fun state(id: String, value: String = "on", vararg attrs: Pair<String, String>) =
  EntityState(id, value, JsonObject(attrs.associate { (k, v) -> k to JsonPrimitive(v) }))
