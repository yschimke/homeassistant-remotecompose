package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the home chat offers to ask before anything was said. */
internal val HOME_CHAT_STARTERS =
  listOf("What's on right now?", "Is everything closed?", "How warm is it inside?")

/** One entry of the home chat's ⋮ menu. */
data class ChatMenuItem(val label: String, val onClick: () -> Unit)

/**
 * The home chat: Home Assistant's agent asked about the home, on its own rather than over a
 * dashboard (its launcher icon, a chat bubble). The thread, the cards the agent shows and A2UI's
 * components are the dashboard chat's ([ChatLine]).
 *
 * [voice], where the host has a microphone, adds talking: the mic starts it, and the row above the
 * composer says what it is doing. [note], when set, is one line over the thread (reconnecting).
 * [onOpenDraft] opens a dashboard draft the agent made when asked to change one.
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
) {
  val panelScope = rememberCoroutineScope()
  val scope = state.scope ?: panelScope
  val talking = voice != null && voice.phase != VoicePhase.Off
  fun send(text: String) {
    if (canSend) scope.launch { state.send(text, ChatScreen(), onDraft = {}) }
  }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        agent.displayName,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.weight(1f),
      )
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
    if (state.lines.isEmpty()) Starters(agent, lock, canSend, ::send, Modifier.weight(1f))
    else Thread(state, haCard, scope, onOpenDraft, Modifier.weight(1f))
    if (voice != null && talking) VoiceBar(voice, onTalk)
    else {
      voice?.problem?.let {
        Text(
          it,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
      Composer(state, canSend, ::send, onTalk.takeIf { voice != null })
    }
  }
}

@Composable
private fun Starters(
  agent: DashboardAgent,
  lock: ControlsLock?,
  enabled: Boolean,
  onSend: (String) -> Unit,
  modifier: Modifier,
) {
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(
      when {
        agent.assist == false ->
          "Ask about your home. ${agent.displayName} can't switch devices yet: turn that on under " +
            "“Change agent”."
        lock?.unlocked == false ->
          "Ask about your home. Controls are locked: tap the lock to let ${agent.displayName} " +
            "switch things."
        else -> "Ask about your home, or say what to switch."
      },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    HOME_CHAT_STARTERS.forEach { text ->
      SuggestionChip(enabled = enabled, onClick = { onSend(text) }, label = { Text(text) })
    }
  }
}

@Composable
private fun Thread(
  state: DashboardChatState,
  haCard: ChatCardRenderer,
  scope: CoroutineScope,
  onOpenDraft: ((String) -> Unit)?,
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
        ChatLine(line, haCard, state.surfaceInputs) { event ->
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

@Composable
private fun Composer(
  state: DashboardChatState,
  canSend: Boolean,
  onSend: (String) -> Unit,
  onTalk: (() -> Unit)?,
) {
  fun submit() {
    val said = state.typed
    if (said.isBlank() || state.busy || !canSend) return
    state.typed = ""
    onSend(said)
  }
  Row(verticalAlignment = Alignment.CenterVertically) {
    OutlinedTextField(
      state.typed,
      { state.typed = it },
      placeholder = { Text("Message") },
      modifier = Modifier.weight(1f).semantics { contentDescription = "Message" },
      maxLines = 4,
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
      keyboardActions = KeyboardActions(onSend = { submit() }),
    )
    when {
      state.busy ->
        CircularProgressIndicator(
          Modifier.padding(12.dp).size(24.dp).semantics { contentDescription = "Thinking" },
        )
      state.typed.isBlank() && onTalk != null ->
        IconButton(enabled = canSend, onClick = onTalk) {
          Icon(Icons.Filled.Mic, contentDescription = "Talk")
        }
      else ->
        IconButton(enabled = canSend && state.typed.isNotBlank(), onClick = ::submit) {
          Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
        }
    }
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

@Composable
private fun ChatMenu(items: List<ChatMenuItem>) {
  if (items.isEmpty()) return
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }) {
      Icon(Icons.Filled.MoreVert, contentDescription = "More chat options")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      items.forEach { item ->
        DropdownMenuItem(
          text = { Text(item.label) },
          onClick = {
            open = false
            item.onClick()
          },
        )
      }
    }
  }
}
