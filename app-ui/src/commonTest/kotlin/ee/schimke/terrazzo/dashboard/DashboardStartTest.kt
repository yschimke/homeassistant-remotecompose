package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import kotlin.test.assertEquals
import kotlin.test.assertNull

val DashboardStartTest by testSuite {
  test("first launch opens the default even when it is not first in the list") {
    assertNull(preferredDashboardPath(withDefault, null))
  }

  test("a named lovelace default also takes priority over other dashboards") {
    assertEquals(
      "lovelace",
      preferredDashboardPath(named + DashboardSummary("lovelace", "Overview"), null),
    )
  }

  test("a remembered dashboard takes priority over the default") {
    assertEquals("printing", preferredDashboardPath(withDefault, "printing"))
    assertNull(preferredDashboardPath(withDefault, DEFAULT_DASHBOARD_SENTINEL))
  }

  test("an unsupported default or removed dashboard falls back to the first available") {
    assertEquals("climate", preferredDashboardPath(named, null))
    assertEquals("climate", preferredDashboardPath(named, "removed"))
    assertNull(preferredDashboardPath(withDefault, "removed"))
  }

  test("an empty list does not erase the remembered path") {
    assertEquals("climate", preferredDashboardPath(emptyList(), "climate"))
    assertNull(preferredDashboardPath(emptyList(), null))
  }
}

private val named =
  listOf(DashboardSummary("climate", "Climate"), DashboardSummary("printing", "Printing"))

private val withDefault = named + DashboardSummary(null, "Overview")
