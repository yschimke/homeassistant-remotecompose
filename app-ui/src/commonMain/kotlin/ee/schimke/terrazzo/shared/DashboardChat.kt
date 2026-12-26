package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.ViewSidebar
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.a2ui.A2uiEvent
import ee.schimke.ha.client.dashboard.AgentAdvice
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
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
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
  openState: MutableState<Boolean> = mutableStateOf(false),
  typedState: MutableState<String> = mutableStateOf(""),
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

  /**
   * Where sends, applies and undos run: kept with this state, not with the panel, so closing the
   * chat or moving it between docked and floating doesn't cancel a reply on its way. Null in a test
   * that builds the state itself; the panel's own scope stands in.
   */
  var scope: CoroutineScope? = null

  var busy by mutableStateOf(false)
    private set

  /** When the running turn was sent, for how long to say it has taken; null while none runs. */
  var askedAt: TimeMark? by mutableStateOf(null)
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

  /**
   * Whether the chat is open, rather than its "Ask" button. [rememberDashboardChat] keeps it, and
   * [typed], across an activity's recreation (a phone turned).
   */
  var open by openState

  /** What the person has typed and not sent: kept while the chat moves, docked or floating. */
  var typed by typedState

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
    askedAt = null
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

  /** What to say again when the newest reply is a failure: the message it answered. */
  val failedMessage: String?
    get() =
      if (busy || lines.lastOrNull()?.error != true) null
      else lines.getOrNull(lines.lastIndex - 1)?.takeIf { it.fromPerson }?.text

  /** Sends [failedMessage] again, in place of the attempt that failed. */
  suspend fun retry(screen: ChatScreen, onDraft: (String) -> Unit) {
    val again = failedMessage ?: return
    // Draft cards keep their place in the thread: they stand after a number of lines.
    lines.removeAt(lines.lastIndex)
    lines.removeAt(lines.lastIndex)
    draftCards.forEachIndexed { i, card ->
      if (card.afterLine > lines.size) draftCards[i] = card.copy(afterLine = lines.size)
    }
    send(again, screen, onDraft)
  }

  /** Puts back [said], the thread as it was kept, when nothing has been said since. */
  fun restore(said: List<DashboardChatLine>) {
    if (lines.isEmpty()) lines += said
  }

  /** An [AdviceHost.fix] is being made. */
  var fixing by mutableStateOf(false)
    private set

  /**
   * Takes [advice], from the reply [line] or, with none, from before anything was said: opens its
   * page, or has Terrazzo make the change and says in the thread how that went.
   */
  suspend fun take(advice: AgentAdvice, host: AdviceHost, line: DashboardChatLine? = null) {
    advice.path?.let(host.open)
    val fix = advice.fix ?: return
    if (fixing) return
    fixing = true
    val chat = generation
    try {
      host.fix(fix)
      if (chat != generation || line == null) return
      val at = lines.indexOf(line)
      if (at >= 0) lines[at] = line.copy(advice = null)
      lines += DashboardChatLine(fromPerson = false, text = "That's set up. Ask me again.")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (chat == generation)
        lines +=
          DashboardChatLine(
            fromPerson = false,
            text = "Home Assistant couldn't change that: ${e.message ?: "try again"}",
            error = true,
          )
    } finally {
      fixing = false
    }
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
    askedAt = TimeSource.Monotonic.markNow()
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
          advice = reply.advice,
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
        askedAt = null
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
fun eventMessage(event: A2uiEvent): String {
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
  /**
   * The chat's place, open: [ChatPlacement.Docked] fills [modifier] beside the dashboard (the
   * host's [DashboardWithChat] lays it out); otherwise it takes the room it is given, the whole of
   * it on a phone ([ChatPlacement.Sheet]) or a tall panel over the dashboard on a wider screen.
   */
  docked: Boolean = false,
  /** Moves the chat between docked and floating; null where it can't dock (a phone, no room). */
  onDockedChange: ((Boolean) -> Unit)? = null,
  /** The app's controls lock, where the host has one. */
  lock: ControlsLock? = null,
  /** Acts on what the agent says would help it, where the host can. */
  advice: AdviceHost? = null,
  /**
   * Whether the closed chat shows its "Ask" button. False for a host whose own bar opens an agent
   * chat and whose menu opens this one: only a session that needs the person ([resume]) is then
   * worth covering the dashboard for.
   */
  askButton: Boolean = true,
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
  if (!state.open) {
    if (resume != null)
      // The session that needs the person leads; a fresh chat (and with it Earlier chats) stays
      // one tap away beside it.
      Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (askButton)
          SmallFloatingActionButton(
            onClick = {
              state.startNew()
              state.open = true
            },
          ) {
            Icon(Icons.Filled.Add, contentDescription = "New chat with ${agent.displayName}")
          }
        ExtendedFloatingActionButton(onClick = { onResume(resume) }) { Text(resume.label) }
      }
    else if (askButton)
      ExtendedFloatingActionButton(onClick = { state.open = true }, modifier = modifier) {
        Text("Ask ${agent.displayName}")
      }
    return
  }
  if (docked)
    ChatPanel(
      agent,
      state,
      screen,
      onDraft,
      drafts,
      snapshot,
      onContinueInClaude,
      haCard,
      onOpenSessions,
      ChatPlacement.Docked,
      onDockedChange,
      lock,
      advice,
      modifier,
    )
  else
    BoxWithConstraints(modifier) {
      // A phone's chat is the screen; a wider one's is a tall panel, never a little window.
      val placement = if (maxWidth < SHEET_BELOW) ChatPlacement.Sheet else ChatPlacement.Floating
      ChatPanel(
        agent,
        state,
        screen,
        onDraft,
        drafts,
        snapshot,
        onContinueInClaude,
        haCard,
        onOpenSessions,
        placement,
        onDockedChange,
        lock,
        advice,
        when (placement) {
          ChatPlacement.Sheet -> Modifier.fillMaxSize()
          else ->
            Modifier.width(FLOATING_WIDTH.coerceAtMost(maxWidth))
              .fillMaxHeight()
              .heightIn(max = FLOATING_MAX_HEIGHT)
        },
      )
    }
}

