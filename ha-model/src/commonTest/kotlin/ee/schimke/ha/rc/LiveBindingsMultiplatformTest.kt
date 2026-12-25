package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

val LiveBindingsMultiplatformTest by testSuite {
  test("climate temperatures are float bindings") {
    val id = "climate.living_room"
    val attributes = buildJsonObject {
      put("current_temperature", 21.5)
      put("temperature", "22")
      put("hvac_action", "heating")
    }
    val snapshot = HaSnapshot(states = mapOf(id to EntityState(id, "heat", attributes)))
    val floats = cardSnapshotBindings(setOf(id), snapshot).floats
    assertEquals(21.5f, floats["$id.current_temperature"])
    assertEquals(22f, floats["$id.target_temperature"])
    // A missing set point (a thermostat switched off) is pushed as ABSENT, clearing the marker;
    // other domains publish no attribute floats.
    val noTarget = buildJsonObject { put("current_temperature", 19) }
    assertEquals(
      mapOf(
        "current_temperature" to 19f,
        "target_temperature" to HaLiveBindings.ABSENT,
        "current_humidity" to HaLiveBindings.ABSENT,
        "hvac_action_code" to HaLiveBindings.HVAC_ACTION_NONE.toFloat(),
        "preset_code" to HaLiveBindings.PRESET_NONE.toFloat(),
      ),
      HaLiveBindings.attributeFloats(id, noTarget),
    )
    assertEquals(emptyMap(), HaLiveBindings.attributeFloats("sensor.temp", attributes))
  }

  test("climate action and preset arrive as codes") {
    val id = "climate.upstairs"
    val nest = buildJsonObject {
      put("current_humidity", 57)
      put("hvac_action", "heating")
      put("preset_mode", "eco")
    }
    val floats = HaLiveBindings.attributeFloats(id, nest)
    assertEquals(57f, floats["current_humidity"])
    assertEquals(HaLiveBindings.HVAC_ACTION_HEATING.toFloat(), floats["hvac_action_code"])
    assertEquals(HaLiveBindings.PRESET_ECO.toFloat(), floats["preset_code"])
    // Wire keys: the codes are positions in these lists, which only ever grow at the end.
    assertEquals(
      listOf(0, 1, 2, 3, 4),
      listOf("", "off", "idle", "heating", "cooling").map(HaLiveBindings::hvacActionCode),
    )
    assertEquals(0, HaLiveBindings.hvacActionCode("warming up"))
    assertEquals(0, HaLiveBindings.presetCode(null))
    assertEquals(0, HaLiveBindings.presetCode("Vacation"))
  }

  test("cover state and position are bindings") {
    val id = "cover.garage"
    val attributes = buildJsonObject {
      put("current_position", 40)
      put("supported_features", 15)
    }
    val snapshot = HaSnapshot(states = mapOf(id to EntityState(id, "opening", attributes)))
    val bindings = cardSnapshotBindings(setOf(id), snapshot)
    assertEquals(HaLiveBindings.COVER_OPENING, bindings.ints["$id.state_int"])
    assertEquals(40f, bindings.floats["$id.current_position"])
    assertEquals(15f, bindings.floats["$id.supported_features"])
    // A door without position feedback still has a state; its position is pushed as ABSENT.
    assertEquals(
      mapOf(
        "current_position" to HaLiveBindings.ABSENT,
        "supported_features" to HaLiveBindings.ABSENT,
      ),
      HaLiveBindings.attributeFloats(id, buildJsonObject {}),
    )
    val keys =
      listOf("closed", "open", "opening", "closing", "unavailable", "unknown", "stopped").map {
        HaLiveBindings.stateInt(id, it)
      }
    assertEquals(listOf(0, 1, 2, 3, 4, 5, 5), keys)
  }

  testSuite("is on follows the active state converters bake") {
    val cases =
      mapOf(
        ("climate.living_room" to "heat") to true,
        ("climate.living_room" to "cool") to true,
        ("climate.living_room" to "heat_cool") to true,
        ("climate.living_room" to "off") to false,
        ("climate.living_room" to "unavailable") to false,
        ("cover.garage" to "open") to true,
        ("cover.garage" to "closed") to false,
        ("lock.front" to "locked") to true,
        ("media_player.tv" to "playing") to true,
        ("media_player.tv" to "paused") to false,
        ("light.kitchen" to "on") to true,
        ("switch.fan" to "off") to false,
        ("cover.garage" to "opening") to true,
        // No modelled active concept: falls back to the literal "on" or "open".
        ("sensor.temp" to "21.5") to false,
        ("scene.night" to "on") to true,
        ("valve.garden" to "open") to true,
        ("valve.garden" to "closed") to false,
      )
    for ((entity, expected) in cases) {
      test("${entity.first}: ${entity.second}") {
        val (id, state) = entity
        assertEquals(expected, HaLiveBindings.isOn(id, state))
        val snapshot = HaSnapshot(states = mapOf(id to EntityState(id, state)))
        assertEquals(
          expected,
          cardSnapshotBindings(setOf(id), snapshot).booleans["$id.is_on"],
        )
      }
    }
  }

  testSuite("decimal rounding matches authoring on every host") {
    val cases =
      mapOf(
        "1.005" to "1.01",
        "-1.005" to "-1.01",
        "9.999" to "10",
        "1e-3" to "0",
        "-0.001" to "0",
        "1e3" to "1000",
        "21.500" to "21.5",
        "21.xx" to NO_VALUE,
        "NaN" to "NaN",
        "Infinity" to "Infinity",
        "-Infinity" to "-Infinity",
        "1e-99999999999" to "1e-99999999999",
        "1e-2147483648" to "0",
        "1e99999999999" to "1e99999999999",
      )
    for ((input, expected) in cases) {
      test(input) {
        assertEquals(expected, formatValueWithUnit(input, null))
      }
    }
  }

  test("changed snapshots refresh formatted and numeric bindings") {
    fun snapshot(value: String) =
      HaSnapshot(
        states =
          mapOf(
            "sensor.temp" to
              EntityState(
                "sensor.temp",
                value,
                buildJsonObject { put("unit_of_measurement", "°C") },
              ),
          ),
      )
    val before = cardSnapshotBindings(setOf("sensor.temp"), snapshot("21.500"))
    val after = cardSnapshotBindings(setOf("sensor.temp"), snapshot("23.125"))
    assertEquals("21.5 °C", before.strings["sensor.temp.state"])
    assertEquals("23.1 °C", after.strings["sensor.temp.state"])
    assertEquals(23.125f, after.floats["sensor.temp.numeric_state"])
  }
}
