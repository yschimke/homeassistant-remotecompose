@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.CardDetails
import ee.schimke.ha.rc.CardSeries
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.terrazzo.dashboard.CardHistory
import ee.schimke.terrazzo.dashboard.CombinedHistory
import ee.schimke.terrazzo.dashboard.SeriesKind
import ee.schimke.terrazzo.dashboard.combineHistory
import ee.schimke.terrazzo.dashboard.rememberCardTap
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Taps a card's drawing has nothing to press for, and what they open. */
val CardTapsTest by testSuite {
  test("a tap on a chart opens its series, and one on a control in it only presses that") {
    runComposeUiTest {
      val shown = mutableListOf<CardDetails>()
      var pressed = 0
      setContent {
        MaterialTheme {
          Tapped(graph, onRun = {}, onShow = { shown += it }) {
            TextButton(onClick = { pressed++ }, Modifier.align(Alignment.TopStart)) {
              Text("Control")
            }
          }
        }
      }
      onNodeWithText("Control").performClick()
      runOnIdle { assertEquals(1 to 0, pressed to shown.size) }
      onNodeWithTag("card").performTouchInput { click(Offset(width - 10f, height - 10f)) }
      runOnIdle {
        assertEquals(1, pressed)
        assertEquals(listOf("sensor.hall", "sensor.attic"), shown.single().entityIds)
      }
    }
  }

  test("a tap runs the card's tap_action, and nothing where it says none") {
    runComposeUiTest {
      val ran = mutableListOf<HaAction>()
      setContent {
        MaterialTheme {
          Tapped(
            card(
              """{"type":"markdown","content":"{{ states('sensor.hall') }}","tap_action":{"action":"navigate","navigation_path":"/a"}}""",
            ),
            onRun = { ran += it },
            onShow = { error("It has an action") },
          ) {}
        }
      }
      onNodeWithTag("card").performClick()
      runOnIdle { assertEquals(listOf<HaAction>(HaAction.Navigate("/a")), ran) }
    }
  }

  test("a card's details chart its series together and open each") {
    runComposeUiTest {
      val opened = mutableListOf<String>()
      val asked = mutableListOf<Pair<List<String>, Int>>()
      setContent {
        MaterialTheme {
          CardDetailsDialog(
            CardDetails("Temperatures", series, hours = 48),
            home,
            loadHistory = { ids, hours ->
              asked += ids to hours
              ids.associateWith {
                listOf(HistoryPoint(now() - 5.hours, "20"), HistoryPoint(now(), "21"))
              }
            },
            onEntity = { opened += it },
            onOpenInHomeAssistant = {},
            onDismiss = {},
          )
        }
      }
      onNodeWithContentDescription("Chart of Hall, Attic").assertExists()
      onNodeWithText("7 d").performClick()
      waitForIdle()
      assertEquals(listOf(48, 168), asked.map { it.second }, "its own hours first")
      onNodeWithText("Attic").performClick()
      runOnIdle { assertEquals(listOf("sensor.attic"), opened) }
    }
  }

  test("series in one unit share a chart, and states are bars beside it") {
    val history =
      combine(
        listOf(
          CardSeries("sensor.hall", "Hall"),
          CardSeries("sensor.damp", "Damp"),
          CardSeries("sensor.attic", "Attic"),
          CardSeries("select.boiler", "Boiler"),
          CardSeries("sensor.gone", "Gone"),
        ),
        mapOf(
          "sensor.hall" to listOf(point(-30, "18"), point(-2, "19"), point(-1, "unavailable")),
          "sensor.attic" to listOf(point(-3, "15"), point(-2, "16.5")),
          "sensor.damp" to listOf(point(-3, "50"), point(-2, "55")),
          "select.boiler" to listOf(point(-3, "Idle"), point(-2, "Idle"), point(-1, "Heating")),
        ),
      )
    assertEquals(listOf("°C", "%"), history.charts.map { it.unit })
    assertEquals(listOf(0, 2), history.charts[0].lines.map { it.series })
    // The value from before the window opens it, and a gap ends the line.
    assertEquals(
      listOf(hoursAgo(24) to 18f, hoursAgo(2) to 19f, hoursAgo(1) to null, hoursAgo(0) to null),
      history.charts[0].lines[0].points,
    )
    // The last value holds until now.
    assertEquals(hoursAgo(0) to 16.5f, history.charts[0].lines[1].points.last())
    assertEquals(
      listOf("Idle" to hoursAgo(3), "Heating" to hoursAgo(1)),
      history.bars.single().runs.map { it.state to it.startMs },
    )
    assertEquals(hoursAgo(0), history.bars.single().runs.last().endMs)
    assertEquals(
      listOf(
        SeriesKind.Line to "18 to 19 °C",
        SeriesKind.Line to "50 to 55 %",
        SeriesKind.Line to "15 to 16.5 °C",
        SeriesKind.Bar to null,
        SeriesKind.None to null,
      ),
      history.rows.map { it.kind to it.range },
    )
  }

  test("a thermostat shares the temperatures' chart, with what it was doing as a bar") {
    fun heating(hours: Int, action: String) =
      HistoryPoint(
        end + hours.hours,
        "heat",
        attributes("""{"current_temperature":19,"temperature":21,"hvac_action":"$action"}"""),
      )
    val history =
      combine(
        listOf(CardSeries("climate.hall", "Hall"), CardSeries("sensor.attic", "Attic")),
        mapOf(
          "climate.hall" to listOf(heating(-5, "heating"), heating(-2, "idle")),
          "sensor.attic" to listOf(point(-3, "15"), point(-2, "16")),
        ),
      )
    val chart = history.charts.single()
    assertEquals(listOf(false, true, false), chart.lines.map { it.setPoint })
    assertEquals(
      listOf(Triple("heating", hoursAgo(5), hoursAgo(2))),
      history.bars.single().runs.map { Triple(it.state, it.startMs, it.endMs) },
    )
  }

  test("a change made and undone while the history is open stays in it") {
    runComposeUiTest {
      val start = now()
      fun boiler(state: String, seconds: Int) =
        HaSnapshot(
          mapOf(
            "select.boiler" to
              EntityState("select.boiler", state, lastUpdated = start + seconds.seconds),
          ),
        )
      var live by mutableStateOf(boiler("Idle", -60))
      setContent {
        CardHistory(
          CardDetails("Boiler", listOf(CardSeries("select.boiler", "Boiler")), 24),
          live,
          { ids, _ -> ids.associateWith { listOf(HistoryPoint(start - 1.hours, "Idle")) } },
          onEntity = null,
          nowMs = { (start + 1.hours).toEpochMilliseconds() },
        )
      }
      waitForIdle()
      onNodeWithContentDescription("States: Idle").assertExists()
      for ((state, seconds) in listOf("Heating" to 10, "Idle" to 20)) {
        live = boiler(state, seconds)
        waitForIdle()
      }
      onNodeWithContentDescription("States: Idle, Heating").assertExists()
    }
  }

  test("a range given up on doesn't read as a failure of the next, and the first comes back") {
    runComposeUiTest {
      // The spinner never rests.
      mainClock.autoAdvance = false
      val first = mapOf("select.boiler" to listOf(HistoryPoint(now() - 1.hours, "Idle")))
      setContent {
        CardHistory(
          CardDetails("Boiler", listOf(CardSeries("select.boiler", "Boiler")), 24),
          HaSnapshot(mapOf("select.boiler" to EntityState("select.boiler", "Idle"))),
          { _, _ -> awaitCancellation() },
          onEntity = null,
          initialHistory = first,
        )
      }
      for (range in listOf("3 d", "7 d")) {
        onNodeWithText(range).performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithText("Couldn't load the history.").assertDoesNotExist()
        onNodeWithContentDescription("States: Idle").assertDoesNotExist()
      }
      onNodeWithText("24 h").performClick()
      mainClock.advanceTimeBy(500)
      onNodeWithContentDescription("States: Idle").assertExists()
    }
  }
}