/** Where the open chat sits. */
enum class ChatPlacement {
  /** All of a phone's screen. */
  Sheet,
  /** A tall panel over the dashboard, in its corner. */
  Floating,
  /** A full-height pane beside the dashboard, which makes room for it. */
  Docked,
}

/** Narrower than this, the open chat is the whole screen. */
internal val SHEET_BELOW = 600.dp

/** The floating panel's width, and the most of its height it takes. */
internal val FLOATING_WIDTH = 460.dp
internal val FLOATING_MAX_HEIGHT = 900.dp

/** Wide enough to dock the chat and still show the dashboard beside it. */
internal val DOCK_FROM = 900.dp

/**
 * [content] (the dashboard) with the chat [chat] draws: docked beside it when the person chose that
 * and there is room ([DOCK_FROM]), the dashboard narrowing to make room; otherwise over it. The
 * dashboard keeps its place in the layout either way, so it keeps its scroll and state.
 */
@Composable
fun DashboardWithChat(
  state: DashboardChatState,
  docked: Boolean,
  modifier: Modifier = Modifier,
  /** False while the host hides the chat (customizing): no pane is held for it then. */
  shown: Boolean = true,
  content: @Composable (Modifier) -> Unit,
  chat: @Composable (modifier: Modifier, docked: Boolean, canDock: Boolean) -> Unit,
) {
  BoxWithConstraints(modifier) {
    val canDock = maxWidth >= DOCK_FROM
    val inPane = canDock && docked && state.open && shown
    val paneWidth = (maxWidth * 0.36f).coerceIn(380.dp, 560.dp)
    // An open chat on a phone is the whole screen, edge to edge; elsewhere it keeps a margin.
    val edge = if (state.open && maxWidth < SHEET_BELOW) 0.dp else 16.dp
    Row(Modifier.fillMaxSize()) {
      Box(Modifier.weight(1f).fillMaxHeight()) {
        content(Modifier.fillMaxSize())
        if (!inPane) chat(Modifier.align(Alignment.BottomEnd).padding(edge), false, canDock)
      }
      if (inPane) {
        VerticalDivider()
        chat(Modifier.width(paneWidth).fillMaxHeight(), true, canDock)
      }
    }
  }
}

