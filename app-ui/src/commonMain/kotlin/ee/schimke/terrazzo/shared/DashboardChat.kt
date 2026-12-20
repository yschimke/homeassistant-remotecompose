package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.a2ui.A2uiEvent
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatLine
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.client.dashboard.DashboardChatStep
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.View
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.terrazzo.dashboard.agentEditFailure
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/**
 * The entities [view]'s cards show, in screen order, that [snapshot] has: what the dashboard chat
 * tells the agent is on the person's screen, so "turn these off" means these.
 */
internal fun viewEntityIds(view: View, snapshot: HaSnapshot): List<String> {
  val cards = listOfNotNull(view.header?.card) + view.cards + view.sections.flatMap { it.cards }
  return cards
    .flatMap { cardEntityIds(it) }
    .distinct()
    .filter { it in snapshot.states }
    .take(DashboardChatReply.MAX_ENTITIES)
}

/** What the person is looking at, as the dashboard chat tells the agent. */
data class ChatScreen(val viewTitle: String? = null, val entityIds: List<String> = emptyList()) {
  companion object {
    /** [view] of a dashboard, with the entities its cards show that [snapshot] has. */
    fun of(view: View?, snapshot: HaSnapshot): ChatScreen =
      ChatScreen(view?.title, view?.let { viewEntityIds(it, snapshot) }.orEmpty())
  }
}

/**
 * One dashboard's chat with Home Assistant's conversation agent (`terrazzo/assist`): what was said,
 * the conversation to carry on, and the edit session its drafts are in. [ask] is the call, so tests
 * can stand in for Home Assistant.
 */
