package ee.schimke.terrazzo.wear.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.cardVisibilities
import ee.schimke.ha.model.cardVisible
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.DashboardData
import ee.schimke.terrazzo.wearsync.proto.EntityValue

/**
 * Browse-mode list — one row per dashboard the phone published. Tap a row to drill into
 * [WearDashboardScreen].
 */
@Composable
fun WearDashboardsScreen(
  dashboards: List<DashboardData>,
  onDashboardPicked: (DashboardData) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  WearListScreen(modifier = modifier) { spec ->
    item {
      ListHeader(
        modifier = wearHeaderModifier(spec),
        transformation = SurfaceTransformation(spec),
      ) {
        Text("Dashboards")
      }
    }

    if (dashboards.isEmpty()) {
      item {
        Box(
          modifier = wearTextModifier(spec).fillMaxWidth().padding(vertical = 12.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "Waiting for the phone to publish dashboards…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      }
    } else {
      items(dashboards) { dashboard ->
        Button(
          onClick = { onDashboardPicked(dashboard) },
          modifier = wearButtonModifier(spec),
          transformation = SurfaceTransformation(spec),
          colors = ButtonDefaults.filledTonalButtonColors(),
        ) {
          Column {
            Text(
              text = dashboard.title.ifEmpty { dashboard.urlPath.ifEmpty { "Default" } },
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "${dashboard.cards.size} card${if (dashboard.cards.size == 1) "" else "s"}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

/** Single-dashboard drilldown — play every card, including layout containers and their children. */
@Composable
fun WearDashboardScreen(
  dashboard: DashboardData,
  values: WearValues,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  onInputSend: (suspend (String, Map<String, String>) -> Unit)? = null,
  onNavigate: (String) -> Unit = {},
) {
  val cards by rememberShownCards(dashboard, values)
  WearListScreen(modifier = modifier) { spec ->
    item {
      ListHeader(
        modifier = wearHeaderModifier(spec),
        transformation = SurfaceTransformation(spec),
      ) {
        Text(dashboard.title.ifEmpty { "Dashboard" })
      }
    }

    if (cards.isEmpty()) {
      item {
        Text(
          text = "Empty dashboard",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = wearTextModifier(spec).fillMaxWidth().padding(vertical = 8.dp),
        )
      }
    } else {
      items(cards) { card ->
        if (card.type == ee.schimke.ha.model.MESSAGE_CARD_TYPE) {
          WearMessageCard(card.rawJson, values, onInputSend, wearCardModifier(spec))
        } else {
          WearRemoteCard(
            card,
            values,
            modifier = wearCardModifier(spec),
            onNavigate = onNavigate,
          )
        }
      }
    }
  }
}

/**
 * [dashboard]'s cards that their `visibility:` shows under the synced values. The phone has already
 * left out the ones for other users; a `screen` condition has no window to match here, so it shows
 * its card. Derived, so the list recomposes only when a card shows or hides.
 */
@Composable
private fun rememberShownCards(
  dashboard: DashboardData,
  values: WearValues,
): State<List<CardSummary>> =
  remember(dashboard, values) {
    val conditional =
      dashboard.cards
        .mapNotNull { summary -> decodeWearCard(summary.rawJson)?.let { summary to it } }
        .filter { (_, card) -> cardVisibilities(card).isNotEmpty() }
        .toMap()
    derivedStateOf { shownWearCards(dashboard.cards, conditional, values::all) }
  }

/** [cards] less those of [conditional] (each with its config) hidden under [values]. */
internal fun shownWearCards(
  cards: List<CardSummary>,
  conditional: Map<CardSummary, CardConfig>,
  values: () -> Map<String, EntityValue>,
): List<CardSummary> {
  if (conditional.isEmpty()) return cards
  val snapshot = wearSnapshot(values())
  return cards.filter { summary -> conditional[summary]?.let { cardVisible(it, snapshot) } ?: true }
}
