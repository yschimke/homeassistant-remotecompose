package ee.schimke.terrazzo.shared

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

/**
 * The host's controls lock, for a chat to show and obey: while not [unlocked], its cards don't
 * switch and its agent only looks things up.
 */
class ControlsLock(val unlocked: Boolean, val onUnlockedChange: (Boolean) -> Unit)

/**
 * The controls lock (the session's write mode): a 48 dp icon toggle showing a closed lock while
 * cards' controls are locked and an open one, in the primary colour, while they are unlocked. Not a
 * pencil: that reads as "edit the dashboard", which is the editor's job. Screen readers get
 * "Controls" plus a Locked / Unlocked state. The app's top bar and its chats show the same lock.
 */
@Composable
fun ControlsLockToggle(
  unlocked: Boolean,
  onUnlockedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  IconToggleButton(
    checked = unlocked,
    onCheckedChange = onUnlockedChange,
    modifier =
      modifier.semantics {
        contentDescription = "Controls"
        stateDescription = if (unlocked) "Unlocked" else "Locked"
      },
  ) {
    Icon(
      imageVector = if (unlocked) Icons.Filled.LockOpen else Icons.Filled.Lock,
      contentDescription = null,
    )
  }
}