@Stable
class DashboardChatState(
  private val ask:
    suspend (
      text: String,
      view: String?,
      entityIds: List<String>,
      conversationId: String?,
      sessionId: String?,
    ) -> DashboardChatReply,
) {
  val lines = mutableStateListOf<DashboardChatLine>()
  var busy by mutableStateOf(false)
    private set

  var conversationId: String? = null
    private set

  /** The edit session drafts go to: the one shown in place, or the one the agent opened. */
  var sessionId by mutableStateOf<String?>(null)

  /** The dashboard this chat is about, as Home Assistant names it: for Continue in Claude. */
  var urlPath: String? = null
    internal set

  /**
   * Where the chat reads its sessions, when the host shows drafts in the thread: the session a
   * reply drafted into is read before the reply shows, so its card is current from its first frame.
   */
  var edits: AgentEdits? = null

  /** The drafts shown in the thread, in the order they came. */
  val draftCards = mutableStateListOf<ChatDraftCard>()

  /** Each session a [draftCards] entry is in, as last read: what its card shows. */
  val sessions = mutableStateMapOf<String, AgentEditSession>()

  /**
   * What the person has put in each surface's inputs, by surface id, beside the surface the agent
   * sent: kept here, not in the composition, so a form scrolled away or a chat closed and opened
   * again still holds their choices when they send it.
   */
  val surfaceInputs = mutableStateMapOf<String, ChatSurfaceInput>()

  /** Why Home Assistant refused the last thing done with a draft card, by draft id. */
  val draftProblems = mutableStateMapOf<String, String>()

  /** A draft card's Apply, Discard or Undo is under way. */
  var acting by mutableStateOf(false)
    private set

  /**
   * The newest sequence number in the attached session when the running turn was sent: the steps
   * after it are this turn's. Null while no turn runs.
   */
  var turnSince by mutableStateOf<Long?>(null)
    private set

  /**
   * The session changed (read, watched, or answered after an action): its card follows, and a new
   * draft in an open session gets a card of its own after the lines said so far.
   */
  fun sessionChanged(session: AgentEditSession) {
    sessions[session.id] = session
    val latest = session.latestDraft ?: return
    if (!session.isOpen) return
    if (draftCards.none { it.sessionId == session.id && it.draftId == latest.id })
      draftCards += ChatDraftCard(session.id, latest.id, lines.size)
  }

  /**
   * [session] as the watch delivered it: [sessionChanged], and whether it moved into or out of
   * applied from somewhere other than this chat (the agent's `apply_draft`, another device), so the
   * host redraws the dashboard. A move this chat's own Apply or Undo made is already counted there:
   * its answer lands first, or the watch's arrives while [acting], and isn't counted twice.
   */
  fun watchedSessionChanged(session: AgentEditSession): Boolean {
    val before = sessions[session.id]
    sessionChanged(session)
    return !acting && before != null && before.isApplied != session.isApplied
  }

  /** Apply [card]'s draft, the one on screen: seen, then applied ([applySeenDraft]). */
  suspend fun apply(card: ChatDraftCard): Boolean =
    act(card) { applySeenDraft(it, card.sessionId, card.draftId) }

  /** Undo [card]'s session's apply: back to the dashboard it started from, the session open. */
  suspend fun undo(card: ChatDraftCard): Boolean = act(card) { it.undo(card.sessionId) }

  /** Discard [card]'s session: the next message starts another. */
  suspend fun discard(card: ChatDraftCard): Boolean {
    val done = act(card) { it.discard(card.sessionId) }
    if (done && sessionId == card.sessionId) sessionId = null
    return done
  }

  private suspend fun act(
    card: ChatDraftCard,
    block: suspend (AgentEdits) -> AgentEditSession,
  ): Boolean {
    val edits = edits ?: return false
    if (acting) return false
    acting = true
    try {
      sessionChanged(block(edits))
      draftProblems.remove(card.draftId)
      return true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      draftProblems[card.draftId] = agentEditFailure(e)
      return false
    } finally {
      acting = false
    }
  }

  /** The newest sequence number [session] holds: notes, messages and steps share one. */
  private fun AgentEditSession.latestSeq(): Long =
    maxOf(
      notes.maxOfOrNull { it.seq } ?: 0,
      messages.maxOfOrNull { it.seq } ?: 0,
      steps.maxOfOrNull { it.seq } ?: 0,
    )

  /** The attached session's steps in the running turn, and its agent's status, for the chips. */
  val turnSteps: List<AgentEditSession.Step>
    get() {
      val since = turnSince ?: return emptyList()
      return sessionId?.let { sessions[it] }?.steps.orEmpty().filter { it.seq > since }
    }

  /**
   * Since [startNew], until the agent names a session: the session shown in place isn't this
   * chat's.
   */
  private var fresh = false

  /** Which chat this is: [startNew] moves it on, so a send still in flight drops its reply. */
  private var generation = 0

  /**
   * The session drawn in place on the dashboard: drafts go to it, unless the person started a new
   * chat ([startNew]) that hasn't a session of its own yet.
   */
  fun showSession(id: String?) {
    if (!fresh) sessionId = id
  }

  /**
   * "New chat": forget what was said, the conversation and the session, so the next send starts a
   * new one.
   */
  fun startNew() {
    generation++
    busy = false
    lines.clear()
    conversationId = null
    sessionId = null
    fresh = true
    // The new chat's thread starts empty: no draft cards, and no turn running.
    draftCards.clear()
    sessions.clear()
    surfaceInputs.clear()
    draftProblems.clear()
    turnSince = null
  }

  /**
   * Sends [text] about [screen]; the agent's reply joins [lines], and [onDraft] hears the session
   * its draft is in.
   */
  suspend fun send(text: String, screen: ChatScreen, onDraft: (String) -> Unit) {
    val said = text.trim()
    if (said.isEmpty() || busy) return
    // A reply to a chat [startNew] has since replaced is dropped: it touches neither the new chat's
    // lines nor its conversation and session.
    val chat = generation
    lines += DashboardChatLine(fromPerson = true, text = said)
    val turnLines = lines.size
    busy = true
    turnSince = sessionId?.let { sessions[it] }?.latestSeq() ?: 0L
    try {
      val reply = ask(said, screen.viewTitle, screen.entityIds, conversationId, sessionId)
      if (chat != generation) return
      conversationId = reply.conversationId ?: conversationId
      // The drafted session, read before the reply shows: its card arrives already current.
      val drafted =
        reply.sessionId
          ?.takeIf { reply.drafted }
          ?.let { id ->
            try {
              edits?.get(id)
            } catch (e: CancellationException) {
              throw e
            } catch (_: Exception) {
              null
            }
          }
      if (chat != generation) return
      lines +=
        DashboardChatLine(
          fromPerson = false,
          text = reply.speech,
          error = reply.error,
          ui = reply.surfaces,
          steps = reply.steps,
        )
      drafted?.let { sessionChanged(it) }
      reply.sessionId?.let {
        sessionId = it
        fresh = false
        if (reply.drafted) onDraft(it)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (chat != generation) return
      lines +=
        DashboardChatLine(
          fromPerson = false,
          text = "Couldn't reach Home Assistant: ${e.message ?: "try again"}",
          error = true,
        )
    } finally {
      if (chat == generation) {
        // A draft the watch brought while this turn ran belongs to it: it follows the turn's
        // reply, not the person's message, so it still counts as the newest thing said.
        draftCards.forEachIndexed { i, card ->
          if (card.afterLine in turnLines until lines.size)
            draftCards[i] = card.copy(afterLine = lines.size)
        }
        busy = false
        turnSince = null
      }
    }
  }
}

/**
 * What the agent hears when the person taps a control it showed: an ordinary message
 * (docs/architecture/agent-chat-mobile.md, question 4), the action's `message` when the agent gave
 * one, else what the button said, else the action's name. Never an event for the agent to parse.
 */
internal fun eventMessage(event: A2uiEvent): String {
  val said =
    (event.context["message"] as? JsonPrimitive)
      ?.takeIf { it.isString }
      ?.content
      ?.takeIf { it.isNotBlank() } ?: event.label?.takeIf { it.isNotBlank() } ?: event.name
  // A form's values travel in the context: said in words after what the button says, so the
  // agent reads them as the person's answer ("Book it (room: kitchen, guests: 2)").
  val values =
    event.context
      .filterKeys { it != "message" }
      .mapNotNull { (key, value) -> contextText(value)?.let { "$key: $it" } }
  return if (values.isEmpty()) said else "$said (${values.joinToString()})"
}

private fun contextText(value: kotlinx.serialization.json.JsonElement): String? =
  when (value) {
    is kotlinx.serialization.json.JsonNull -> null
    is JsonPrimitive -> value.content.takeIf { it.isNotBlank() }
    is kotlinx.serialization.json.JsonArray ->
      value.mapNotNull { contextText(it) }.joinToString(" and ").takeIf { it.isNotBlank() }
    else -> value.toString().take(200)
  }

/**
 * What the dashboard chat's button picks back up instead of starting afresh: an open edit session
 * on the dashboard that needs the person ([chatResumeFor]).
 */
sealed interface ChatResume {
  val sessionId: String

  /** The button's label. */
  val label: String

  /** A session the agent has joined or the person has talked in: "Resume". */
  data class Resume(override val sessionId: String) : ChatResume {
    override val label: String
      get() = "Resume"
  }

  /** A session with a draft the agent submitted, waiting to be looked at: "Review draft". */
  data class ReviewDraft(override val sessionId: String, val draftId: String) : ChatResume {
    override val label: String
      get() = "Review draft"
  }
}

/**
 * The session [open] (one dashboard's open sessions, newest first) that needs the person: the
 * newest open one with a submitted draft or in use (an agent joined or listening, or anything said
 * in it). A draft makes it [ChatResume.ReviewDraft], else [ChatResume.Resume]; null when none does,
 * and the button asks afresh. Sessions building a new dashboard aren't this dashboard's.
 */
fun chatResumeFor(open: List<AgentEditSession>): ChatResume? {
  val session =
    open.firstOrNull { s ->
      s.isOpen &&
        s.scope?.isNewDashboard != true &&
        (s.latestDraft != null ||
          s.agentListening ||
          s.agent != null ||
          s.notes.isNotEmpty() ||
          s.messages.isNotEmpty())
    } ?: return null
  return session.latestDraft?.let { ChatResume.ReviewDraft(session.id, it.id) }
    ?: ChatResume.Resume(session.id)
}

/**
 * [chatResumeFor] the open sessions on [urlPath], kept live: asked again every [pollMillis] while
 * on screen, so the button follows a session opening, drafting or closing on any device. Null while
 * [edits] is, before the first answer for this [urlPath], and while Home Assistant can't be asked.
 */
@Composable
fun rememberChatResume(
  edits: AgentEdits?,
  urlPath: String?,
  pollMillis: Long = CHAT_RESUME_POLL_MILLIS,
): ChatResume? {
  // Keyed by the dashboard, so a switch starts from "Ask" in the same frame rather than offering
  // the last dashboard's session until the first answer.
  var resume by remember(edits, urlPath) { mutableStateOf<ChatResume?>(null) }
  LaunchedEffect(edits, urlPath) {
    if (edits == null) return@LaunchedEffect
    while (true) {
      resume =
        try {
          chatResumeFor(edits.open(urlPath))
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // No connection or an older integration: nothing known to pick back up, so "Ask".
          null
        }
      delay(pollMillis)
    }
  }
  return resume
}

internal const val CHAT_RESUME_POLL_MILLIS = 10_000L

/**
 * The dashboard chat over an open dashboard: a button that opens a small panel for talking to
 * [agent] about what is on screen. It switches devices with Assist's tools when the agent has them,
 * and changes the dashboard as a draft drawn in place ([onDraft] names its session).
 *
 * With [drafts], each draft the agent submits to the chat's session shows in the thread as a card
 * ([ChatDraftCardView]): a small render of what changed, a one-line summary, and **Apply**, **Ask
 * for changes** and **Discard**, then "Applied · Undo" or "Replaced by a newer draft" as the
 * session moves on. While a turn runs, the session's steps and the agent's status show as chips.
 * [onContinueInClaude], where the host can open the Claude app, adds **Continue in Claude** to the
 * panel's menu, handed [continueInClaudePrompt].
 *
 * The one way in to the agent from a dashboard: the overflow menu carries no chat entry while this
 * button is shown. [onOpenSessions], when non-null, adds "Earlier chats" to the panel: the
 * dashboard's open and recent edit sessions, to pick one back up.
 *
 * While [resume] names a session that needs the person ([rememberChatResume]), the button says so
 * ("Resume", "Review draft") and [onResume] opens that session; a small "New chat" button beside it
 * still opens a fresh chat, with Earlier chats.
 */
@Composable
fun DashboardChat(
  agent: DashboardAgent,
  state: DashboardChatState,
  /** What is on screen as the person sends: asked afresh for each message. */
  screen: () -> ChatScreen,
  onDraft: (String) -> Unit,
  modifier: Modifier = Modifier,
  drafts: ChatDraftHost? = null,
  /** The home's states, for the cards a draft card draws. */
  snapshot: HaSnapshot = HaSnapshot(),
  onContinueInClaude: ((prompt: String) -> Unit)? = null,
  /**
   * Draws the cards the agent shows (`show_controls`): the host's own card renderer, with live
   * states and working taps. Without one, a card is named in words.
   */
  haCard: ChatCardRenderer = { card, slots, cardModifier ->
    PlainChatCard(card, slots, cardModifier)
  },
  onOpenSessions: (() -> Unit)? = null,
  resume: ChatResume? = null,
  onResume: (ChatResume) -> Unit = {},
) {
  state.edits = drafts?.edits
  // The attached session, live: its drafts become cards, and its steps the turn's chips.
  val watchedId = state.sessionId.takeIf { drafts != null }
  LaunchedEffect(drafts?.edits, watchedId) {
    val edits = drafts?.edits ?: return@LaunchedEffect
    val id = watchedId ?: return@LaunchedEffect
    while (true) {
      try {
        edits.watch(id).collect {
          // Applied or undone elsewhere (the agent's apply_draft): the dashboard changed.
          if (state.watchedSessionChanged(it)) drafts.onApplied()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Ended on another device, or the connection dropped: try again in a moment.
        if (e is ee.schimke.ha.client.agent.AgentSessionEndedException) return@LaunchedEffect
      }
      delay(3_000)
    }
  }
  var open by rememberSaveable { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  if (!open) {
    if (resume != null)
      // The session that needs the person leads; a fresh chat (and with it Earlier chats) stays
      // one tap away beside it.
      Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        SmallFloatingActionButton(
          onClick = {
            state.startNew()
            open = true
          },
        ) {
          Icon(Icons.Filled.Add, contentDescription = "New chat with ${agent.displayName}")
        }
        ExtendedFloatingActionButton(onClick = { onResume(resume) }) { Text(resume.label) }
      }
    else
      ExtendedFloatingActionButton(onClick = { open = true }, modifier = modifier) {
        Text("Ask ${agent.displayName}")
      }
    return
  }
  var text by rememberSaveable { mutableStateOf("") }
  Surface(
    modifier = modifier.widthIn(max = 420.dp).fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    tonalElevation = 3.dp,
    shadowElevation = 6.dp,
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          agent.displayName,
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1f),
        )
        onContinueInClaude?.let { handOff ->
          ChatOverflowMenu(
            onContinueInClaude = {
              val session = state.sessionId?.let { state.sessions[it] }
              handOff(
                continueInClaudePrompt(
                  state.urlPath ?: session?.urlPath,
                  state.sessionId,
                  state.lines.lastOrNull { it.fromPerson }?.text ?: session?.request,
                ),
              )
            },
          )
        }
        onOpenSessions?.let { TextButton(onClick = it) { Text("Earlier chats") } }
        IconButton(onClick = { open = false }) {
          Icon(Icons.Filled.Close, contentDescription = "Close the chat")
        }
      }
      val listState = rememberLazyListState()
      val composer = remember { FocusRequester() }
      val thread = chatThread(state, showSuggestions = drafts != null)
      LaunchedEffect(thread.size) {
        if (thread.isNotEmpty()) listState.animateScrollToItem(thread.size - 1)
      }
      if (state.lines.isEmpty() && state.draftCards.isEmpty())
        Text(
          chatHint(agent),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      else
        LazyColumn(
          // Cards need room: a chat holding some grows to show them. Weighted, not filling: it
          // takes what is left after the message box, so a tall reply scrolls and the box and
          // Send stay on screen on a small phone or over the keyboard.
          Modifier.weight(1f, fill = false)
            .heightIn(
              max =
                when {
                  state.lines.any { it.ui.isNotEmpty() } -> 520.dp
                  drafts != null -> 420.dp
                  else -> 280.dp
                },
            ),
          state = listState,
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(thread.size, key = { thread[it].key }) { i ->
            when (val item = thread[i]) {
              is ChatThreadItem.Line ->
                ChatLine(item.line, haCard, state.surfaceInputs) { event ->
                  scope.launch { state.send(eventMessage(event), screen(), onDraft) }
                }
              is ChatThreadItem.Draft ->
                drafts?.let { host ->
                  ChatDraftCardView(
                    item.card,
                    state.sessions[item.card.sessionId],
                    snapshot,
                    host,
                    busy = state.acting || state.busy,
                    problem = state.draftProblems[item.card.draftId],
                    onApply = {
                      scope.launch { if (state.apply(item.card)) host.onApplied() }
                    },
                    onAskForChanges = { composer.requestFocus() },
                    onDiscard = { scope.launch { state.discard(item.card) } },
                    onUndo = { scope.launch { if (state.undo(item.card)) host.onApplied() } },
                  )
                }
              is ChatThreadItem.Progress -> StepChips(item.steps, item.status)
              is ChatThreadItem.Suggestions ->
                SuggestedReplies(
                  item.status,
                  enabled = !state.busy && !state.acting,
                  // Apply it and Undo write to Home Assistant: not while writes are withheld.
                  canWrite = drafts?.writeBlockedReason == null,
                  onApply = {
                    scope.launch { if (state.apply(item.card)) drafts?.onApplied?.invoke() }
                  },
                  onSay = { said -> scope.launch { state.send(said, screen(), onDraft) } },
                  onUndo = {
                    scope.launch { if (state.undo(item.card)) drafts?.onApplied?.invoke() }
                  },
                )
            }
          }
        }
      Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
          text,
          { text = it },
          label = { Text("Message") },
          modifier = Modifier.weight(1f).focusRequester(composer),
          enabled = !state.busy,
          maxLines = 4,
        )
        if (state.busy)
          CircularProgressIndicator(
            Modifier.padding(12.dp).size(24.dp).semantics { contentDescription = "Thinking" },
          )
        else
          IconButton(
            enabled = text.isNotBlank(),
            onClick = {
              val said = text
              text = ""
              scope.launch { state.send(said, screen(), onDraft) }
            },
          ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
          }
      }
    }
  }
}