@Composable
private fun Tapped(
  card: CardConfig,
  onRun: (HaAction) -> Unit,
  onShow: (CardDetails) -> Unit,
  content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
  val tap = rememberCardTap(card, home, onRun, onShow)
  Box(Modifier.testTag("card").size(200.dp, 160.dp).then(tap.modifier)) {
    content()
    with(tap) { Ripple() }
  }
}

private fun combine(
  series: List<CardSeries>,
  history: Map<String, List<HistoryPoint>>,
): CombinedHistory = combineHistory(series, home, history, 24, end.toEpochMilliseconds())

private val end = Instant.fromEpochSeconds(1_000_000)

private fun now() = kotlin.time.Clock.System.now()

private fun hoursAgo(hours: Int) = (end - hours.hours).toEpochMilliseconds()

private fun point(hours: Int, state: String) = HistoryPoint(end + hours.hours, state)

private fun attributes(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

private fun card(json: String): CardConfig {
  val raw = attributes(json)
  return CardConfig(raw.getValue("type").jsonPrimitive.content, raw)
}

private val graph =
  card("""{"type":"history-graph","entities":["sensor.hall","sensor.attic"],"hours_to_show":48}""")

private val series = listOf(CardSeries("sensor.hall", "Hall"), CardSeries("sensor.attic", "Attic"))

private val home =
  HaSnapshot(
    listOf(
        EntityState("sensor.hall", "19", attributes("""{"unit_of_measurement":"°C"}""")),
        EntityState("sensor.attic", "16.5", attributes("""{"unit_of_measurement":"°C"}""")),
        EntityState("sensor.damp", "55", attributes("""{"unit_of_measurement":"%"}""")),
        EntityState("select.boiler", "Heating"),
        EntityState("climate.hall", "heat"),
      )
      .associateBy { it.entityId },
  )
