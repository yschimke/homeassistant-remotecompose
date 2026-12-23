package ee.schimke.terrazzo.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.DashboardChatStep
import ee.schimke.ha.client.dashboard.changedSectionCount
import ee.schimke.ha.client.dashboard.draftPreview
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardKey
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.dashboard.DraftThumbnail
import ee.schimke.terrazzo.dashboard.ReportsDraftSeen
import kotlin.coroutines.cancellation.CancellationException

/**
 * A draft the agent submitted to the session the chat is attached to, shown in the thread after its
 * first [afterLine] lines: the person accepts or refuses it there, in the flow of the conversation,
 * rather than on a screen of its own.
 */
data class ChatDraftCard(val sessionId: String, val draftId: String, val afterLine: Int)

/** Where a [ChatDraftCard] stands, read from its session as Home Assistant has it now. */
enum class ChatDraftStatus {
  /** Waiting for the person: **Apply**, **Ask for changes** or **Discard**. */
  New,
  /** The dashboard uses this draft: "Applied · Undo". */
  Applied,
  /** The agent has submitted a newer draft since: "Replaced by a newer draft". */
  Replaced,
  /** The session was discarded, here or on another device. */
  Discarded,
}

/**
 * [card]'s status in [session] (its session, as last read; null before it was): applied when the
 * session applied this draft, replaced once a newer draft follows it, discarded when the session
 * was. A session undone goes back to open, and its newest draft's card to [ChatDraftStatus.New].
 */
fun chatDraftStatus(card: ChatDraftCard, session: AgentEditSession?): ChatDraftStatus {
  if (session == null) return ChatDraftStatus.New
  if (session.isApplied && session.applied?.draftId == card.draftId) return ChatDraftStatus.Applied
  val latest = session.latestDraft
  if (latest != null && latest.id != card.draftId) return ChatDraftStatus.Replaced
  if (session.isApplied) return ChatDraftStatus.Replaced
  if (session.status == AgentEditSession.DISCARDED) return ChatDraftStatus.Discarded
  return ChatDraftStatus.New
}

/**
 * Apply [draftId], the draft drawn on screen, the way #1983's "applies only what you've seen" path
 * asks: Home Assistant is told the person has seen it ([AgentEdits.seen]), then that very draft,
 * not whatever is newest by now, is applied. Applying stays Home Assistant's to refuse:
 * administrators only, and only while the dashboard still holds the config the session started from
 * ([ee.schimke.ha.client.dashboard.DashboardConflictException]); one undo is kept. `seen` is best
 * effort, as an older integration doesn't know it; the apply never is.
 */
suspend fun applySeenDraft(
  edits: AgentEdits,
  sessionId: String,
  draftId: String,
): AgentEditSession {
  try {
    edits.seen(sessionId, draftId)
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {}
  return edits.apply(sessionId, draftId)
}

/**
 * What a host gives the dashboard chat so drafts show in the thread: the edit sessions ([edits]),
 * how a card is drawn ([renderCard], the dashboard's own cards with live states), why applying is
 * withheld here ([writeBlockedReason], such as read-only mode), what to do once the dashboard
 * changed ([onApplied]) and, where there is one, the full session screen ([onOpenSession]), opened
 * by tapping a card's picture.
 */
class ChatDraftHost(
  val edits: AgentEdits,
  val renderCard: @Composable (CardKey, CardConfig) -> Unit,
  val writeBlockedReason: String? = null,
  val onApplied: () -> Unit = {},
  val onOpenSession: ((String) -> Unit)? = null,
)

/** The one-line summary a draft card shows: the agent's own, else what it changed. */
internal fun draftCardSummary(session: AgentEditSession?, draftId: String): String {
  val draft = session?.drafts?.firstOrNull { it.id == draftId }
  draft
    ?.summary
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.let {
      return it.lines().first()
    }
  val changed = session?.changedSectionCount(draftId) ?: 0
  val preview = session?.draftPreview(draftId)
  return when {
    changed > 1 -> "Changes $changed sections"
    preview?.title != null -> "Changes ${preview.title}"
    else -> "A new draft of this dashboard"
  }
}

/**
 * A [ChatDraftCard] in the thread: a small render of the changed section, a one-line summary, and
 * what can be done with it now. It draws [session] as it is, so its first frame already says
 * whether the draft is waiting, applied or replaced; later changes come with the session.
 */
@Composable
internal fun ChatDraftCardView(
  card: ChatDraftCard,
  session: AgentEditSession?,
  snapshot: HaSnapshot,
  host: ChatDraftHost,
  busy: Boolean,
  problem: String?,
  onApply: () -> Unit,
  onAskForChanges: () -> Unit,
  onDiscard: () -> Unit,
  onUndo: () -> Unit,
) {
  val status = chatDraftStatus(card, session)
  val preview = remember(session, card.draftId) { session?.draftPreview(card.draftId) }
  val colors = MaterialTheme.colorScheme
  // The person has this draft in front of them: what lets their agent apply it when asked.
  if (status == ChatDraftStatus.New && session?.isOpen == true)
    ReportsDraftSeen(card.sessionId, card.draftId) { host.edits.seen(card.sessionId, it) }
  OutlinedCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (preview != null && preview.cards.isNotEmpty())
          Box(
            if (host.onOpenSession != null)
              Modifier.clickable(role = Role.Button, onClickLabel = "Open the draft") {
                host.onOpenSession.invoke(card.sessionId)
              }
            else Modifier,
          ) {
            DraftThumbnail(
              "agent-chat-${card.sessionId}-${card.draftId}",
              preview,
              snapshot,
              host.renderCard,
              width = CHAT_THUMBNAIL_WIDTH,
              height = CHAT_THUMBNAIL_HEIGHT,
            )
          }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            "Draft" + (preview?.title?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            draftCardSummary(session, card.draftId),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          val state =
            when (status) {
              ChatDraftStatus.New -> null
              ChatDraftStatus.Applied -> "Applied"
              ChatDraftStatus.Replaced -> "Replaced by a newer draft"
              ChatDraftStatus.Discarded -> "Discarded"
            }
          state?.let {
            Text(
              it,
              style = MaterialTheme.typography.labelMedium,
              color =
                if (status == ChatDraftStatus.Applied) colors.primary else colors.onSurfaceVariant,
            )
          }
        }
      }
      problem?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
      }
      val writeBlocked = host.writeBlockedReason
      if (writeBlocked != null && status in setOf(ChatDraftStatus.New, ChatDraftStatus.Applied))
        Text(
          "$writeBlocked Drafts can be reviewed but not applied.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.onSurfaceVariant,
        )
      val canWrite = !busy && writeBlocked == null
      when (status) {
        ChatDraftStatus.New ->
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Button(enabled = canWrite, onClick = onApply) { Text("Apply") }
            OutlinedButton(enabled = !busy, onClick = onAskForChanges) { Text("Ask for changes") }
            TextButton(enabled = !busy, onClick = onDiscard) { Text("Discard") }
          }
        ChatDraftStatus.Applied ->
          Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = canWrite, onClick = onUndo) { Text("Undo") }
          }
        else -> {}
      }
    }
  }
}

