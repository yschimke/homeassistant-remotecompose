package ee.schimke.terrazzo.tv.chat

import ee.schimke.terrazzo.shared.AgentSetupStep
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class SetupWordsTest {
  @Test
  fun eachStepSaysWhereToFinishIt() {
    assertContains(setupWords(AgentSetupStep.Integration(update = true)).first, "Update")
    assertContains(setupWords(AgentSetupStep.Integration(update = false)).first, "Add")
    assertEquals("Ask an administrator", setupWords(AgentSetupStep.AskAdministrator).first)
    for (step in
      listOf(
        AgentSetupStep.AddProvider,
        AgentSetupStep.Choose(emptyList()),
        AgentSetupStep.InHomeAssistant("/config"),
      )) assertContains(setupWords(step).second, "on your phone")
  }
}
