package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/**
 * The message field at the foot of every chat, holding [state]'s unsent words. Send is on the
 * keyboard and in the field; while it is empty the field offers [onTalk] instead, where the host
 * has a microphone. It stays editable while a reply is on its way, so the next message can be
 * written meanwhile.
 */
@Composable
internal fun ChatComposer(
  state: DashboardChatState,
  onSend: (String) -> Unit,
  modifier: Modifier = Modifier,
  canSend: Boolean = true,
  onTalk: (() -> Unit)? = null,
) {
  val focus = LocalFocusManager.current
  val keyboardShown = WindowInsets.ime.getBottom(LocalDensity.current) > 0
  fun submit() {
    val said = state.typed
    if (said.isBlank() || state.busy || !canSend) return
    state.typed = ""
    // An on-screen keyboard covers the room the reply needs; a real one keeps typing.
    if (keyboardShown) focus.clearFocus()
    onSend(said)
  }
  OutlinedTextField(
    state.typed,
    { state.typed = it },
    placeholder = { Text("Message") },
    modifier = modifier.fillMaxWidth().semantics { contentDescription = "Message" },
    shape = RoundedCornerShape(28.dp),
    maxLines = 4,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
    keyboardActions = KeyboardActions(onSend = { submit() }),
    trailingIcon = {
      when {
        state.busy ->
          CircularProgressIndicator(
            Modifier.padding(12.dp).size(24.dp).semantics { contentDescription = "Thinking" },
          )
        state.typed.isBlank() && onTalk != null ->
          IconButton(enabled = canSend, onClick = onTalk) {
            Icon(Icons.Filled.Mic, contentDescription = "Talk")
          }
        else -> {
          val ready = canSend && state.typed.isNotBlank()
          IconButton(enabled = ready, onClick = ::submit) {
            Icon(
              Icons.AutoMirrored.Filled.Send,
              contentDescription = "Send",
              tint =
                if (ready) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
          }
        }
      }
    },
  )
}

/** One entry of a chat's ⋮ menu. */
data class ChatMenuItem(val label: String, val onClick: () -> Unit)

/** A chat's ⋮ menu; nothing while it would be empty. */
@Composable
internal fun ChatMenu(items: List<ChatMenuItem>) {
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
