package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.DashboardAgent

/** Each path is independent. A configured MCP endpoint cannot tell us a client has signed in. */
@Composable
internal fun DashboardAgentSetup(
  agent: DashboardAgent,
  mcpEnabled: Boolean?,
  admin: Boolean,
  endpoint: String,
  onConfigure: () -> Unit,
  onProvider: () -> Unit,
  onCopy: (String) -> Unit,
  onCheck: () -> Unit,
  checking: Boolean,
  failed: Boolean,
  onStart: () -> Unit,
  onDismiss: () -> Unit,
) {
  var external by remember { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Set up dashboard editing") },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(!external, { external = false }, { Text("HA chat") })
          FilterChip(external, { external = true }, { Text("External app") })
        }
        if (external) {
          Text(
            when (mcpEnabled) {
              true -> "MCP server enabled"
              false -> "MCP server off"
              null -> "Ask your administrator about MCP access"
            },
            style = MaterialTheme.typography.titleSmall,
          )
          if (admin) {
            Text(
              "In Terrazzo settings, choose a dedicated user for AI apps. Keep Dashboard drafts only for review. Full editing also allows device control.",
            )
            OutlinedButton(onClick = onConfigure) { Text("Configure Terrazzo") }
          }
          Text(
            "Connect Claude Code, Codex or another MCP client to this address. Sign in as the selected user. A cloud client needs a reachable HTTPS address.",
          )
          Text(endpoint, style = MaterialTheme.typography.bodySmall)
          var copied by remember(endpoint) { mutableStateOf(false) }
          OutlinedButton(
            onClick = {
              onCopy(endpoint)
              copied = true
            },
          ) {
            Text(if (copied) "Address copied" else "Copy MCP address")
          }
          Text(
            "Ask the client to list dashboards. Open a session and copy its request into the client. If chat is enabled, send instructions directly to your client.",
          )
        } else {
          Text(
            when {
              agent.enabled -> "Chat enabled with ${agent.displayName}"
              agent.setup == "tools" -> "${agent.displayName} needs dashboard tools"
              else -> "Choose a conversation agent"
            },
            style = MaterialTheme.typography.titleSmall,
          )
          if (admin) {
            Text(
              "1. Use an existing conversation agent or add a provider such as Anthropic or Ollama. Choose a model with tool calling. An AI task alone cannot answer chat.",
            )
            OutlinedButton(onClick = onProvider) {
              Text(if (agent.setup == "tools") "Enable dashboard tools" else "Manage providers")
            }
            Text(
              "2. In Terrazzo, choose Reconfigure, then AI assistants. Select the chat agent to enable Terrazzo dashboards wherever that agent runs. For editing only, give a separate agent just Terrazzo dashboards. Assist adds immediate device control.",
            )
            OutlinedButton(onClick = onConfigure) { Text("Configure Terrazzo") }
          } else if (!agent.enabled)
            Text(
              "Ask an administrator to choose a conversation agent and enable Terrazzo dashboards.",
            )
          if (agent.assist == true) Text("Assist can control exposed devices immediately.")
          Text("Your provider receives dashboard and entity context.")
        }
        if (failed)
          Text(
            "Couldn’t refresh setup. Check your connection and retry.",
            color = MaterialTheme.colorScheme.error,
          )
        TextButton(onClick = onCheck, enabled = !checking) {
          Text(if (checking) "Checking…" else "Check setup again")
        }
        Text(
          "Try “Group the lights in this view.” Review the draft before an administrator applies it. Undo restores the previous dashboard.",
        )
      }
    },
    confirmButton = {
      if (!failed && !checking && (if (external) mcpEnabled == true || !admin else agent.enabled)) {
        Button(onClick = onStart) { Text("Open sessions") }
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
  )
}
