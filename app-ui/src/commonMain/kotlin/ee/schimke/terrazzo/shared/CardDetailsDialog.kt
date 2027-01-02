package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDetails
import ee.schimke.terrazzo.dashboard.CardHistory
import ee.schimke.terrazzo.dashboard.HistoryChartLook
import ee.schimke.terrazzo.dashboard.HistoryChartStyle
import ee.schimke.terrazzo.dashboard.LoadHistory
import ee.schimke.terrazzo.dashboard.LocalHistoryChartLook
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/** [HaClient]'s recorder, as a card's details ask it. */
internal fun HaClient.historyLoader(): LoadHistory = { ids, hours ->
  val now = Clock.System.now()
  fetchHistory(ids, now - hours.hours, now, withAttributes = true)
}

/**
 * The details of a card of several entities over the dashboard: their history together
 * ([CardHistory]), then each by name, which opens its own details through [onEntity].
 */
@Composable
internal fun CardDetailsDialog(
  details: CardDetails,
  snapshot: HaSnapshot,
  loadHistory: LoadHistory,
  onEntity: (String) -> Unit,
  onOpenInHomeAssistant: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      shadowElevation = 12.dp,
      modifier = Modifier.widthIn(max = 640.dp),
    ) {
      Column {
        Row(
          Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(details.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
          IconButton(onClick = onDismiss) {
            Icon(Icons.Default.Close, contentDescription = "Close")
          }
        }
        Column(
          Modifier.weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
          CompositionLocalProvider(
            LocalHistoryChartLook provides
              HistoryChartLook(
                HistoryChartStyle.Default,
                MaterialTheme.colorScheme.surfaceContainerLow,
              ),
          ) {
            CardHistory(details, snapshot, loadHistory, onEntity)
          }
        }
        HorizontalDivider()
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(onClick = onOpenInHomeAssistant) { Text("Open in Home Assistant") }
        }
      }
    }
  }
}
