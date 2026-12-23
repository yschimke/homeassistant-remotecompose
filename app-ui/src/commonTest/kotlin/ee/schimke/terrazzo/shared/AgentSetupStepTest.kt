package ee.schimke.terrazzo.shared

import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which step the guided setup shows for what Home Assistant says. */
class AgentSetupStepTest {
  private val none = DashboardAgent.Off
  private val claude = AgentOption(agentId = "conversation.claude", name = "Claude")

  @Test
  fun aWorkingAgentNeedsNoSetup() {
    val ready = DashboardAgent(enabled = true, name = "Claude", chat = true)
    assertNull(agentSetupStep(null, ready, listOf(claude)))
  }

  @Test
  fun theIntegrationComesFirst() {
    assertEquals(
      AgentSetupStep.Integration(update = false),
      agentSetupStep(TerrazzoIntegration.Absent, none, null),
    )
  }

  @Test
  fun anAdministratorAddsAProviderThenPicksItsAgent() {
    assertEquals(AgentSetupStep.AddProvider, agentSetupStep(null, none, emptyList()))
    assertEquals(
      AgentSetupStep.Choose(listOf(claude)),
      agentSetupStep(null, none, listOf(claude)),
    )
  }

  @Test
  fun withoutTheGuidesCommandsHomeAssistantsPageOrAnAdministratorDoesIt() {
    assertEquals(
      AgentSetupStep.InHomeAssistant("/config/x"),
      agentSetupStep(null, none.copy(setupPath = "/config/x"), null),
    )
    assertEquals(AgentSetupStep.AskAdministrator, agentSetupStep(null, none, null))
  }

  @Test
  fun providersOpenHomeAssistantsAddIntegrationPage() {
    assertEquals(
      "http://ha.local:8123/config/integrations/dashboard/add?domain=anthropic",
      addIntegrationUrl("http://ha.local:8123/", "anthropic"),
    )
  }
}
