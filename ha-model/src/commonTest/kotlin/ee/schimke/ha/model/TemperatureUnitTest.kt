package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

val TemperatureUnitTest by testSuite {
  test("the unit system applies when the entity has no unit") {
    assertEquals("°F", HaSnapshot(temperatureUnit = "°F").temperatureUnitFor(climate()))
  }

  test("the entitys own unit wins") {
    val snapshot = HaSnapshot(temperatureUnit = "°F")
    assertEquals("°C", snapshot.temperatureUnitFor(climate("temperature_unit" to "°C")))
    assertEquals("°C", snapshot.temperatureUnitFor(climate("unit_of_measurement" to "°C")))
  }

  test("celsius without any unit") {
    assertEquals("°C", HaSnapshot().temperatureUnitFor(climate()))
    assertEquals("°C", HaSnapshot().temperatureUnitFor(null))
  }
}

private fun climate(vararg attrs: Pair<String, String>) =
  EntityState(
    "climate.hall",
    "heat",
    JsonObject(attrs.associate { (key, value) -> key to JsonPrimitive(value) }),
  )
