package ee.schimke.ha.rc.components

import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rccreation.compose.state.rs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which layout the history graph picks: one card-level empty state, or a row per series. */
val HistoryGraphLayoutTest by testSuite {
  test("a row needs two samples for a line") {
    assertFalse(row("a").hasLine)
    assertFalse(row("a", 1f).hasLine)
    assertTrue(row("a", 1f, 2f).hasLine)
  }

  test("every series empty shows one empty state") {
    assertTrue(data(row("a"), row("b", 3f), row("c"), row("d")).allSeriesEmpty)
  }

  test("partly empty keeps the graphs") {
    val partly = data(row("a"), row("b", 1f, 2f, 3f), row("c"))
    assertFalse(partly.allSeriesEmpty)
    assertTrue(partly.rows.single { it.hasLine }.name == "b")
  }

  test("a row with only a state bar is not empty") {
    val bar = row("a").copy(stateRuns = listOf(HaStateRun(0f, Color.Red)))
    assertFalse(data(bar, row("b")).allSeriesEmpty)
    assertEquals(MAX_STATE_RUNS, paddedStateRuns(bar.stateRuns).size)
  }

  test("only the history graph card opts into the single empty state") {
    // The sensor card reuses this layout with one row: with no history it must keep that row
    // (name + current value), not swap it for "No history in …".
    val sensor = data(row("temp"))
    assertTrue(sensor.allSeriesEmpty)
    assertFalse(sensor.showsSingleEmptyState(singleEmptyState = false))
    assertTrue(sensor.showsSingleEmptyState(singleEmptyState = true))
    assertFalse(data(row("a", 1f, 2f)).showsSingleEmptyState(singleEmptyState = true))
  }

  test("no entities is not the history empty state") { assertFalse(data().allSeriesEmpty) }
}

private fun row(name: String, vararg points: Float) =
  HaHistoryGraphRow("sensor.$name", name, "no data".rs, Color.Gray, points.toList())

private fun data(vararg rows: HaHistoryGraphRow) =
  HaHistoryGraphData(title = null, rangeLabel = "Last 2 days", rows = rows.toList())
