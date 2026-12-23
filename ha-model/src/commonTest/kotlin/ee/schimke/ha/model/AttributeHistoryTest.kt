package ee.schimke.ha.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class AttributeHistoryTest {
  private val start = Instant.fromEpochSeconds(1_000_000)
  private val end = start + 10.hours

  private fun point(hour: Int, state: String, vararg attributes: Pair<String, Any>) =
    HistoryPoint(
      start + hour.hours,
      state,
      JsonObject(
        attributes.associate { (key, value) ->
          key to if (value is Number) JsonPrimitive(value) else JsonPrimitive("$value")
        },
      ),
    )

  private fun chart(entityId: String, vararg points: HistoryPoint) =
    attributeHistory(entityId, points.toList(), "°C", end)

  @Test
  fun aThermostatChartsItsRoomAgainstItsTarget() {
    val history =
      assertNotNull(
        chart(
          "climate.hall",
          point(0, "heat", "current_temperature" to 19, "temperature" to 21),
          point(4, "heat", "current_temperature" to 20.5, "temperature" to 21),
        ),
      )

    assertEquals(listOf("Current", "Target"), history.lines.map { it.label })
    assertEquals(listOf(19f, 20.5f, 20.5f), history.lines[0].points.map { it.value })
    assertEquals(end, history.lines[0].points.last().ts, "the last reading holds until now")
    assertTrue(history.lines[1].setPoint)
    assertEquals("°C", history.unit)
  }

  @Test
  fun heatingIsTimedFromItsActions() {
    val history =
      assertNotNull(
        chart(
          "climate.hall",
          point(0, "heat", "current_temperature" to 19, "hvac_action" to "heating"),
          point(1, "heat", "current_temperature" to 19.5, "hvac_action" to "heating"),
          point(2, "heat", "current_temperature" to 20, "hvac_action" to "idle"),
          point(8, "heat", "current_temperature" to 19, "hvac_action" to "heating"),
        ),
      )

    val heating = history.activities.single()
    assertEquals("heating", heating.action)
    assertEquals(
      listOf(HistorySpan(start, start + 2.hours), HistorySpan(start + 8.hours, end)),
      heating.spans,
    )
    assertEquals(4.hours.inWholeMilliseconds, heating.totalMs)
  }

  @Test
  fun aThermostatThatWasUnavailableLeavesAGap() {
    val history =
      assertNotNull(
        chart(
          "climate.hall",
          point(0, "heat", "current_temperature" to 19),
          point(2, "unavailable"),
          point(3, "heat", "current_temperature" to 18),
        ),
      )

    assertEquals(listOf(19f, null, 18f, 18f), history.lines.single().points.map { it.value })
  }

  @Test
  fun aLightChartsItsBrightnessWithOffAsZero() {
    val history =
      assertNotNull(
        chart("light.desk", point(0, "off"), point(2, "on", "brightness" to 255), point(4, "off")),
      )

    assertTrue(history.percentage)
    assertEquals(listOf(0f, 100f, 0f, 0f), history.lines.single().points.map { it.value })
    assertEquals(20f, heldAverage(history.lines.single().points))
  }

  @Test
  fun anEntityWithoutThoseAttributesKeepsItsTimeline() {
    assertNull(chart("light.on_off", point(0, "off"), point(2, "on")))
    assertNull(chart("cover.gate", point(0, "closed"), point(2, "open")))
    assertNull(chart("switch.boiler", point(0, "off"), point(2, "on")))
    assertNull(chart("climate.hall"))
  }

  @Test
  fun onlyChartedAttributesAreKept() {
    val attributes =
      JsonObject(
        mapOf("temperature" to JsonPrimitive(21), "hvac_modes" to JsonPrimitive("heat, off")),
      )

    assertEquals(setOf("temperature"), historyAttributesOf("climate.hall", attributes).keys)
    assertTrue(historyAttributesOf("sensor.power", attributes).isEmpty())
  }
}
