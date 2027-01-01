package ee.schimke.ha.rc.cards

import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.FixedHaClock
import ee.schimke.ha.rc.HaStateColor
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

val HistoryGraphCardConverterTest by testSuite {
  test("a rows own name wins over the friendly name") {
    assertEquals(
      listOf("Import", "solaredge Current power", "sensor.no_name"),
      historyRowNames(card(), snapshot),
    )
  }

  test("template bindings carry the configured names") {
    val strings = converter.designBindings(card(48), snapshot).strings
    val import = CardDesignSlots.slotId("sensor", 0)
    val solar = CardDesignSlots.slotId("sensor", 1)
    assertEquals("Import", strings["$import.name"])
    assertEquals("solaredge Current power", strings["$solar.name"])
    assertEquals("Last 2 days", strings["card.range"])
    assertEquals("No history in the last 2 days", strings["card.empty"])
  }

  test("a name override is not structure") {
    val plain =
      CardConfig(
        type = "history-graph",
        raw =
          buildJsonObject {
            put("type", "history-graph")
            putJsonArray("entities") {
              add("sensor.meter_import")
              add("sensor.solar_power")
              add("sensor.no_name")
            }
          },
      )
    val named = assertNotNull(converter.designProperties(card(), snapshot))
    assertEquals(converter.designProperties(plain, snapshot), named)
  }

  test("windows read like home assistant") {
    assertEquals("last hour", historyWindow(1.0))
    assertEquals("last 6 hours", historyWindow(6.0))
    assertEquals("last 24 hours", historyWindow(24.0))
    assertEquals("last 36 hours", historyWindow(36.0))
    assertEquals("last 2 days", historyWindow(48.0))
    assertEquals("last 50 hours", historyWindow(50.0))
    assertEquals("last 3 days", historyWindow(72.0))
    assertEquals("last 7 days", historyWindow(168.0))
    assertEquals("last 2 weeks", historyWindow(336.0))
    assertEquals("last 3 weeks", historyWindow(504.0))
    assertEquals("last 30 days", historyWindow(720.0))
    assertEquals("last 30 minutes", historyWindow(0.5))
    assertEquals("last 1.5 hours", historyWindow(1.5))
  }

  test("the subtitle and empty state use the window") {
    assertEquals("Last 24 hours", historyRangeLabel(card()))
    assertEquals("Last 7 days", historyRangeLabel(card(168)))
    assertEquals("Last 2 weeks", historyRangeLabel(card(336)))
    assertEquals("No history in the last 30 days", historyEmptyLabel(card(720)))
  }

  test("empty series take less room") {
    val allEmpty = HaSnapshot(states = snapshot.states)
    val partly = snapshot
    val full =
      snapshot.copy(
        history =
          mapOf(
            "sensor.meter_import" to series(1, 2),
            "sensor.solar_power" to series(1, 2),
            "sensor.no_name" to series(1, 2),
          ),
      )
    val h = { s: HaSnapshot -> converter.naturalHeightDp(card(), s) }
    assertTrue(h(allEmpty) < h(partly), "all-empty ${h(allEmpty)} < partly ${h(partly)}")
    assertTrue(h(partly) < h(full), "partly ${h(partly)} < full ${h(full)}")
  }

  test("a text state draws a bar, bound run by run") {
    val snapshot = boiler("Idle" to 0, "Heating" to 12, "Pump only" to 18)
    val clock = FixedHaClock(at(24))
    val bindings = converter.designBindings(boilerCard, snapshot, clock)
    val slot = CardDesignSlots.slotId("sensor", 0)
    assertEquals(0.5f, bindings.floats["$slot.run_start.1"])
    assertEquals(0.75f, bindings.floats["$slot.run_start.2"])
    assertEquals(1f, bindings.floats["$slot.run_start.3"])
    // Heating is red.
    assertEquals(Color(0xFFF44336).red, bindings.floats["$slot.run_color.1.r"])
    assertEquals(Color(0xFFF44336).green, bindings.floats["$slot.run_color.1.g"])
    // The row says the state now, not how many samples there are.
    assertEquals("Pump only", bindings.strings["$slot.summary"])
  }

  test("how often a state changed is not structure") {
    val once = assertNotNull(converter.designProperties(boilerCard, boiler("Idle" to 0)))
    val often = boiler("Idle" to 0, "Heating" to 12, "Idle" to 18)
    assertEquals(once, converter.designProperties(boilerCard, often))
    val none = converter.designProperties(boilerCard, boiler("unavailable" to 0))
    assertTrue(once != none, "no value draws no bar")
    val template = assertNotNull(converter.designTemplate(once))
    assertEquals(once, converter.designProperties(template.card, template.snapshot))
  }

  test("runs hold from before the window, join repeats and drop flickers first") {
    fun spans(vararg states: Pair<String, Int>, limit: Int = 24) =
      StateHistory.spans(states.map { (s, h) -> HistoryPoint(at(h), s) }, at(10), at(20), limit)
        .map { it.start to it.state }
    assertEquals(listOf(0f to "b"), spans("a" to 2, "b" to 5))
    assertEquals(listOf(0f to "a", 0.5f to "b"), spans("a" to 2, "a" to 12, "b" to 15))
    assertEquals(listOf(0.5f to "a"), spans("a" to 15))
    assertEquals(
      listOf(0f to "a", 0.6f to "b"),
      spans("a" to 10, "b" to 13, "a" to 14, "b" to 16, limit = 2),
    )
  }

  test("states keep their meaning whatever the entity") {
    val boiler = boiler("Idle" to 0).states.values.single()
    val plain = state("sensor.boiler_status")
    for (entity in listOf(boiler, plain, null)) {
      assertEquals(Color(0xFFF44336), HaStateColor.timelineFor(entity, "Heating"))
      val others = listOf("Idle", "Pump only", "Off").map { HaStateColor.timelineFor(entity, it) }
      assertEquals(3, others.toSet().size)
      assertTrue(Color(0xFFF44336) !in others)
    }
    assertEquals(Color(0xFFF4BD4A), HaStateColor.timelineFor(boiler, "Pump only"))
  }
}

