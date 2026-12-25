package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which step the guided setup shows for what Home Assistant says. */
val AgentSetupStepTest by testSuite {
  test("a working agent needs no setup") {
    val ready = DashboardAgent(enabled = true, name = "Claude", chat = true)
    assertNull(agentSetupStep(null, ready, listOf(claude)))
  }

  test("the integration comes first") {
    assertEquals(
      AgentSetupStep.Integration(update = false),
      agentSetupStep(TerrazzoIntegration.Absent, none, null),
    )
  }

  test("an administrator adds a provider then picks its agent") {
    assertEquals(AgentSetupStep.AddProvider, agentSetupStep(null, none, emptyList()))
    assertEquals(
      AgentSetupStep.Choose(listOf(claude)),
      agentSetupStep(null, none, listOf(claude)),
    )
  }

  test("without the guides commands home assistants page or an administrator does it") {
    assertEquals(
      AgentSetupStep.InHomeAssistant("/config/x"),
      agentSetupStep(null, none.copy(setupPath = "/config/x"), null),
    )
    assertEquals(AgentSetupStep.AskAdministrator, agentSetupStep(null, none, null))
  }

  test("providers open home assistants add integration page") {
    assertEquals(
      "http://ha.local:8123/config/integrations/dashboard/add?domain=anthropic",
      addIntegrationUrl("http://ha.local:8123/", "anthropic"),
    )
  }
}

private val none = DashboardAgent.Off

private val claude = AgentOption(agentId = "conversation.claude", name = "Claude")