@Composable
private fun ChatPanel(
  agent: DashboardAgent,
  state: DashboardChatState,
  screen: () -> ChatScreen,
  onDraft: (String) -> Unit,
  drafts: ChatDraftHost?,
  snapshot: HaSnapshot,
  onContinueInClaude: ((prompt: String) -> Unit)?,
  haCard: ChatCardRenderer,
  onOpenSessions: (() -> Unit)?,
  placement: ChatPlacement,
  onDockedChange: ((Boolean) -> Unit)?,
  lock: ControlsLock?,
  advice: AdviceHost?,
  modifier: Modifier,
) {
  val panelScope = rememberCoroutineScope()
  val scope = state.scope ?: panelScope
  Surface(
    modifier = modifier,
    shape = if (placement == ChatPlacement.Floating) MaterialTheme.shapes.large else RectangleShape,
    tonalElevation = if (placement == ChatPlacement.Docked) 1.dp else 3.dp,
    shadowElevation = if (placement == ChatPlacement.Floating) 6.dp else 0.dp,
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          agent.displayName,
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1f),
        )
        lock?.let { ControlsLockToggle(it.unlocked, it.onUnlockedChange) }
        ChatMenu(
          buildList {
            onOpenSessions?.let { add(ChatMenuItem("Earlier chats", it)) }
            onContinueInClaude?.let { handOff ->
              add(
                ChatMenuItem("Continue in Claude") {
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
          },
        )
        if (onDockedChange != null && placement != ChatPlacement.Sheet) {
          val dock = placement == ChatPlacement.Floating
          IconButton(onClick = { onDockedChange(dock) }) {
            Icon(
              if (dock) Icons.Filled.ViewSidebar else Icons.Filled.PictureInPicture,
              contentDescription = if (dock) "Dock the chat" else "Float the chat",
            )
          }
        }
        IconButton(onClick = { state.open = false }) {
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
        Starters(
          chatHint(agent),
          DASHBOARD_CHAT_STARTERS,
          enabled = !state.busy,
          onSend = { said -> scope.launch { state.send(said, screen(), onDraft) } },
          Modifier.weight(1f),
        ) {
          AdviceAhead(agent, state, advice, scope)
        }
      else
        LazyColumn(
          // The thread takes all the room the message box leaves: a tall reply scrolls, and the
          // box and Send stay on screen on a small phone or over the keyboard.
          Modifier.weight(1f).fillMaxWidth(),
          state = listState,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(thread.size, key = { thread[it].key }) { i ->
            when (val item = thread[i]) {
              is ChatThreadItem.Line ->
                Column {
                  ChatLine(
                    item.line,
                    haCard,
                    state.surfaceInputs,
                    onAdvice =
                      advice?.let { host ->
                        { taken -> scope.launch { state.take(taken, host, item.line) } }
                      },
                    fixing = state.fixing,
                  ) { event ->
                    scope.launch { state.send(eventMessage(event), screen(), onDraft) }
                  }
                  if (item.index == state.lines.lastIndex && state.failedMessage != null)
                    TryAgain { scope.launch { state.retry(screen(), onDraft) } }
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
              is ChatThreadItem.Progress ->
                Column {
                  StepChips(item.steps)
                  ChatWorking(item.status, state.askedAt)
                }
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
      ChatComposer(
        state,
        onSend = { said -> scope.launch { state.send(said, screen(), onDraft) } },
        Modifier.focusRequester(composer),
      )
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
      val status = session?.agent?.status?.takeIf { it.isNotBlank() }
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

@Composable
fun ChatLine(
  line: DashboardChatLine,
  haCard: ChatCardRenderer,
  inputs: MutableMap<String, ChatSurfaceInput>,
  /** Takes the reply's advice, where the host can; its button is disabled while [fixing]. */
  onAdvice: ((AgentAdvice) -> Unit)? = null,
  fixing: Boolean = false,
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
    line.advice?.let { AdviceButton(it, onAdvice, fixing) }
  }
}

/** What a host does about an [AgentAdvice]: [open]s its page, or makes its change ([fix]). */
class AdviceHost(val open: (path: String) -> Unit, val fix: suspend (fix: String) -> Unit)

@Composable
internal fun AdviceButton(
  advice: AgentAdvice,
  onAdvice: ((AgentAdvice) -> Unit)?,
  fixing: Boolean,
) {
  val label = advice.label ?: return
  if (onAdvice == null) return
  OutlinedButton(onClick = { onAdvice(advice) }, enabled = !fixing) {
    Text(if (fixing && advice.fix != null) "Setting that up…" else label)
  }
}

/** Under a reply that failed. */
@Composable
internal fun TryAgain(enabled: Boolean = true, onRetry: () -> Unit) {
  TextButton(onClick = onRetry, enabled = enabled) { Text("Try again") }
}

/**
 * What was said: the person's words in a bubble on the right, the agent's as plain text across the
 * thread, which is where its cards go too. A failure stands on the error colour.
 */
@Composable
private fun ChatBubble(line: DashboardChatLine) {
  val colors = MaterialTheme.colorScheme
  // The agent writes a little markdown: bold, lists, inline code and links.
  val link = colors.primary
  val code = colors.surfaceContainerHigh
  val text =
    remember(line.text, line.fromPerson, link, code) {
      if (line.fromPerson) AnnotatedString(line.text) else chatMarkdown(line.text, link, code)
    }
  // A mouse selects text; a finger's long press is the message's menu.
  val pointer = LocalDesktopStyle.current != null
  val words: @Composable (Modifier) -> Unit = { modifier ->
    val said =
      @Composable { Text(text, style = MaterialTheme.typography.bodyLarge, modifier = modifier) }
    if (pointer) SelectionContainer { said() } else said()
  }
  when {
    line.fromPerson ->
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        // A bubble takes the panel's width less a margin on the other side.
        Spacer(Modifier.width(48.dp))
        CopyMenu(text.text, Modifier.weight(1f, fill = false).widthIn(max = 560.dp)) {
          Surface(color = colors.primaryContainer, shape = PersonBubble) {
            words(Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
          }
        }
      }
    line.error ->
      CopyMenu(text.text) {
        Surface(color = colors.errorContainer, shape = MaterialTheme.shapes.medium) {
          words(Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        }
      }
    // Up to a readable line, however wide the chat.
    else ->
      CopyMenu(text.text, Modifier.widthIn(max = 640.dp)) {
        words(Modifier.padding(vertical = 4.dp))
      }
  }
}

/** Its corner points at who said it. */
private val PersonBubble = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)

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
): DashboardChatState {
  // Outlives the panel, which leaves composition when the chat closes, docks or floats.
  val scope = rememberCoroutineScope()
  // Saved, so a phone turned mid-sentence comes back with the chat open and the words kept.
  val open = rememberSaveable(urlPath) { mutableStateOf(false) }
  val typed = rememberSaveable(urlPath) { mutableStateOf("") }
  return remember(key, urlPath) {
    DashboardChatState(openState = open, typedState = typed) {
        text,
        view,
        entityIds,
        conversationId,
        sessionId ->
        ask(text, urlPath, view, entityIds, conversationId, sessionId)
      }
      .also {
        it.urlPath = urlPath
        it.scope = scope
      }
  }
}
