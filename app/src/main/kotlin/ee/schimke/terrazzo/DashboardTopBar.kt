package ee.schimke.terrazzo

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.HaNotification
import ee.schimke.terrazzo.notifications.NotificationBell
import ee.schimke.terrazzo.ui.statusColors
import kotlinx.coroutines.delay

/**
 * The dashboard view's top app bar: a [TopAppBar] plus, when the connection is not healthy, a slim
 * full-width status strip below it. The actions are icon-only so the dashboard title (the [title]
 * slot, usually a `DashboardSwitcher`) keeps the bar's width on a ~360 dp phone:
 * - the connection state is always a small coloured dot; the strip says the same thing in words (or
 *   shows progress) for every state but Connected, without taking width from the title;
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
  cachedDataAtMs: Long? = null,
) {
  Box(modifier = modifier) {
    Column(Modifier.fillMaxWidth()) {
      Box {
        TopAppBar(
          title = title,
          actions = {
            drafts()
            NotificationBell(
              notifications = notifications,
              onDismiss = onDismissNotification,
              onClearAll = onClearNotifications,
            )
            ConnectionStatusDot(status = connectionStatus, onClick = onRetryConnection)
            WriteModeToggle(writeMode = writeMode, onWriteModeChange = onWriteModeChange)
            overflowMenu()
          },
        )
        // Over the bar's bottom edge rather than under it: connecting is momentary, and a line that
        // took its own height moved the whole dashboard down and back on every launch.
        ConnectingLine(connectionStatus, Modifier.align(Alignment.BottomCenter))
      }
      ConnectionStatusStrip(
        status = connectionStatus,
        onRetry = onRetryConnection,
        cachedDataAtMs = cachedDataAtMs,
      )
    }
  }
}

/**
 * Connection state as a 10 dp dot in a 48 dp touch target, for every state. Its accessibility label
 * is the status; tapping it retries the connection.
 */
@Composable
internal fun ConnectionStatusDot(
  status: ConnectionStatus,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val statusColor = status.statusColor()
  IconButton(
    onClick = onClick,
    modifier = modifier.semantics { contentDescription = status.label },
  ) {
    Box(Modifier.size(10.dp).background(statusColor, CircleShape))
  }
}

/**
 * The progress line while connecting, once it has lasted [CONNECTING_LINE_DELAY_MS]: a launch's
 * connect usually finishes sooner, and a line that flashed on and off for it was noise.
 */
@Composable
private fun ConnectingLine(status: ConnectionStatus, modifier: Modifier = Modifier) {
  var shown by remember { mutableStateOf(false) }
  LaunchedEffect(status) {
    shown = false
    if (status == ConnectionStatus.Connecting) {
      delay(CONNECTING_LINE_DELAY_MS)
      shown = true
    }
  }
  if (shown) {
    LinearProgressIndicator(
      color = status.statusColor(),
      modifier =
        modifier.fillMaxWidth().semantics { contentDescription = "Connecting to Home Assistant" },
    )
  }
}

private const val CONNECTING_LINE_DELAY_MS = 500L

/**
 * The text (or progress) half of the connection state, shown full-width under the app bar so it
 * never competes with the title: an indeterminate progress line while connecting, and a one-line
 * tonal banner that retries on tap while paused or failed. Nothing while connected. When failed, it
 * also says how old the cached data on screen is ([cachedDataAtMs]), so values from an offline
 * start aren't taken for current ones.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConnectionStatusStrip(
  status: ConnectionStatus,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
  cachedDataAtMs: Long? = null,
) {
  when (status) {
    // Drawn over the app bar by [ConnectingLine], taking no space.
    ConnectionStatus.Connected,
    ConnectionStatus.Connecting -> Unit
    ConnectionStatus.Disconnected,
    ConnectionStatus.Failed -> {
      val failed = status == ConnectionStatus.Failed
      val colors = MaterialTheme.colorScheme
      Surface(
        onClick = onRetry,
        color = if (failed) colors.errorContainer else colors.surfaceContainerHigh,
        contentColor = if (failed) colors.onErrorContainer else colors.onSurfaceVariant,
        modifier = modifier.fillMaxWidth(),
      ) {
        // At least the touch target's height: a clickable Surface keeps 48 dp of touch target
        // around a shorter banner as transparent space, a band above and below it.
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier.heightIn(min = 48.dp)
              .windowInsetsPadding(
                TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Horizontal),
              )
              .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
          Text(
            text =
              when {
                !failed -> "Paused — tap to reconnect"
                cachedDataAtMs == null -> "Can't reach Home Assistant"
                else -> "Offline · data from ${cachedDataAge(cachedDataAtMs)}"
              },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          if (failed) {
            Text(
              text = "Retry",
              style = MaterialTheme.typography.labelLarge,
              color = colors.error,
              modifier = Modifier.padding(start = 16.dp),
            )
          }
        }
      }
    }
  }
}

/**
 * The controls lock (the session's write mode): a 48 dp icon toggle showing a closed lock while
 * cards' controls are locked and an open one, in the primary colour, while they are unlocked. Not a
 * pencil: that reads as "edit the dashboard", which is the editor's job. Screen readers get
 * "Controls" plus a Locked / Unlocked state.
 */
@Composable
internal fun WriteModeToggle(
  writeMode: Boolean,
  onWriteModeChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  IconToggleButton(
    checked = writeMode,
    onCheckedChange = onWriteModeChange,
    modifier =
      modifier.semantics {
        contentDescription = "Controls"
        stateDescription = if (writeMode) "Unlocked" else "Locked"
      },
  ) {
    Icon(
      imageVector = if (writeMode) Icons.Filled.LockOpen else Icons.Filled.Lock,
      contentDescription = null,
    )
  }
}

/** Theme-aware chrome colour for the connection dot and progress line. */
@Composable
@ReadOnlyComposable
private fun ConnectionStatus.statusColor(): Color =
  when (this) {
    ConnectionStatus.Connected -> statusColors.success
    ConnectionStatus.Connecting -> statusColors.warning
    ConnectionStatus.Disconnected -> statusColors.neutral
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
