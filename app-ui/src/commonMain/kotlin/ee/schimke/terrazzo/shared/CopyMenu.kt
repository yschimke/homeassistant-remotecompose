package ee.schimke.terrazzo.shared

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString

/**
 * A chat message whose menu, on a long press or a right click, copies [text]: its words as they
 * read, unstyled.
 */
@Composable
internal fun CopyMenu(
  text: String,
  modifier: Modifier = Modifier,
  message: @Composable () -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
  val haptics = LocalHapticFeedback.current
  Box(
    modifier
      .pointerInput(Unit) {
        detectTapGestures(
          onLongPress = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            open = true
          },
        )
      }
      .pointerInput(Unit) {
        awaitPointerEventScope {
          while (true) {
            // Before the message, whose selected text has a menu of its own.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
              event.changes.forEach { it.consume() }
              open = true
            }
          }
        }
      }
      .semantics {
        onLongClick("Message options") {
          open = true
          true
        }
      },
  ) {
    message()
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      DropdownMenuItem(
        text = { Text("Copy") },
        leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
        onClick = {
          clipboard.setText(AnnotatedString(text))
          open = false
        },
      )
    }
  }
}