internal fun chatHint(agent: DashboardAgent): String =
  if (agent.assist == false)
    "Ask ${agent.displayName} to change this dashboard. To switch devices from here too, turn " +
      "on Assist for it in Home Assistant."
  else "Ask ${agent.displayName} to switch what you see here, or to change this dashboard."

/** One entry of the chat's thread, in the order the panel lists them. */
internal sealed interface ChatThreadItem {
  val key: String

  data class Line(val index: Int, val line: DashboardChatLine) : ChatThreadItem {
    override val key = "line-$index"
  }

  data class Draft(val card: ChatDraftCard) : ChatThreadItem {
    override val key = "draft-${card.sessionId}-${card.draftId}"
  }

  /** The running turn: its steps so far and the agent's status. */
  data class Progress(val steps: List<DashboardChatStep>, val status: String?) : ChatThreadItem {
    override val key = "progress"
  }

  /** Quick replies to the newest draft, while nothing has been said since it came. */
  data class Suggestions(val card: ChatDraftCard, val status: ChatDraftStatus) : ChatThreadItem {
    override val key = "suggestions-${card.draftId}-$status"
  }
}

/**
 * [state]'s lines with its draft cards among them (each after the lines said before it came), then,
 * while a turn runs, its progress, else replies to suggest for the newest draft.
 */
