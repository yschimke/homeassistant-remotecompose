package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** What a statistics card asks the recorder for, and how the answer is laid out for its chart. */
val CardStatisticsTest by testSuite {
  test("a graph asks for its days and period") {
    val graph =
      assertNotNull(
        request(
          """{"type":"statistics-graph","entities":["sensor.a",{"entity":"grid:use"},"sensor.a"],
             "days_to_show":7,"period":"day","chart_type":"bar"}""",
        ),
      )
    assertEquals(listOf("sensor.a", "grid:use"), graph.ids)
    assertEquals(now - 7.days, graph.window(now, utc).start)
    assertEquals(StatisticsPeriod.Day, graph.periodFor(graph.window(now, utc)))
    assertTrue(graph.bars)
  }

  test("a graph without a period picks one for its length") {
    fun period(days: Int) =
      assertNotNull(
          request(
            """{"type":"statistics-graph","entities":["sensor.a"],"days_to_show":$days}""",
          ),
        )
        .let { it.periodFor(it.window(now, utc)) }
    assertEquals(StatisticsPeriod.Hour, period(3))
    assertEquals(StatisticsPeriod.Day, period(30))
    assertEquals(StatisticsPeriod.Month, period(365))
  }

  test("a statistic covers its calendar period") {
    assertEquals(
      "2026-06-01T00:00:00Z" to "$now",
      window("""{"calendar":{"period":"month"}}"""),
    )
    assertEquals(
      "2026-06-16T00:00:00Z" to "2026-06-17T00:00:00Z",
      window("""{"calendar":{"period":"day","offset":-1}}"""),
    )
    // Weeks start on Monday, as Home Assistant's do.
    assertEquals("2026-06-15T00:00:00Z" to "$now", window("""{"calendar":{"period":"week"}}"""))
    // Unless the card says otherwise.
    assertEquals(
      "2026-06-14T00:00:00Z" to "$now",
      window("""{"calendar":{"period":"week","first_weekday":"sun"}}"""),
    )
  }

  test("a statistic covers a rolling or fixed period") {
    assertEquals(
      "${now - 25.hours}" to "${now - 1.hours}",
      window("""{"rolling_window":{"duration":{"hours":24},"offset":{"hours":-1}}}"""),
    )
    assertEquals(
      "2026-01-01T00:00:00Z" to "2026-02-01T00:00:00Z",
      window("""{"fixed_period":{"start":"2026-01-01","end":"2026-02-01"}}"""),
    )
  }

  test("a period is said in words") {
    fun label(period: String) = statistic(period).span.label()
    assertEquals("This month", label("""{"calendar":{"period":"month"}}"""))
    assertEquals("Yesterday", label("""{"calendar":{"period":"day","offset":-1}}"""))
    assertEquals("All time", label("""{"fixed_period":{}}"""))
    assertEquals("Last 7 days", label("""{"rolling_window":{"duration":{"days":7}}}"""))
  }

  test("two cards of one entity have their own answers") {
    assertNotEquals(
      statistic("""{"calendar":{"period":"month"}}""").key,
      statistic("""{"calendar":{"period":"year"}}""").key,
    )
    assertNull(request("""{"type":"tile","entity":"sensor.a"}"""))
  }

  test("a day without statistics stays a gap") {
    val request = graph(""""days_to_show":3,"period":"day"""")
    val answer =
      cardStatistics(
        request,
        request.window(now, utc),
        mapOf(
          "sensor.a" to
            listOf(
              StatisticPoint(Instant.parse("2026-06-14T00:00:00Z"), mean = 1.0),
              StatisticPoint(Instant.parse("2026-06-17T00:00:00Z"), mean = 4.0),
            ),
        ),
        zone = utc,
      )
    assertEquals(
      listOf(1.0, null, null, 4.0),
      answer.buckets.getValue("sensor.a").map { it?.mean },
    )
    assertEquals("14 Jun", answer.axisLabel(0))
    assertEquals("Last 3 days · by day", statisticsRangeLabel(request, answer))
  }

  test("readings after the window are left out") {
    val request = statistic("""{"calendar":{"period":"day","offset":-1}}""")
    val hourly =
      (0 until 48).map {
        StatisticPoint(Instant.parse("2026-06-16T00:00:00Z") + it.hours, change = 1.0)
      }
    val answer =
      cardStatistics(request, request.window(now, utc), mapOf("sensor.e" to hourly), zone = utc)
    assertEquals(24.0, answer.buckets.getValue("sensor.e").sumOf { it?.change ?: 0.0 })
  }

  test("hourly readings add up to their own days") {
    val request = graph(""""days_to_show":2,"period":"day"""")
    val answer =
      cardStatistics(
        request,
        request.window(now, utc),
        mapOf(
          "sensor.a" to
            listOf("14T18", "15T00", "15T18", "16T11", "16T23", "17T01").mapIndexed { i, at ->
              StatisticPoint(Instant.parse("2026-06-$at:00:00Z"), change = (1 shl i).toDouble())
            },
        ),
        zone = utc,
      )
    assertEquals(
      listOf(6.0, 24.0, 32.0),
      answer.buckets.getValue("sensor.a").map { it?.change },
    )
  }

  test("an average counts every reading the same") {
    val request = statistic("""{"rolling_window":{"duration":{"days":3}}}""")
    val day = Instant.parse("2026-06-15T00:00:00Z")
    val readings =
      (0 until 24).map { StatisticPoint(day + it.hours, mean = 0.0) } +
        StatisticPoint(day + 30.hours, mean = 100.0)
    val answer =
      cardStatistics(request, request.window(now, utc), mapOf("sensor.e" to readings), zone = utc)
    assertEquals(4.0, answer.total?.mean)
  }

  test("a long window is merged into fewer buckets") {
    val request = graph(""""days_to_show":30,"period":"hour"""")
    val window = request.window(now, utc)
    val hourly =
      (0 until 30 * 24).map {
        StatisticPoint(
          window.start + it.hours,
          mean = 2.0,
          min = 1.0,
          max = it.toDouble(),
          change = 1.0,
        )
      }
    val answer = cardStatistics(request, window, mapOf("sensor.a" to hourly), zone = utc)
    val buckets = answer.buckets.getValue("sensor.a").filterNotNull()
    assertTrue(buckets.size <= MAX_STATISTICS_BUCKETS + 1, "${buckets.size} buckets")
    assertEquals(720.0, buckets.sumOf { it.change!! }, "every hour is counted once")
    assertEquals(719.0, buckets.maxOf { it.max!! })
    assertEquals(2.0, buckets.first().mean)
  }

  test("a snapshot answers from plain statistics when none was loaded for the card") {
    val request = graph(""""period":"hour"""")
    val point = StatisticPoint(now, mean = 3.0)
    assertNull(HaSnapshot().statisticsFor(request))
    assertEquals(
      listOf<StatisticPoint?>(point),
      HaSnapshot(statistics = mapOf("sensor.a" to listOf(point)))
        .statisticsFor(request)
        ?.buckets
        ?.get("sensor.a"),
    )
  }

  test("a nested card is asked for once") {
    val card = """{"type":"statistic","entity":"sensor.a","period":{"calendar":{"period":"day"}}}"""
    val dashboard = Json {
      ignoreUnknownKeys = true
    }
      .decodeFromString<Dashboard>(
        """{"views":[{"cards":[$card,{"type":"vertical-stack","cards":[$card]}]}]}""",
      )
    assertEquals(1, statisticsRequests(dashboard).size)
  }
}

private val now = Instant.parse("2026-06-17T10:30:00Z")

private val utc = TimeZone.UTC

private fun request(json: String) = statisticsRequest(Json.parseToJsonElement(json).jsonObject)

private fun statistic(period: String) =
  assertNotNull(
    request("""{"type":"statistic","entity":"sensor.e","stat_type":"change","period":$period}"""),
  )

private fun window(period: String) =
  statistic(period).window(now, utc).let { "${it.start}" to "${it.endInclusive}" }

private fun graph(json: String) =
  assertNotNull(request("""{"type":"statistics-graph","entities":["sensor.a"],$json}"""))
