package ee.schimke.ha.client.dashboard

import ee.schimke.ha.client.a2ui.A2uiSurface
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * What one turn of the dashboard chat (`terrazzo/assist`) answers: Home Assistant's conversation
 * agent, asked from an open dashboard.
 */
@Serializable
data class DashboardChatReply(
  /** The agent's words; a stand-in when it only drafted. */
  val speech: String = "",
  /** Whether the agent failed (its provider refused or was out of reach); [speech] says why. */
  val error: Boolean = false,
  /** The conversation to carry on in the next turn. */
  @SerialName("conversation_id") val conversationId: String? = null,
  /** The edit session holding the agent's draft, drawn in place on the dashboard. */
  @SerialName("session_id") val sessionId: String? = null,
  /** Whether this turn submitted a draft. */
  val drafted: Boolean = false,
  /** The dashboard tools it called, in words. Assist's own tools are not listed. */
  val steps: List<DashboardChatStep> = emptyList(),
  /**
   * What the app draws under [speech]: A2UI payloads (`{surfaceId, messages}`), one per
   * `show_controls` call, each a few cards with working controls
   * (docs/architecture/assist-rich-ui.md). Empty from a Home Assistant whose Terrazzo predates it.
   */
  val ui: List<JsonObject> = emptyList(),
  /** What would get the agent past what it couldn't do, if anything. */
  val advice: AgentAdvice? = null,
) {
  /** [ui] applied: the surfaces to draw, in order. */
  val surfaces: List<A2uiSurface>
    get() = A2uiSurface.of(ui)

  companion object {
    /** Entities on screen a turn names to the agent; Home Assistant keeps at most this many. */
    const val MAX_ENTITIES = 60
  }
}

@Serializable
data class DashboardChatStep(
  val tool: String,
  val input: String = "",
  val output: String = "",
  val ok: Boolean = true,
)

/**
 * One line of the dashboard chat, as the app shows it, with the cards the agent showed under it.
 * [steps] are the dashboard tools the agent called on the way to this reply, shown as small chips
 * above it.
 */
data class DashboardChatLine(
  val fromPerson: Boolean,
  val text: String,
  val error: Boolean = false,
  val steps: List<DashboardChatStep> = emptyList(),
  val ui: List<A2uiSurface> = emptyList(),
  val advice: AgentAdvice? = null,
)
