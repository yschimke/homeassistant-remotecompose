package ee.schimke.terrazzo.car

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlin.test.assertEquals

val CarAgentStatusTest by testSuite {
  test("an agent that does not know the controls lock is not asked") {
    val old = DashboardAgent(enabled = true, chat = true)
    assertEquals(CarAgentStatus.Unavailable.Outdated, CarAgentStatus.of(old))
    assertEquals(CarAgentStatus.Ready, CarAgentStatus.of(old.copy(homeChat = true)))
    assertEquals(CarAgentStatus.Unavailable.NotSetUp, CarAgentStatus.of(DashboardAgent.Off))
  }
}
