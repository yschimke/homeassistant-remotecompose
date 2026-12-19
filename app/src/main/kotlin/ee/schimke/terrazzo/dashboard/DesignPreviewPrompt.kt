package ee.schimke.terrazzo.dashboard

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import kotlinx.coroutines.launch

/**
 * Asks before a [DesignPreviewLinks] link changes where cards are drawn from: a pull request's
 * designs are unreviewed, and a tap on a link alone must never switch them in.
 */
@Composable
internal fun DesignPreviewPrompt(prefs: PreferencesStore) {
  val request by DesignPreviewLinks.requests.collectAsStateWithLifecycle()
  val current by prefs.designPreviewChannel.collectAsStateWithLifecycle(initialValue = "")
  val scope = rememberCoroutineScope()
  val ask = request ?: return
  fun answer(use: Boolean) {
    DesignPreviewLinks.answered(ask)
    if (use) scope.launch { prefs.setDesignPreviewChannel(if (ask.isMain) "" else ask.channel) }
  }
  val pr = ask.pullRequest
  AlertDialog(
    onDismissRequest = { answer(false) },
    title = {
      Text(
        if (pr == null) "Use the published card designs?"
        else "Try pull request #$pr's card designs?",
      )
    },
    text = {
      Text(
        when {
          pr == null && current.isBlank() -> "You're already using the published card designs."
          pr == null -> "Stops previewing ${label(current)} and goes back to your usual designs."
          ask.channel == current -> "You're already previewing pull request #$pr's designs."
          else ->
            "Your cards will draw from pull request #$pr's designs on ha.coo.ee, in place of " +
              "your usual design server, until you stop. They aren't reviewed or merged yet: " +
              "only use a pull request you trust. Stop in Settings → Card design preview."
        },
      )
    },
    confirmButton = {
      TextButton(onClick = { answer(true) }) {
        Text(if (pr == null) "Use published designs" else "Use these designs")
      }
    },
    dismissButton = { TextButton(onClick = { answer(false) }) { Text("Not now") } },
  )
}

/** How a preview [channel] reads in a sentence: "pull request #123". */
internal fun label(channel: String): String =
  DesignPreviewLinks.Request(channel).pullRequest?.let { "pull request #$it" } ?: channel
