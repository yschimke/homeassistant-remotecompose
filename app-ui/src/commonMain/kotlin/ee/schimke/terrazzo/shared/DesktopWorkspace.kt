package ee.schimke.terrazzo.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.terrazzo.dashboard.DashboardListState

/** The connected shared shell supplies actions to the desktop's shortcuts and native menu. */
class DesktopCommands {
  var canNavigate by mutableStateOf(false)
    private set

  var canEdit by mutableStateOf(false)
    private set

  var canFind by mutableStateOf(false)
    private set

  var canChat by mutableStateOf(false)
    private set

  private var homeAction: (() -> Unit)? = null
  private var settingsAction: (() -> Unit)? = null
  private var editAction: (() -> Unit)? = null
  private var findAction: (() -> Unit)? = null
  private var chatAction: (() -> Unit)? = null

  fun home() {
    homeAction?.invoke()
  }

  fun settings() {
    settingsAction?.invoke()
  }

  fun edit() {
    editAction?.invoke()
  }

  fun find() {
    findAction?.invoke()
  }

  /** Opens the home chat, or closes it. */
  fun chat() {
    chatAction?.invoke()
  }

  internal fun bind(
    home: (() -> Unit)?,
    settings: (() -> Unit)?,
    edit: (() -> Unit)?,
    find: (() -> Unit)? = null,
    chat: (() -> Unit)? = null,
  ) {
    homeAction = home
    settingsAction = settings
    editAction = edit
    findAction = find
    canNavigate = home != null
    canEdit = edit != null
    canFind = find != null
    chatAction = chat
    canChat = chat != null
  }

  internal fun clear() = bind(null, null, null)
}

/**
 * The desktop window's navigation: the home it shows and whether it is connected, that home's
 * dashboards with the icons Home Assistant gives them, and Settings. The only place to switch
 * dashboards, so the header above the cards names the open one and nothing more.
 */
@Composable
internal fun DesktopDashboardSidebar(
  list: DashboardListState,
  currentPath: String?,
  showingDashboard: Boolean,
  showingSettings: Boolean,
  enabled: Boolean,
  onDashboard: (String?) -> Unit,
  onSettings: () -> Unit,
  homeName: String? = null,
  connected: Boolean = true,
  /** Opens the ready-made dashboards; null without them. */
  onReadyMade: (() -> Unit)? = null,
  /** Starts a dashboard with the home's agent; null without one. */
  onNewDashboard: (() -> Unit)? = null,
) {
  Row {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
      Column(
        Modifier.width(232.dp).fillMaxHeight().padding(horizontal = 12.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 20.dp)) {
          Text(
            homeName?.takeIf { it.isNotBlank() } ?: "Home",
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              Modifier.size(8.dp)
                .background(if (connected) ConnectedColor else ReconnectingColor, CircleShape),
            )
            Text(
              if (connected) "Connected" else "Reconnecting…",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Text(
          "Dashboards",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Column(
          Modifier.weight(1f).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          when (list) {
            DashboardListState.Loading -> SidebarNote("Loading dashboards…")
            is DashboardListState.Error -> SidebarNote("Dashboards unavailable")
            is DashboardListState.Ready ->
              list.dashboards.forEach { dashboard ->
                SidebarItem(
                  label = dashboard.title,
                  icon =
                    remember(dashboard.icon) { HaIconMap.mdi(dashboard.icon) }
                      ?: Icons.Default.Dashboard,
                  selected = showingDashboard && dashboard.urlPath == currentPath,
                  enabled = enabled,
                  onClick = { onDashboard(dashboard.urlPath) },
                )
              }
          }
          if (onReadyMade != null)
            SidebarItem(
              label = "Add ready-made",
              icon = Icons.Default.Add,
              selected = false,
              enabled = enabled,
              onClick = onReadyMade,
            )
          if (onNewDashboard != null)
            SidebarItem(
              label = "New dashboard",
              icon = Icons.Default.Add,
              selected = false,
              enabled = enabled,
              onClick = onNewDashboard,
            )
        }
        if (!enabled) SidebarNote("Finish editing to switch dashboards")
        SidebarItem(
          label = "Settings",
          icon = Icons.Default.Settings,
          selected = showingSettings,
          enabled = enabled,
          onClick = onSettings,
        )
      }
    }
    VerticalDivider()
  }
}

@Composable
private fun SidebarNote(text: String) =
  Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(12.dp),
  )

@Composable
private fun SidebarItem(
  label: String,
  icon: ImageVector,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    selected = selected,
    onClick = onClick,
    enabled = enabled,
    modifier =
      Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).semantics { role = Role.Tab },
    shape = MaterialTheme.shapes.small,
    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    contentColor =
      if (selected) MaterialTheme.colorScheme.onSecondaryContainer
      else MaterialTheme.colorScheme.onSurface,
  ) {
    Row(
      Modifier.heightIn(min = 40.dp).padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        icon,
        contentDescription = null,
        tint =
          if (selected) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
      Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

private val ConnectedColor = Color(0xFF43A047)
private val ReconnectingColor = Color(0xFFF59E0B)
