package ee.schimke.terrazzo.tv.home

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.terrazzo.shared.AgentSetupStep
import kotlin.test.assertEquals

val AgentStandsTest by testSuite {
  test("an agent that keeps to the lock can be asked") {
    assertEquals(TvAgent.Ready(ready), agentStands(null, ready, null))
  }

  test("an integration that does not know the lock needs an update") {
    assertEquals(
      TvAgent.SetUp(AgentSetupStep.Integration(update = true)),
      agentStands(null, ready.copy(homeChat = false), null),
    )
  }

  test("an agent not chosen yet is set up first") {
    assertEquals(
      TvAgent.SetUp(AgentSetupStep.AskAdministrator),
      agentStands(null, DashboardAgent(), null),
    )
  }
}

private val ready = DashboardAgent(enabled = true, chat = true, homeChat = true)
