package ee.schimke.terrazzo.core.session

import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply

/**
 * What a chat answers in this agent's place while the app's controls are locked and the integration
 * is too old to know the lock; null when the agent can be asked. The lock came with
 * [DashboardAgent.homeChat]: an older integration isn't told of it, so its agent could switch
 * devices the app shows as locked.
 */
fun DashboardAgent.refusalWhileLocked(
  controlsLocked: Boolean,
  conversationId: String?,
  sessionId: String?,
): DashboardChatReply? =
  if (!controlsLocked || homeChat) null
  else
    DashboardChatReply(
      speech =
        "Controls are locked, and this Home Assistant's Terrazzo integration is too old to hold " +
          "the agent to that. Update the integration, or unlock controls to ask.",
      error = true,
      conversationId = conversationId,
      sessionId = sessionId,
    )
