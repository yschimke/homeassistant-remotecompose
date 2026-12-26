package ee.schimke.terrazzo.shared

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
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
  /** Acts on what the agent says would help it, where the host can. */
  advice: AdviceHost? = null,
) {
  val panelScope = rememberCoroutineScope()
  val scope = state.scope ?: panelScope
  val talking = voice != null && voice.phase != VoicePhase.Off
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
    else Thread(state, haCard, scope, onOpenDraft, advice, Modifier.weight(1f))
    if (voice != null && talking) VoiceBar(voice, onTalk)
    else {
      voice?.problem?.let {
        Text(
          it,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
      if (overDashboard && state.lines.isNotEmpty() && state.typed.isEmpty())
        PromptRow(prompts, canSend && !state.busy, ::send)
      ChatComposer(state, ::send, canSend = canSend, onTalk = onTalk.takeIf { voice != null })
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
  modifier: Modifier,
) {
  val listState = rememberLazyListState()
  val count = state.lines.size + if (state.busy) 1 else 0
  // The newest is read from its start: a reply's cards can be taller than a half-height window.
  LaunchedEffect(count, state.busy) { if (count > 0) listState.animateScrollToItem(count - 1) }
  LazyColumn(
    modifier.fillMaxWidth(),
    state = listState,
    verticalArrangement = Arrangement.spacedBy(8.dp),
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
      }
    }
    if (state.busy) item(key = "progress") { StepChips(emptyList(), "Thinking…") }
  }
}

/** The voice chat in place of the composer: what it is doing, the words heard, and Stop. */
@Composable
private fun VoiceBar(voice: VoiceConversation, onTalk: () -> Unit) {
  Surface(
    color = MaterialTheme.colorScheme.secondaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        when (voice.phase) {
          VoicePhase.Listening -> voice.heard.ifBlank { "Listening…" }
          VoicePhase.Thinking -> "Thinking…"
          VoicePhase.Speaking -> "Speaking. Tap the mic to interrupt."
          VoicePhase.Off -> ""
        },
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.weight(1f),
      )
      if (voice.phase == VoicePhase.Speaking)
        IconButton(onClick = onTalk) {
          Icon(Icons.Filled.Mic, contentDescription = "Interrupt and talk")
        }
      FilledIconButton(onClick = voice::stop) {
        Icon(Icons.Filled.Stop, contentDescription = "Stop talking")
      }
    }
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