internal fun chatThread(state: DashboardChatState, showSuggestions: Boolean): List<ChatThreadItem> =
  buildList {
    val cards = state.draftCards.groupBy { it.afterLine }
    cards[0]?.forEach { add(ChatThreadItem.Draft(it)) }
    state.lines.forEachIndexed { i, line ->
      add(ChatThreadItem.Line(i, line))
      cards[i + 1]?.forEach { add(ChatThreadItem.Draft(it)) }
    }
    // Cards found while a reply was still on its way follow the last line.
    state.draftCards
      .filter { it.afterLine > state.lines.size }
      .forEach { add(ChatThreadItem.Draft(it)) }
    if (state.busy) {
      val session = state.sessionId?.let { state.sessions[it] }
      val status = session?.agent?.status?.takeIf { it.isNotBlank() } ?: "Thinking…"
      add(ChatThreadItem.Progress(state.turnSteps.map { it.asChatStep() }, status))
      return@buildList
    }
    val newest = state.draftCards.lastOrNull() ?: return@buildList
    if (!showSuggestions || newest.afterLine < state.lines.size) return@buildList
    val status = chatDraftStatus(newest, state.sessions[newest.sessionId])
    if (status == ChatDraftStatus.New || status == ChatDraftStatus.Applied)
      add(ChatThreadItem.Suggestions(newest, status))
  }

