package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Trailing overflow menu in the dashboard top-bar. Carries the destinations the [DashboardSwitcher]
 * dropdown deliberately doesn't: widgets, Settings, sign-out. Dashboard quick-switching stays in
 * the title-side dropdown so users don't have to scroll past other entries to reach the dashboards
 * they actually want to switch between.
 *
 * Kept short on purpose, one entry per job: managing which dashboards are listed and the debug logs
 * live in Settings, a new dashboard is made from the [DashboardSwitcher], and the dashboard agent
 * is asked from the dashboard's own "Ask <agent>" button. [onEditDashboard], when non-null, adds
 * "Edit dashboard": the editor. [onChatWithAgent], when non-null, adds [chatWithAgentLabel] before
 * it, only for a host that shows no button for that on the dashboard. [onInstallOnWatch], when
 * non-null, adds "Install on watch" for a connected watch without the watch app. [onOpenRoom], when
 * non-null, leads with "This room": controls for the room the user is in.
 */
@Composable
fun TopBarOverflowMenu(
  onOpenSettings: () -> Unit,
  /** "Manage widgets": home screen and watch widgets, and the cards the watch shows. */
  onOpenWidgets: () -> Unit,
  onSignOut: () -> Unit,
  /** What [onSignOut] is called: "Exit demo" in demo mode. */
  signOutLabel: String = "Sign out",
  onInstallOnWatch: (() -> Unit)? = null,
  onEditDashboard: (() -> Unit)? = null,
  onOpenRoom: (() -> Unit)? = null,
  /**
   * The agent's way to change the dashboard: its sessions, or the dashboard's chat. Null while the
   * dashboard itself shows a button for that, so it has one way in.
   */
  onChatWithAgent: (() -> Unit)? = null,
  chatWithAgentLabel: String = CHAT_WITH_AGENT,
  /**
   * An administrator's way to set the dashboard agent up, while it isn't
   * (`DashboardAgent.setupLabel`): opens Home Assistant's settings for it.
   */
  onSetUpAgent: (() -> Unit)? = null,
  setUpAgentLabel: String = "Set up a chat agent",
  /**
   * How many home screen widgets show their plain card because their design can't be drawn: a dot
   * on the menu, and "Manage widgets" says so.
   */
  widgetsWithoutDesign: Int = 0,
) {
  var expanded by remember { mutableStateOf(false) }
  IconButton(onClick = { expanded = true }) {
    BadgedBox(badge = { if (widgetsWithoutDesign > 0) Badge() }) {
      Icon(
        Icons.Filled.MoreVert,
        contentDescription =
          if (widgetsWithoutDesign > 0) "More options, a widget needs attention"
          else "More options",
      )
    }
  }
  DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
    val close = { expanded = false }
    onOpenRoom?.let {
      MenuEntry("This room", close, it)
      HorizontalDivider()
    }
    onChatWithAgent?.let { MenuEntry(chatWithAgentLabel, close, it) }
    onEditDashboard?.let { MenuEntry("Edit dashboard", close, it) }
    onSetUpAgent?.let { MenuEntry(setUpAgentLabel, close, it) }
    // One place for cards outside the app: the phone's home screen, the watch's widgets and the
    // cards the watch app shows.
    MenuEntry(
      "Manage widgets",
      close,
      onOpenWidgets,
      note =
        when (widgetsWithoutDesign) {
          0 -> null
          1 -> "1 isn't showing its design"
          else -> "$widgetsWithoutDesign aren't showing their designs"
        },
    )
    onInstallOnWatch?.let { MenuEntry("Install on watch", close, it) }
    HorizontalDivider()
    MenuEntry("Settings", close, onOpenSettings)
    MenuEntry(signOutLabel, close, onSignOut)
  }
}

@Composable
private fun MenuEntry(
  label: String,
  close: () -> Unit,
  onClick: () -> Unit,
  note: String? = null,
) {
  DropdownMenuItem(
    text = {
      if (note == null) Text(label)
      else
        Column {
          Text(label)
          Text(
            note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
    },
    onClick = {
      close()
      onClick()
    },
  )
}
