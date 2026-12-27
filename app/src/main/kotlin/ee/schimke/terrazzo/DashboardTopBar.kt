package ee.schimke.terrazzo

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.HaNotification
import ee.schimke.terrazzo.notifications.NotificationBell
import ee.schimke.terrazzo.shared.ControlsLockToggle
import ee.schimke.terrazzo.ui.statusColors

/**
 * The dashboard view's top app bar, always the same height; a lasting connection problem is put
 * into words at the bottom of the screen ([ConnectionStatusStrip]). The actions are icon-only so
 * the dashboard title (the [title] slot, usually a `DashboardSwitcher`) keeps the bar's width on a
 * ~360 dp phone:
 * - the connection state is a small coloured dot, with a progress line along the bar's bottom edge
 *   while connecting takes long; a brief reconnect changes neither;
 * - the "Ask" button of a home with a chat agent takes the dot's place while Connected (and through
 *   a brief reconnect): the agent answers only then, and the healthy dot says the least of the
 *   actions;
 * - the controls lock is an [IconToggleButton] (a closed lock while locked, an open one while
 *   unlocked).
 *
 * Every action is a 48 dp touch target and the bar adds a 16 dp title inset and a 4 dp trailing
 * pad, so the title gets `width − 20 dp − 48 dp × actions`: 148 dp on a 360 dp phone with the four
 * actions (notifications, connection, write mode, overflow) — room for "3D Printing" in
 * `titleLarge` (≈107 dp) plus its chevron. While an agent's drafts are open their button takes
 * another 48 dp of it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardTopBar(
  title: @Composable () -> Unit,
  notifications: List<HaNotification>,
  onDismissNotification: (HaNotification) -> Unit,
  onClearNotifications: () -> Unit,
  connectionStatus: ConnectionStatus,
  onRetryConnection: () -> Unit,
  writeMode: Boolean,
  onWriteModeChange: (Boolean) -> Unit,
  overflowMenu: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  /** The drafts inbox's button, first of the actions; it draws nothing while no draft is open. */
  drafts: @Composable () -> Unit = {},
  /** Asks the home's agent, [agentName], from here; null while there is none to ask. */
  onAsk: (() -> Unit)? = null,
  agentName: String = "",
) {
  Box(modifier = modifier) {
    TopAppBar(
      title = title,
      actions = {
        drafts()
        NotificationBell(
          notifications = notifications,
          onDismiss = onDismissNotification,
          onClearAll = onClearNotifications,
        )
        // The button stays through a brief reconnect, rather than blinking to a dot and back.
        if (
          onAsk != null &&
            (connectionStatus == ConnectionStatus.Connected ||
              connectionStatus == ConnectionStatus.Pending)
        )
          IconButton(onClick = onAsk) {
            Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "Ask $agentName")
          }
        else ConnectionStatusDot(status = connectionStatus, onClick = onRetryConnection)
        ControlsLockToggle(unlocked = writeMode, onUnlockedChange = onWriteModeChange)
        overflowMenu()
      },
    )
    // Over the bar's bottom edge rather than under it: a line that took its own height moved the
    // whole dashboard down and back.
    ConnectingLine(connectionStatus, Modifier.align(Alignment.BottomCenter))
  }
}

/**
 * Connection state as a 10 dp dot in a 48 dp touch target, for every state. Its accessibility label
 * is the status; tapping it retries the connection. While [ConnectionStatus.Pending] it keeps the
 * colour it had.
 */
@Composable
internal fun ConnectionStatusDot(
  status: ConnectionStatus,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var settled by remember { mutableStateOf(status) }
  if (status != ConnectionStatus.Pending && settled != status) settled = status
  val statusColor = settled.statusColor()
  IconButton(
    onClick = onClick,
    modifier = modifier.semantics { contentDescription = status.label },
  ) {
    Box(Modifier.size(10.dp).background(statusColor, CircleShape))
  }
}

/** The progress line while connecting takes longer than usual ([CONNECTION_QUIET_MS]). */
@Composable
private fun ConnectingLine(status: ConnectionStatus, modifier: Modifier = Modifier) {
  if (status == ConnectionStatus.Connecting) {
    LinearProgressIndicator(
      color = status.statusColor(),
      modifier =
        modifier.fillMaxWidth().semantics { contentDescription = "Connecting to Home Assistant" },
    )
  }
}

/**
 * A one-line banner while Home Assistant can't be reached, which retries on tap; nothing otherwise.
 * It says how old the cached data on screen is ([cachedDataAtMs]), so values from an offline start
 * aren't taken for current ones.
 *
 * It is the scaffold's bottom bar, so that it coming and going only changes the room left under the
 * dashboard's last card. Under the app bar it moved every card down and back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConnectionStatusStrip(
  status: ConnectionStatus,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
  cachedDataAtMs: Long? = null,
) {
  if (status != ConnectionStatus.Failed) return
  val colors = MaterialTheme.colorScheme
  Surface(
    onClick = onRetry,
    color = colors.errorContainer,
    contentColor = colors.onErrorContainer,
    modifier = modifier.fillMaxWidth(),
  ) {
    // At least the touch target's height: a clickable Surface keeps 48 dp of touch target
    // around a shorter banner as transparent space, a band above and below it.
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
          )
          .heightIn(min = 48.dp)
          .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
      Text(
        text =
          if (cachedDataAtMs == null) "Can't reach Home Assistant"
          else "Offline · data from ${cachedDataAge(cachedDataAtMs)}",
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = "Retry",
        style = MaterialTheme.typography.labelLarge,
        color = colors.error,
        modifier = Modifier.padding(start = 16.dp),
      )
    }
  }
}

/** Theme-aware chrome colour for the connection dot and progress line. */
@Composable
@ReadOnlyComposable
private fun ConnectionStatus.statusColor(): Color =
  when (this) {
    ConnectionStatus.Connected -> statusColors.success
    ConnectionStatus.Connecting -> statusColors.warning
    ConnectionStatus.Pending -> statusColors.neutral
    ConnectionStatus.Failed -> statusColors.error
  }

/** "5 min. ago" and the like: how old cached data is, to the minute. */
private fun cachedDataAge(savedAtMs: Long): String =
  DateUtils.getRelativeTimeSpanString(
      savedAtMs,
      System.currentTimeMillis(),
      DateUtils.MINUTE_IN_MILLIS,
      DateUtils.FORMAT_ABBREV_RELATIVE,
    )
    .toString()
