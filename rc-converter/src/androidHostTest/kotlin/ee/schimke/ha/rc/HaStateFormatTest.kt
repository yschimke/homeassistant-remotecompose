package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import kotlin.test.assertEquals
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import tech.units.indriya.unit.Units

val HaStateFormatTest by testSuite {
  test("trims trailing zeros for numeric state") {
    val state = EntityState("sensor.fast_com_download", "73.0000")

    assertEquals("73", formatState(state))
  }

  test("trims trailing zeros and keeps unit") {
    val state =
      EntityState(
        "sensor.fast_com_download",
        "73.1200",
        attributes = buildJsonObject { put("unit_of_measurement", "Mbit/s") },
      )

    assertEquals("73.12 Mbit/s", formatState(state))
  }

  test("rounds long decimals to two places") {
    val state =
      EntityState(
        "sensor.fast_com_download",
        "73.1299",
        attributes = buildJsonObject { put("unit_of_measurement", "Mbit/s") },
      )

    assertEquals("73.13 Mbit/s", formatState(state))
  }

  test("shows no value for a masked fraction") {
    val state =
      EntityState(
        "sensor.home_download",
        "551.XXXXXXXXXXXX",
        attributes = buildJsonObject { put("unit_of_measurement", "Mbit/s") },
      )

    // A redacted reading is not "551": never invent the digits (design principle 7).
    assertEquals(NO_VALUE, formatState(state))
  }

  test("keeps whole number hundreds intact") {
    val state = EntityState("sensor.battery", "100")

    assertEquals("100", formatState(state))
  }

  test("numeric state includes HA-provided celsius unit") {
    val entity =
      EntityState(
        entityId = "sensor.living_room_temperature",
        state = "21.7",
        attributes = buildJsonObject { put("unit_of_measurement", "°C") },
      )

    assertEquals("21.7 °C", formatState(entity))
  }

  test("numeric state includes HA-provided fahrenheit unit") {
    val entity =
      EntityState(
        entityId = "sensor.attic_temperature",
        state = "71.1",
        attributes = buildJsonObject { put("unit_of_measurement", "°F") },
      )

    assertEquals("71.1 °F", formatState(entity))
  }

  test("indriya celsius unit uses single-codepoint symbol") {
    assertEquals("℃", Units.CELSIUS.symbol)
  }

  test("value and unit formatter normalizes spacing") {
    assertEquals("21 °C", formatValueWithUnit("21", "°C"))
    assertEquals("21 °F", formatValueWithUnit("21", "  °F  "))
  }

  test("value and unit formatter normalizes numeric values") {
    assertEquals("73.13 Mbit/s", formatValueWithUnit("73.1299", "Mbit/s"))
    assertEquals(NO_VALUE, formatValueWithUnit("551.XXXXXXXXXXXX", "Mbit/s"))
  }

  test("formatter works with units provided by indriya") {
    assertEquals("21 ℃", formatValueWithUnit("21", Units.CELSIUS.symbol))
  }
}
