package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.CardOrder
import ee.schimke.ha.client.dashboard.DashboardDraft
import kotlinx.serialization.json.JsonObject

/** Only suggest a clear favorite. Multiple cards for the same entity are ambiguous. */
internal fun frequentCard(cards: List<JsonObject>, recentControls: List<String>): Int? {
  if (recentControls.size < 3) return null
  val counts = recentControls.groupingBy { it }.eachCount()
  val scores = cards.map { counts[DashboardDraft.primaryEntity(it)] ?: 0 }
  val best = scores.maxOrNull()?.takeIf { it >= 3 } ?: return null
  return scores.indices.singleOrNull { scores[it] == best }?.takeIf { it > 0 }
}

@Composable
internal fun ImproveOrder(
  cards: List<JsonObject>,
  selectedIndex: Int?,
  recentControls: List<String>,
  preview: (List<Int>) -> Unit,
) {
  var open by remember(cards) { mutableStateOf(false) }
  val favorite = remember(cards, recentControls) { frequentCard(cards, recentControls) }
  if (favorite != null && !open) {
    Text(
      "You’ve used card ${favorite + 1} often on this phone. Move it up?",
      style = MaterialTheme.typography.bodyMedium,
    )
  }
  OutlinedButton(onClick = { open = !open }) {
    Text(if (open) "Close card suggestions" else "Improve card order")
  }
  if (!open) return
  val plan = remember(cards) { CardOrder(cards) }
  var reply by remember { mutableStateOf("") }
  var copied by remember { mutableStateOf(false) }
  val order = plan.parse(reply)
  @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current

  fun show(numbers: List<Int>) {
    open = false
    preview(numbers)
  }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      "Preview in your draft. Undo restores the previous order. Only Save changes Home Assistant.",
    )
    if (favorite != null) {
      val number = favorite + 1
      Text(
        "Based on recent controls on this dashboard. This history stays in memory on this phone.",
      )
      TextButton(onClick = { show(listOf(number) + (plan.original - number)) }) {
        Text("Move frequently used card $number to the top")
      }
    }
    if (selectedIndex != favorite && selectedIndex != null && selectedIndex in 1 until cards.size) {
      val number = selectedIndex + 1
      TextButton(onClick = { show(listOf(number) + (plan.original - number)) }) {
        Text("Move selected card to the top")
      }
    }
    if (plan.grouped != plan.original) {
      TextButton(onClick = { show(plan.grouped) }) { Text("Group similar cards") }
    }
    if (plan.controlsFirst != plan.original && plan.controlsFirst != plan.grouped) {
      TextButton(onClick = { show(plan.controlsFirst) }) { Text("Put controls first") }
    }
    Text("Try your own agent", style = MaterialTheme.typography.titleSmall)
    Text(
      "Copy this list to Claude, Codex or another assistant. Add your preferences, then paste the numbers below. No connector needed.",
    )
    Text(plan.prompt.trim(), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(
      onClick = {
        clipboard.setText(AnnotatedString(plan.prompt))
        copied = true
      },
    ) {
      Text(if (copied) "Copied" else "Copy request")
    }
    OutlinedTextField(
      value = reply,
      onValueChange = { reply = it },
      label = { Text("New order, e.g. 2, 1") },
      isError = reply.isNotBlank() && order == null,
    )
    if (reply.isNotBlank() && order == null) {
      Text("Use each number from 1 to ${cards.size} once, separated by commas.")
    } else if (order == plan.original) {
      Text("These cards are already in that order.")
    }
    OutlinedButton(
      enabled = order != null && order != plan.original,
      onClick = { order?.let(::show) },
    ) {
      Text("Preview order")
    }
  }
}
