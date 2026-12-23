package ee.schimke.terrazzo.dashboard

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HistoryPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MoreInfoHistoryTest {

  private fun at(minute: Long) = Instant.fromEpochMilliseconds(minute * 60_000L)

  private fun point(minute: Long, state: String) = HistoryPoint(at(minute), state)

  private fun state(minute: Long, value: String) =
    EntityState(entityId = "switch.boiler", state = value, lastUpdated = at(minute))

  @Test
  fun everyPushedStateStaysOnTheChart() {
    val fetched = listOf(point(0, "off"))
    // off → on → off while the sheet is open: the on run must survive the second change.
    val history =
      listOf(state(10, "on"), state(20, "off")).fold(fetched) { acc, s -> withLiveTail(acc, s) }

    assertEquals(listOf(point(0, "off"), point(10, "on"), point(20, "off")), history)
    assertEquals(2, changeCount(history))
    assertEquals(
      listOf("off" to 20 * 60_000L, "on" to 10 * 60_000L),
      timeInStates(history, endMs = 30 * 60_000L),
    )
  }

  @Test
  fun aStateNoNewerThanTheHistoryAddsNothing() {
    val fetched = listOf(point(0, "off"), point(10, "on"))

    assertEquals(fetched, withLiveTail(fetched, state(10, "on")))
    assertEquals(fetched, withLiveTail(fetched, state(5, "on")))
  }

  @Test
  fun anEmptyHistoryStaysEmpty() {
    // An entity the recorder excludes, last updated long before the window: no timeline from it.
    assertEquals(emptyList(), withLiveTail(emptyList(), state(-30 * 24 * 60, "on")))
  }

  @Test
  fun aValueThatNeverChangedIsHeldToNow() {
    val points = listOf(point(0, "21"))
    val end = at(60).toEpochMilliseconds()

    val series = numericSeries(points, end)

    assertEquals(listOf(at(0).toEpochMilliseconds() to 21f, end to 21f), series)
    assertTrue(isNumeric(points, series))
  }

  @Test
  fun aLineBreaksWhereItsValueIsMissing() {
    val line = listOf(0L to 19f, 10L to null, 20L to null, 30L to 18f, 40L to 18.5f)

    assertEquals(
      listOf(listOf(0L to 19f, 10L to 19f), listOf(30L to 18f, 40L to 18.5f)),
      line.unbrokenRuns(),
    )
  }

  @Test
  fun aPushedThermostatReadingJoinsTheChart() {
    val attributes = buildJsonObject {
      put("current_temperature", 20.5)
      put("friendly_name", "Hall")
    }
    val pushed = EntityState("climate.hall", "heat", attributes, at(5), at(20))

    val last = withLiveTail(listOf(point(0, "heat")), pushed).last()

    assertEquals(buildJsonObject { put("current_temperature", 20.5) }, last.attributes)
  }
}