/**
 * Replies to suggest after a draft: **Apply it** and **Make it smaller** while it waits (Apply it
 * is the card's Apply; Make it smaller is said to the agent), **Undo** once applied. Apply it and
 * Undo write to Home Assistant, so they are left out unless [canWrite].
 */
@Composable
private fun SuggestedReplies(
  status: ChatDraftStatus,
  enabled: Boolean,
  canWrite: Boolean,
  onApply: () -> Unit,
  onSay: (String) -> Unit,
  onUndo: () -> Unit,
) {
  FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
  ) {
    if (status == ChatDraftStatus.New) {
      if (canWrite)
        SuggestionChip(enabled = enabled, onClick = onApply, label = { Text("Apply it") })
      SuggestionChip(
        enabled = enabled,
        onClick = { onSay("Make it smaller") },
        label = { Text("Make it smaller") },
      )
    }
    if (status == ChatDraftStatus.Applied && canWrite)
      SuggestionChip(enabled = enabled, onClick = onUndo, label = { Text("Undo") })
  }
}

/** The panel's ⋮ menu: Continue in Claude. */
@Composable
private fun ChatOverflowMenu(onContinueInClaude: () -> Unit) {
  var menu by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { menu = true }) {
      Icon(Icons.Filled.MoreVert, contentDescription = "More chat options")
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      DropdownMenuItem(
        text = { Text("Continue in Claude") },
        onClick = {
          menu = false
          onContinueInClaude()
        },
      )
    }
  }
}

