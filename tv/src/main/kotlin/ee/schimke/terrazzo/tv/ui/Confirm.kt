package ee.schimke.terrazzo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/** Asks [question] before something a stray press shouldn't do. The remote starts on Cancel. */
@Composable
fun Confirm(question: String, yes: String, onNo: () -> Unit, onYes: () -> Unit) {
  Dialog(onNo) {
    val no = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { no.requestFocus() } }
    Column(
      Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(24.dp))
        .padding(28.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      Text(
        question,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TvButton("Cancel", onNo, Modifier.focusRequester(no))
        TvButton(yes, onYes)
      }
    }
  }
}
