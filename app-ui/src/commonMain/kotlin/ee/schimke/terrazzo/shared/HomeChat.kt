package ee.schimke.terrazzo.shared

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The home chat: Home Assistant's agent asked about the home, on its own rather than over a
 * dashboard (its launcher icon, a chat bubble). The thread, the cards the agent shows and A2UI's
 * components are the dashboard chat's ([ChatLine]).
 *
 * [voice], where the host has a microphone, adds talking: the mic starts it, and the row above the
 * composer says what it is doing. [note], when set, is one line over the thread (reconnecting).
 * [onOpenDraft] opens a dashboard draft the agent made when asked to change one.
 *
 * [overDashboard] when it was opened over a dashboard, whose contents the agent is told: [prompts]
 * then stay at hand above the composer once the thread has begun, for one tap.
 */
@Composable
fun HomeChatPanel(
  agent: DashboardAgent,
  state: DashboardChatState,
  haCard: ChatCardRenderer,
  modifier: Modifier = Modifier,
  menu: List<ChatMenuItem> = emptyList(),
  voice: VoiceConversation? = null,
  /** Starts [voice], once the host has the microphone permission. */
  onTalk: () -> Unit = { voice?.talk() },
  note: String? = null,
  /** Messages can't be sent now (no connection). */
  canSend: Boolean = true,
  onOpenDraft: ((sessionId: String) -> Unit)? = null,
  /**
   * Empties the chat, once the person has confirmed it. There is one chat, so no list of others.
   */
  onReset: () -> Unit = state::startNew,
  /** The app's controls lock, where the host has one. */
  lock: ControlsLock? = null,
  /** What to offer to ask, a tap each. */
  prompts: List<String> = HOME_CHAT_STARTERS,
  overDashboard: Boolean = false,
  /** The host's own buttons at the end of the header: closing or moving the chat. */
  actions: @Composable RowScope.() -> Unit = {},
  /** Puts the cursor in the message box as the chat opens, where there is a real keyboard. */
  focused: Boolean = false,
  /** Opens a page of Home Assistant, by its path, that puts a [voice] problem right. */
  onOpenSettings: ((path: String) -> Unit)? = null,
  /** Acts on what the agent says would help it, where the host can. */
  advice: AdviceHost? = null,
) {
  val panelScope = rememberCoroutineScope()
  val scope = state.scope ?: panelScope
  val talking = voice != null && voice.phase != VoicePhase.Off
  val composer = remember { FocusRequester() }
  // Typing instead of talking: the message box takes the cursor once it is back.
  var typing by remember { mutableStateOf(focused) }
  LaunchedEffect(typing, talking) {
    if (typing && !talking) {
      composer.requestFocus()
      typing = false
    }
  }
  fun send(text: String) {
    if (canSend) scope.launch { state.send(text, ChatScreen(), onDraft = {}) }
  }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(agent.displayName, style = MaterialTheme.typography.titleMedium)
        if (overDashboard)
          Text(
            "Can see this dashboard",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
      }
      if (state.lines.isNotEmpty()) ResetButton(agent.displayName, onReset)
      lock?.let { ControlsLockToggle(it.unlocked, it.onUnlockedChange) }
      ChatMenu(menu)
      actions()
    }
    note?.let {
      Text(
        it,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
      )
    }
    if (state.lines.isEmpty())
      Starters(
        homeChatHint(agent, lock, overDashboard),
        prompts,
        canSend,
        ::send,
        Modifier.weight(1f),
      ) {
        AdviceAhead(agent, state, advice, scope)
      }
    else
      Thread(
        state,
        haCard,
        scope,
        onOpenDraft,
        advice,
        canSend,
        showWorking = !talking,
        Modifier.weight(1f),
      )
    if (voice != null && talking)
      VoicePanel(
        voice,
        onTalk,
        onType = {
          typing = true
          voice.stop()
        },
      )
    else {
      voice?.let { VoiceNote(it, onOpenSettings) }
      if (overDashboard && state.lines.isNotEmpty() && state.typed.isEmpty())
        PromptRow(prompts, canSend && !state.busy, ::send)
      ChatComposer(
        state,
        ::send,
        Modifier.focusRequester(composer),
        canSend = canSend,
        onTalk = onTalk.takeIf { voice != null },
      )
    }
  }
}

private fun homeChatHint(agent: DashboardAgent, lock: ControlsLock?, overDashboard: Boolean) =
  (if (overDashboard) "Ask about what's on this dashboard, or anything in your home."
  else "Ask about your home, or say what to switch.") +
    when {
      agent.assist == false ->
        " ${agent.displayName} can't switch devices yet: turn that on under “Change agent”."
      lock?.unlocked == false ->
        " Controls are locked: tap the lock to let ${agent.displayName} switch things."
      else -> ""
    }

