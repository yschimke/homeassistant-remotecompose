package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.TerrazzoIntegration

/**
 * Settings on the web and desktop, grouped by what a person comes to change: the home they are
 * connected to, how cards look, what is shared, and last the parts only a card designer needs.
 */
@Composable
internal fun SettingsPage(
  homeName: String?,
  address: String,
  integration: TerrazzoIntegration?,
  signInNote: String,
  onSignOut: () -> Unit,
  cardStyle: String,
  onCardStyle: (String) -> Unit,
  settingsStorageLabel: String?,
  designServer: String,
  onDesignServer: (String) -> Unit,
  modifier: Modifier = Modifier,
  /** Opens the wall panels; null where this home has none to manage. */
  onWallPanels: (() -> Unit)? = null,
) {
  var advanced by remember { mutableStateOf(false) }
  Box(modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
    Column(
      Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
      SettingsGroup("Home") {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Column(Modifier.weight(1f)) {
            Text(
              homeName?.takeIf { it.isNotBlank() } ?: "Home Assistant",
              style = MaterialTheme.typography.titleMedium,
            )
            SettingsNote(address)
          }
          OutlinedButton(onClick = onSignOut) { Text("Sign out") }
        }
        SettingsNote(signInNote)
        TerrazzoIntegrationStatus(integration)
      }
      onWallPanels?.let { open ->
        SettingsGroup("Wall panels") {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            Column(Modifier.weight(1f)) {
              Text("Panels on your walls", style = MaterialTheme.typography.titleMedium)
              SettingsNote("See what each one shows, and choose its views, cards and sizes.")
            }
            OutlinedButton(onClick = open) { Text("Manage") }
          }
        }
      }
      SettingsGroup("Appearance") {
        CardStyleSetting(cardStyle, onCardStyle)
        settingsStorageLabel?.let { SettingsNote(it) }
      }
      if (AppCardUsage.supported && designServer.isNotBlank())
        SettingsGroup("Privacy") { CardUsageSetting(designServer) }
      SettingsGroup("Help") {
        LocalDesktopStyle.current?.let { ShortcutList(it.shortcuts) }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            "Something wrong or missing?",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
          )
          ReportFeedbackButton()
        }
      }
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = { advanced = !advanced }) {
          Text(if (advanced) "Hide card design settings" else "Card design settings")
        }
        if (advanced)
          SettingsGroup("Card design") {
            OutlinedTextField(
              designServer,
              onDesignServer,
              label = { Text("Card design server") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
            AgentConnection(designServer, onCopy = { clipboard.setText(AnnotatedString(it)) })
          }
      }
    }
  }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      title,
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
    Surface(
      shape = MaterialTheme.shapes.medium,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      border =
        androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        Modifier.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
      )
    }
  }
}

/** Linux and Windows have no menu bar to show these in. */
@Composable
private fun ShortcutList(shortcuts: DesktopShortcuts) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Keyboard shortcuts", style = MaterialTheme.typography.titleMedium)
    listOf(
        "Find a device" to shortcuts.find,
        "Open or close the chat" to shortcuts.chat,
        "First dashboard" to shortcuts.home,
        "Edit dashboard" to shortcuts.edit,
        "Settings" to shortcuts.settings,
        "Full screen" to shortcuts.fullScreen,
      )
      .forEach { (name, keys) ->
        Row(Modifier.fillMaxWidth()) {
          Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
          SettingsNote(keys)
        }
      }
  }
}

@Composable
internal fun SettingsNote(text: String) =
  Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
