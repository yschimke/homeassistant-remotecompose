package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.CardDetails

/**
 * What a tap opens for a card of several entities: their history together ([CardHistory]), then
 * each by name, which opens its own sheet ([EntityMoreInfoSheet]) through [onEntity].
 * [onOpenHistory] (null with no Home Assistant to open) opens them all in its history.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardDetailsSheet(
  details: CardDetails,
  snapshot: HaSnapshot,
  loadHistory: LoadHistory,
  onEntity: (String) -> Unit,
  onOpenHistory: (() -> Unit)?,
  onDismiss: () -> Unit,
) {
  // Opens in full: the charts are what was asked for, and half a screen cuts them.
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ProvideScreenSkin {
    val skin = currentScreenSkin()
    ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = sheetState,
      shape = skin.sheetShape,
      containerColor = skin.background,
      contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
      CardDetailsContent(details, snapshot, loadHistory, onEntity, onOpenHistory)
    }
  }
}

/** The sheet's content, apart from it so a preview can draw it, in the [currentScreenSkin]. */
@Composable
fun CardDetailsContent(
  details: CardDetails,
  snapshot: HaSnapshot,
  loadHistory: LoadHistory,
  onEntity: (String) -> Unit,
  onOpenHistory: (() -> Unit)?,
  modifier: Modifier = Modifier,
  initialHistory: Map<String, List<HistoryPoint>>? = null,
  nowMs: () -> Long = System::currentTimeMillis,
) {
  val skin = currentScreenSkin()
  Column(
    modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      details.title,
      style = MaterialTheme.typography.titleLarge,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 8.dp),
    )
    SkinnedCardHistory(details, snapshot, loadHistory, onEntity, initialHistory, nowMs)
    if (onOpenHistory != null) {
      FilledTonalButton(
        onClick = onOpenHistory,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        shape = skin.badgeShape,
      ) {
        Icon(
          Icons.AutoMirrored.Filled.OpenInNew,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(skin.label("Open history in Home Assistant"))
      }
    }
  }
}

/** [CardHistory] on the screen skin's panel. */
@Composable
internal fun SkinnedCardHistory(
  details: CardDetails,
  snapshot: HaSnapshot,
  loadHistory: LoadHistory,
  onEntity: ((String) -> Unit)?,
  initialHistory: Map<String, List<HistoryPoint>>?,
  nowMs: () -> Long,
) =
  CardHistory(
    details,
    snapshot,
    loadHistory,
    onEntity,
    initialHistory = initialHistory,
    nowMs = nowMs,
    panel = { content -> SkinPanel(Modifier.fillMaxWidth()) { content() } },
  )
