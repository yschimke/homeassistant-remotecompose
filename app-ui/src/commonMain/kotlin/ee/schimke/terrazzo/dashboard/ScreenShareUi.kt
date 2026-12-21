package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.terrazzo.shared.hiddenInScreenshots

/**
 * The agent's request to see the person's screen ([request]), answered only by a tap: [onShare]
 * captures and sends this screen once, [onDecline] sends nothing
 * (docs/architecture/screen-share.md). Left out of the capture itself.
 */
@Composable
internal fun ScreenRequestPrompt(
  agentName: String,
  request: AgentEditSession.ScreenShare,
  busy: Boolean,
  onShare: () -> Unit,
  onDecline: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier.fillMaxWidth().padding(12.dp).hiddenInScreenshots().testTag(SCREEN_REQUEST_TAG),
    color = MaterialTheme.colorScheme.secondaryContainer,
    shape = MaterialTheme.shapes.medium,
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text("$agentName asks to see your screen", style = MaterialTheme.typography.titleSmall)
      if (request.reason.isNotBlank())
        Text(request.reason, style = MaterialTheme.typography.bodyMedium)
      Text(
        "Only this screen, once. Alarm panels, locks and passwords are blanked out.",
        style = MaterialTheme.typography.bodySmall,
      )
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
      ) {
        TextButton(onClick = onDecline, enabled = !busy) { Text("Don't share") }
        Button(onClick = onShare, enabled = !busy) { Text("Share screen") }
      }
    }
  }
}

/** How the session names its agent in the prompt: as it introduced itself, else "Your agent". */
internal fun AgentEditSession.screenAgentName(): String =
  agent?.client?.name?.takeIf { it.isNotBlank() } ?: "Your agent"

internal const val SCREEN_REQUEST_TAG = "screen-request"
internal const val SHOW_THE_AGENT = "Show the agent"
