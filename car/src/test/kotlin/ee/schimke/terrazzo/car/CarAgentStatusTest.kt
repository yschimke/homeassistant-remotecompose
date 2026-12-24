package ee.schimke.terrazzo.car

import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlin.test.Test
import kotlin.test.assertEquals

class CarAgentStatusTest {
  @Test
  fun anAgentThatDoesNotKnowTheControlsLockIsNotAsked() {
    val old = DashboardAgent(enabled = true, chat = true)
    assertEquals(CarAgentStatus.Unavailable.Outdated, CarAgentStatus.of(old))
    assertEquals(CarAgentStatus.Ready, CarAgentStatus.of(old.copy(homeChat = true)))
    assertEquals(CarAgentStatus.Unavailable.NotSetUp, CarAgentStatus.of(DashboardAgent.Off))
  }
}
