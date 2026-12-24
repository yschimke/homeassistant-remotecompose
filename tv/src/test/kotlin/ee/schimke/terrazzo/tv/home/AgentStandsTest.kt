package ee.schimke.terrazzo.tv.home

import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.terrazzo.shared.AgentSetupStep
import kotlin.test.Test
import kotlin.test.assertEquals

class AgentStandsTest {
  private val ready = DashboardAgent(enabled = true, chat = true, homeChat = true)

  @Test
  fun anAgentThatKeepsToTheLockCanBeAsked() {
    assertEquals(TvAgent.Ready(ready), agentStands(null, ready, null))
  }

  @Test
  fun anIntegrationThatDoesNotKnowTheLockNeedsAnUpdate() {
    assertEquals(
      TvAgent.SetUp(AgentSetupStep.Integration(update = true)),
      agentStands(null, ready.copy(homeChat = false), null),
    )
  }

  @Test
  fun anAgentNotChosenYetIsSetUpFirst() {
    assertEquals(
      TvAgent.SetUp(AgentSetupStep.AskAdministrator),
      agentStands(null, DashboardAgent(), null),
    )
  }
}