private val CHAT_THUMBNAIL_WIDTH = 112.dp
private val CHAT_THUMBNAIL_HEIGHT = 128.dp

/**
 * The agent's steps as small chips: each dashboard tool it called, in words, and while a turn runs
 * its [status] last ("Drafting…").
 */
@Composable
internal fun StepChips(steps: List<DashboardChatStep>, status: String? = null) {
  // What these showed is under the reply already.
  val told = steps.filterNot { it.ok && it.tool in SHOWING_TOOLS }
  if (told.isEmpty() && status == null) return
  val colors = MaterialTheme.colorScheme
  FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    told.forEach { step ->
      Surface(
        color = if (step.ok) colors.secondaryContainer else colors.errorContainer,
        contentColor = if (step.ok) colors.onSecondaryContainer else colors.onErrorContainer,
        shape = MaterialTheme.shapes.small,
      ) {
        Text(
          stepLabel(step),
          style = MaterialTheme.typography.labelSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
    }
    status?.let {
      Surface(
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurfaceVariant,
        shape = MaterialTheme.shapes.small,
      ) {
        Text(
          it,
          style = MaterialTheme.typography.labelSmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
    }
  }
}

private val SHOWING_TOOLS = setOf("show_controls", "show_ui")

/** Terrazzo's own tools as the person would say what they did. */
private val STEP_NAMES =
  mapOf(
    "home_overview" to "Looked around the home",
    "find_entities" to "Looked up devices",
    "get_entity_state" to "Checked a device",
    "list_dashboards" to "Looked up dashboards",
    "get_dashboard" to "Read the dashboard",
    "get_card_guide" to "Read the card guide",
    "find_designs" to "Looked up designs",
    "start_edit_session" to "Started a draft",
    "get_edit_session" to "Read the draft",
    "submit_draft" to "Drafted a change",
    "get_draft_render" to "Looked at the draft",
    "apply_draft" to "Applied the draft",
  )

/** A tool step as a chip says it: "Read the dashboard", with what it was about when short. */
internal fun stepLabel(step: DashboardChatStep): String {
  val name =
    STEP_NAMES[step.tool]
      ?: step.tool.replace('_', ' ').trim().replaceFirstChar { it.uppercaseChar() }
  val about = step.input.trim().takeIf { it.isNotEmpty() && it.length <= 24 }
  return (if (about != null) "$name · $about" else name) + if (step.ok) "" else " · failed"
}

/** A session's steps as the chat's chips: [AgentEditSession.Step] in the chat's own shape. */
internal fun AgentEditSession.Step.asChatStep() = DashboardChatStep(tool, arguments, output, ok)