@Composable
private fun ChatLine(
  line: DashboardChatLine,
  haCard: ChatCardRenderer,
  inputs: MutableMap<String, ChatSurfaceInput>,
  onEvent: (A2uiEvent) -> Unit,
) {
  // One layout per lazy item: its children would otherwise be drawn over each other.
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (!line.fromPerson && line.steps.isNotEmpty()) StepChips(line.steps)
    ChatBubble(line)
    line.ui.forEach { surface ->
      val model = inputs[surface.surfaceId]?.takeIf { it.sent == surface }?.model ?: surface
      ChatSurface(
        surface = model,
        haCard = haCard,
        onEvent = onEvent,
        onModelChange = { inputs[surface.surfaceId] = ChatSurfaceInput(surface, it) },
      )
    }
  }
}

@Composable
private fun ChatBubble(line: DashboardChatLine) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth(),
    horizontalArrangement = if (line.fromPerson) Arrangement.End else Arrangement.Start,
  ) {
    Surface(
      color =
        when {
          line.error -> colors.errorContainer
          line.fromPerson -> colors.primaryContainer
          else -> colors.surfaceContainerHighest
        },
      shape = MaterialTheme.shapes.medium,
      modifier = Modifier.widthIn(max = 320.dp),
    ) {
      // The agent writes a little markdown: bold, lists, inline code and links.
      val link = colors.primary
      val code = colors.surfaceContainerHigh
      val text =
        remember(line.text, line.fromPerson, link, code) {
          if (line.fromPerson) AnnotatedString(line.text) else chatMarkdown(line.text, link, code)
        }
      Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      )
    }
  }
}

/**
 * A [DashboardChatState] for the dashboard [urlPath], kept while it is open; [key] is what asks
 * (the connection or session), and [ask] the call with the dashboard filled in.
 */
@Composable
fun rememberDashboardChat(
  key: Any,
  urlPath: String?,
  ask:
    suspend (
      text: String,
      urlPath: String?,
      view: String?,
      entityIds: List<String>,
      conversationId: String?,
      sessionId: String?,
    ) -> DashboardChatReply,
): DashboardChatState =
  remember(key, urlPath) {
    DashboardChatState { text, view, entityIds, conversationId, sessionId ->
      ask(text, urlPath, view, entityIds, conversationId, sessionId)
    }
      .also { it.urlPath = urlPath }
  }
