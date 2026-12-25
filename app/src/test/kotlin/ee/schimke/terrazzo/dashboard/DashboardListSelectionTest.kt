package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import kotlin.test.assertEquals

val DashboardListSelectionTest by testSuite {
  test("a legacy filter cannot invent an unsupported default") {
    val raw = DashboardListState.Ready(listOf(climate))
    assertEquals(raw, applyDashboardSelection(raw, setOf(DEFAULT_DASHBOARD_SENTINEL, "climate")))
    assertEquals(raw, applyDashboardSelection(raw, setOf(DEFAULT_DASHBOARD_SENTINEL)))
  }

  test("a supported default and saved subset are preserved") {
    val home = DashboardSummary(null, "Home")
    val raw = DashboardListState.Ready(listOf(home, climate))
    assertEquals(
      DashboardListState.Ready(listOf(home)),
      applyDashboardSelection(raw, setOf(DEFAULT_DASHBOARD_SENTINEL)),
    )
    assertEquals(
      DashboardListState.Ready(listOf(climate)),
      applyDashboardSelection(raw, setOf("climate")),
    )
  }
}

private val climate = DashboardSummary("climate", "Climate")
