package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.StatisticInfo
import ee.schimke.ha.model.StatisticPoint
import ee.schimke.ha.model.StatisticsPeriod
import ee.schimke.ha.model.statisticsRequest
import ee.schimke.ha.rc.components.statisticsAxis
import ee.schimke.ha.rc.components.statisticsChartBindings
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** What the statistics cards draw from the recorder's answer: series, axes, totals and words. */
val StatisticsChartTest by testSuite {
  test("a meter is what it counted and a gap stays a gap") {
    val card = graph("\"sensor.grid\"", ""","chart_type":"bar"""")
    val data =
      statisticsChart(
        card,
        snapshot(
          card,
          mapOf("sensor.grid" to changes(20.0, null, 31.4)),
          mapOf("sensor.grid" to "kWh"),
        ),
      )
    val series = data.series.single()
    assertEquals(listOf(20f, null, 31.4f), series.values)
    assertEquals("51.4 kWh", series.summary)
    assertEquals(0f, data.axes.single().min)
    assertEquals("Last 30 days · by day", data.rangeLabel)
    assertEquals(listOf("1 Jun", "2 Jun", "3 Jun"), data.timeLabels)
  }

  test("a measurement is its mean over its range") {
    val card = graph("\"sensor.out\"")
    val data =
      statisticsChart(
        card,
        snapshot(card, mapOf("sensor.out" to means(10.0, 12.0)), mapOf("sensor.out" to "°C")),
      )
    val series = data.series.single()
    assertEquals(listOf<Float?>(10f, 12f), series.values)
    assertEquals(listOf<Float?>(9f, 11f), series.low)
    assertEquals(listOf<Float?>(12f, 14f), series.high)
    assertEquals("avg 11 °C · 9 – 14", series.summary)
    assertTrue(data.axes.single().min > 0f, "a temperature's scale need not start at zero")
  }

  test("each unit has its own axis") {
    val card = graph("\"sensor.grid\",\"sensor.out\",\"solar:made\"")
    val data =
      statisticsChart(
        card,
        snapshot(
          card,
          mapOf(
            "sensor.grid" to changes(1.0, 2.0),
            "sensor.out" to means(3.0, 4.0),
            "solar:made" to changes(5.0, 6.0),
          ),
          mapOf("sensor.grid" to "kWh", "sensor.out" to "°C", "solar:made" to "kWh"),
        ),
      )
    assertEquals(listOf(0, 1, 0), data.series.map { it.axis })
    assertEquals(3, data.series.map { it.color }.distinct().size)
  }

  testSuite("stacked bars stand on each other") {
    for (config in
      listOf(""","chart_type":"bar","stack":true""", ""","chart_type":"bar-stack"""")) {
      test(config) {
        val card = graph("\"sensor.a\",\"sensor.b\"", config)
        val data =
          statisticsChart(
            card,
            snapshot(
              card,
              mapOf("sensor.a" to changes(3.0, 1.0), "sensor.b" to changes(2.0, -1.0)),
              mapOf("sensor.a" to "kWh", "sensor.b" to "kWh"),
            ),
          )
        assertTrue(data.stacked)
        assertEquals(listOf<Float?>(3f, -1f), data.series[1].low)
        assertEquals(listOf<Float?>(5f, 0f), data.series[1].high)
        assertTrue(data.axes.single().let { it.min <= -1f && it.min + it.span >= 5f })
      }
    }
  }

  test("a stacked line follows negative values down") {
    val card = graph("\"sensor.a\",\"sensor.b\"", ""","chart_type":"line-stack"""")
    val data =
      statisticsChart(
        card,
        snapshot(
          card,
          mapOf("sensor.a" to changes(-3.0, 1.0, null), "sensor.b" to changes(-2.0, 4.0, 1.0)),
          mapOf("sensor.a" to "kWh", "sensor.b" to "kWh"),
        ),
      )
    assertEquals(listOf(-3f, 1f, null), data.series[0].values)
    assertEquals(listOf<Float?>(-5f, 5f, 1f), data.series[1].values)
  }

  test("a rows own colour keeps the card off the template") {
    fun properties(row: String) =
      graph(row).let {
        StatisticsGraphCardConverter()
          .designProperties(
            it,
            snapshot(it, mapOf("sensor.out" to means(1.0, 2.0)), mapOf("sensor.out" to "°C")),
          )
      }
    assertNotNull(properties("""{"entity":"sensor.out","name":"Garden"}"""))
    assertNull(properties("""{"entity":"sensor.out","color":"red"}"""))
  }

  test("configured types names and colours are followed") {
    val card =
      graph(
        """{"entity":"sensor.out","name":"Garden","color":"red"}""",
        ""","stat_types":["min","max"],"hide_legend":true""",
      )
    val data =
      statisticsChart(
        card,
        snapshot(card, mapOf("sensor.out" to means(10.0, 12.0)), mapOf("sensor.out" to "°C")),
      )
    assertEquals(listOf("Garden · min", "Garden · max"), data.series.map { it.name })
    assertEquals(listOf("lowest 9 °C", "highest 14 °C"), data.series.map { it.summary })
    assertEquals(1, data.series.map { it.color }.distinct().size)
    assertEquals(false, data.showLegend)
  }

  test("an axis has round lines around its values") {
    assertEquals(
      listOf("0", "12", "24", "36", "48"),
      statisticsAxis(listOf(17f, 41f), fromZero = true).labels,
    )
    assertEquals(
      listOf("0", "0.8", "1.6", "2.4", "3.2"),
      statisticsAxis(listOf(0.5f, 3.1f), fromZero = true).labels,
    )
    assertEquals(
      listOf("0", "0.5k", "1.0k", "1.5k", "2.0k"),
      statisticsAxis(listOf(1900f), fromZero = true).labels,
    )
    assertEquals(
      listOf("0", "250", "500", "750", "1000"),
      statisticsAxis(listOf(900f), fromZero = true).labels,
    )
    for (values in listOf(listOf(21.3f), listOf(-3f, 4f), listOf(1e6f, 1.2e6f), emptyList())) {
      val axis = statisticsAxis(values, fromZero = false)
      assertTrue(axis.span > 0f)
      assertTrue(values.all { it >= axis.min && it <= axis.min + axis.span }, "$values in $axis")
    }
  }

  test("a statistic card reads home assistants period object") {
    val card =
      card(
        """{"type":"statistic","entity":"sensor.grid","stat_type":"change",
           "period":{"calendar":{"period":"month"}}}""",
      )
    val points = mapOf("sensor.grid" to changes(20.0, 10.0, 12.5))
    val units = mapOf("sensor.grid" to "kWh")
    val converter = StatisticCardConverter()
    val summed = converter.designBindings(card, snapshot(card, points, units))
    assertEquals("42.5", summed.strings["sensor.s0.statistic"], "added up from the points")
    assertEquals("This month", summed.strings["card.period"])
    val total = StatisticPoint(start, change = 43.1)
    val answered = converter.designBindings(card, snapshot(card, points, units, total))
    assertEquals("43.1", answered.strings["sensor.s0.statistic"], "the recorder's own total")
    val sum = card("""{"type":"statistic","entity":"sensor.grid","stat_type":"sum"}""")
    assertEquals(
      "812",
      converter
        .designBindings(sum, snapshot(sum, points, units, StatisticPoint(start, sum = 812.0)))
        .strings["sensor.s0.statistic"],
      "a total isn't measured from itself",
    )
  }

  test("new statistics redraw the card even without an entity") {
    val card = graph("\"solar:made\"")
    val units = mapOf("solar:made" to "kWh")
    val before = snapshot(card, mapOf("solar:made" to changes(1.0, 2.0)), units)
    val after = snapshot(card, mapOf("solar:made" to changes(1.0, 2.5)), units)
    val converter = StatisticsGraphCardConverter()
    assertNotEquals(converter.dataSignature(card, before), converter.dataSignature(card, after))
    assertNull(converter.designProperties(card, before), "no entity to make a slot of")
  }

  /** A launcher widget with room for one plot still plays the values bound for the whole card. */
  test("a card trimmed to its first plot keeps its series names") {
    val card = graph("\"sensor.grid\",\"sensor.out\",\"sensor.solar\"")
    val data =
      statisticsChart(
        card,
        snapshot(
          card,
          mapOf(
            "sensor.grid" to changes(4.0, 2.0),
            "sensor.out" to means(1.0, 2.0),
            "sensor.solar" to changes(3.0, 5.0),
          ),
          mapOf("sensor.grid" to "kWh", "sensor.out" to "°C", "sensor.solar" to "kWh"),
        ),
      )
    val trimmed = data.copy(axes = data.axes.take(1))
    val bound = statisticsChartBindings(data)
    assertEquals(listOf(0, 2), trimmed.shown.map { it.index })
    for ((k, series) in trimmed.shown) {
      assertEquals(series.name, bound.strings["s$k.name"])
      assertEquals(series.values[0], bound.floats["s$k.v0"])
    }
  }

  /**
   * A template must have a binding for every value the live card pushes, and the same structure.
   */
  test("a template has the cards structure") {
    val entities = "\"sensor.grid\",\"sensor.out\""
    for (more in
      listOf(
        "",
        ""","title":"T","chart_type":"bar"""",
        ""","chart_type":"bar-stack","hide_legend":true""",
        ""","chart_type":"line-stack"""",
        ""","stat_types":["mean"]""",
      )) {
      val card = graph(entities, more)
      val snapshot =
        snapshot(
          card,
          mapOf("sensor.grid" to changes(4.0, null, -2.0), "sensor.out" to means(1.0, 2.0, 3.0)),
          mapOf("sensor.grid" to "kWh", "sensor.out" to "°C"),
        )
      val converter = StatisticsGraphCardConverter()
      val properties = assertNotNull(converter.designProperties(card, snapshot), more)
      val template = assertNotNull(converter.designTemplate(properties), more)
      assertEquals(properties, converter.designProperties(template.card, template.snapshot), more)
      val live = converter.designBindings(card, snapshot)
      val placeholder = converter.designBindings(template.card, template.snapshot)
      assertEquals(live.floats.keys, placeholder.floats.keys, more)
      assertEquals(live.strings.keys, placeholder.strings.keys, more)
    }
  }
}

private val start = Instant.parse("2026-06-01T00:00:00Z")

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json).jsonObject
  return CardConfig(raw.getValue("type").let { (it as JsonPrimitive).content }, raw)
}

private fun graph(entities: String, more: String = "") =
  card("""{"type":"statistics-graph","entities":[$entities]$more}""")

private fun changes(vararg values: Double?) = values.mapIndexed { i, v ->
  v?.let { StatisticPoint(start + i.days, change = it) }
}

private fun means(vararg values: Double) = values.mapIndexed { i, v ->
  StatisticPoint(start + i.days, mean = v, min = v - 1, max = v + 2)
}

private fun snapshot(
  card: CardConfig,
  buckets: Map<String, List<StatisticPoint?>>,
  units: Map<String, String>,
  total: StatisticPoint? = null,
) =
  HaSnapshot(
    states =
      units
        .filterKeys { '.' in it }
        .mapValues { (id, unit) ->
          EntityState(
            id,
            "7",
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive(id.substringAfter('.')),
                "unit_of_measurement" to JsonPrimitive(unit),
              ),
            ),
          )
        },
    cardStatistics =
      mapOf(
        assertNotNull(statisticsRequest(card.raw)).key to
          CardStatistics(
            period = StatisticsPeriod.Day,
            starts = List(buckets.values.maxOf { it.size }) { start + it.days },
            buckets = buckets,
            info =
              buckets.mapValues { (id, points) ->
                StatisticInfo(unit = units[id], counts = points.any { it?.change != null })
              },
            total = total,
          ),
      ),
  )
