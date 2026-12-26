package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals

/** Where a card's link leads: a dashboard of this app, or (null) a page Home Assistant shows. */
val DashboardLinkTest by testSuite {
  val dashboards = listOf(DashboardSummary(null, "Overview"), DashboardSummary("rooms", "Rooms"))
  for ((action, expected) in
    listOf(
      HaAction.Navigate("/rooms/kitchen") to ("rooms" to "kitchen"),
      HaAction.Navigate("/rooms") to ("rooms" to ""),
      HaAction.Navigate("/lovelace/2") to (null to "2"),
      HaAction.Navigate("/history") to null,
      HaAction.Navigate("https://example.test/rooms") to null,
      HaAction.Url("https://example.test/rooms") to null,
      HaAction.Toggle("light.lamp") to null,
    )) test("$action") {
    val link = dashboardLink(cardActionPayload(action), dashboards)
    assertEquals(expected, link?.let { it.dashboard to it.view })
  }

  test("a home whose default dashboard is listed by name") {
    val named = listOf(DashboardSummary("lovelace", "Overview"))
    val link = dashboardLink(cardActionPayload(HaAction.Navigate("/lovelace/garden")), named)
    assertEquals("lovelace" to "garden", link?.let { it.dashboard to it.view })
  }
}
