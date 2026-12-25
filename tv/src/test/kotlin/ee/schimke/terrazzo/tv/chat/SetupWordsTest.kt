package ee.schimke.terrazzo.tv.chat

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.shared.AgentSetupStep
import kotlin.test.assertContains
import kotlin.test.assertEquals

val SetupWordsTest by testSuite {
  test("each step says where to finish it") {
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