private fun at(hour: Int) = Instant.fromEpochSeconds(hour * 3600L)

private val boilerCard =
  CardConfig(
    type = "history-graph",
    raw =
      buildJsonObject {
        put("type", "history-graph")
        putJsonArray("entities") { add("sensor.boiler") }
      },
  )

private fun boiler(vararg states: Pair<String, Int>) =
  HaSnapshot(
    states =
      mapOf(
        "sensor.boiler" to
          EntityState(
            "sensor.boiler",
            states.last().first,
            buildJsonObject {
              putJsonArray("options") {
                listOf("Idle", "Pump only", "Heating", "Off").forEach(::add)
              }
            },
          ),
      ),
    history = mapOf("sensor.boiler" to states.map { (s, h) -> HistoryPoint(at(h), s) }),
  )

private val converter = HistoryGraphCardConverter()

private fun state(id: String, friendlyName: String? = null) =
  EntityState(
    id,
    "1",
    JsonObject(friendlyName?.let { mapOf("friendly_name" to JsonPrimitive(it)) } ?: emptyMap()),
  )

private fun series(vararg values: Int) = values.mapIndexed { i, v ->
  HistoryPoint(Instant.fromEpochMilliseconds(i * 600_000L), v.toString())
}

private fun card(hours: Int? = null) =
  CardConfig(
    type = "history-graph",
    raw =
      buildJsonObject {
        put("type", "history-graph")
        hours?.let { put("hours_to_show", it) }
        putJsonArray("entities") {
          addJsonObject {
            put("entity", "sensor.meter_import")
            put("name", "Import")
          }
          add("sensor.solar_power")
          addJsonObject { put("entity", "sensor.no_name") }
        }
      },
  )

private val snapshot =
  HaSnapshot(
    states =
      listOf(
          state(
            "sensor.meter_import",
            "Electricity Meter Export Current Rate Import Electricity",
          ),
          state("sensor.solar_power", "solaredge Current power"),
          state("sensor.no_name"),
        )
        .associateBy { it.entityId },
    history = mapOf("sensor.solar_power" to series(1, 2, 3)),
  )