/** An empty chat: what it is for, and [prompts] to begin with. */
@Composable
internal fun Starters(
  hint: String,
  prompts: List<String>,
  enabled: Boolean,
  onSend: (String) -> Unit,
  modifier: Modifier,
  /** Between [hint] and [prompts]. */
  notice: @Composable () -> Unit = {},
) {
  Column(
    modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("How can I help?", style = MaterialTheme.typography.titleLarge)
    Text(
      hint,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    notice()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      prompts.forEach { Prompt(it, enabled, onSend) }
    }
  }
}

/** What to put right with [agent] before it gets in the way, for an administrator to tap. */
@Composable
internal fun AdviceAhead(
  agent: DashboardAgent,
  state: DashboardChatState,
  host: AdviceHost?,
  scope: CoroutineScope,
) {
  val advice = agent.advice?.takeIf { host != null } ?: return
  OutlinedCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(advice.text, style = MaterialTheme.typography.bodyMedium)
      AdviceButton(advice, { host?.let { scope.launch { state.take(advice, it) } } }, state.fixing)
    }
  }
}

/** [prompts] in one line above the composer, scrolling sideways. */
@Composable
private fun PromptRow(prompts: List<String>, enabled: Boolean, onSend: (String) -> Unit) {
  Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    prompts.forEach { Prompt(it, enabled, onSend) }
  }
}

@Composable
private fun Prompt(text: String, enabled: Boolean, onSend: (String) -> Unit) {
  SuggestionChip(enabled = enabled, onClick = { onSend(text) }, label = { Text(text) })
}

@Composable
private fun Thread(
  state: DashboardChatState,
  haCard: ChatCardRenderer,
  scope: CoroutineScope,
  onOpenDraft: ((String) -> Unit)?,
  advice: AdviceHost?,
  canSend: Boolean,
  /** False while the voice panel says that the agent is at work. */
  showWorking: Boolean,
  modifier: Modifier,
) {
  val listState = rememberLazyListState()
  val working = state.busy && showWorking
  val count = state.lines.size + if (working) 1 else 0
  // The newest is read from its start: a reply's cards can be taller than a half-height window.
  LaunchedEffect(state.lines.size, working) {
    if (count > 0) listState.animateScrollToItem(count - 1)
  }
  LazyColumn(
    modifier.fillMaxWidth(),
    state = listState,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    items(state.lines.size, key = { "line-$it" }) { i ->
      val line = state.lines[i]
      Column {
        ChatLine(
          line,
          haCard,
          state.surfaceInputs,
          onAdvice =
            advice?.let { host -> { taken -> scope.launch { state.take(taken, host, line) } } },
          fixing = state.fixing,
        ) { event ->
          scope.launch { state.send(eventMessage(event), ChatScreen(), onDraft = {}) }
        }
        val draft = state.sessionId
        if (onOpenDraft != null && draft != null && i == state.lines.lastIndex && !line.fromPerson)
          TextButton(onClick = { onOpenDraft(draft) }) { Text("Review the dashboard draft") }
        if (i == state.lines.lastIndex && state.failedMessage != null)
          TryAgain(canSend) { scope.launch { state.retry(ChatScreen(), onDraft = {}) } }
      }
    }
    if (working) item(key = "progress") { ChatWorking(since = state.askedAt) }
  }
}

/** Why the last conversation ended by itself, above the message box it left. */
@Composable
private fun VoiceNote(voice: VoiceConversation, onOpenSettings: ((String) -> Unit)?) {
  val problem = voice.problem
  if (problem == null && !voice.heardNothing) return
  Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
    Text(
      problem ?: "I didn't hear anything. Tap the mic to try again.",
      style = MaterialTheme.typography.bodyMedium,
      color =
        if (problem != null) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val settings = voice.problemSettings
    if (settings != null && onOpenSettings != null)
      TextButton(onClick = { onOpenSettings(settings) }) { Text("Open voice settings") }
  }
}

@Composable
private fun ResetButton(agentName: String, onReset: () -> Unit) {
  var asking by remember { mutableStateOf(false) }
  TextButton(onClick = { asking = true }) { Text("Reset") }
  if (asking)
    AlertDialog(
      onDismissRequest = { asking = false },
      title = { Text("Start over?") },
      text = { Text("This clears the chat, and $agentName forgets what was said in it.") },
      confirmButton = {
        TextButton(
          onClick = {
            asking = false
            onReset()
          },
        ) {
          Text("Reset chat")
        }
      },
      dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}
