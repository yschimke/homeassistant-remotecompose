package ee.schimke.terrazzo.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.withLiveStates
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One card the agent showed in the chat (`show_controls`), on the phone: [card] drawn by
 * [ChatControlCard] against the session's live states (over [loaded], the open dashboard's
 * snapshot, which keeps the instance's metadata), with its taps run as the dashboard's are: a
 * switch switches, unless controls are [readOnly], and more-info opens the entity's sheet.
 */
@Composable
internal fun ChatCardHost(
  session: HaSession,
  readOnly: Boolean,
  loaded: HaSnapshot?,
  card: JsonObject,
  slots: List<String>,
  modifier: Modifier = Modifier,
) {
  val type = (card["type"] as? JsonPrimitive)?.content ?: return
  val config = remember(card) { CardConfig(type, card) }
  val live by session.liveStates.collectAsStateWithLifecycle()
  val snapshot =
    when (val now = live) {
      null -> loaded
      else -> loaded?.withLiveStates(now) ?: now
    } ?: return
  var moreInfo by rememberSaveable { mutableStateOf<String?>(null) }
  // A lock or an alarm panel is shown but never switched from a chat card, as Terrazzo's MCP
  // tools refuse them (`mcp.READ_ONLY_DOMAINS`): the agent chose the card, so the person opens
  // the dashboard or the entity sheet to change one.
  val locked =
    readOnly ||
      chatSlotsReadOnly(slots + remember(config) { ee.schimke.ha.rc.cardEntityIds(config) })
  val dispatcher =
    rememberDashboardActionDispatcher(
      session,
      readOnly = locked,
      stateOf = { id -> snapshot.states[id]?.state },
      onMoreInfo = { moreInfo = it },
    )
  ChatControlCard(session, config, snapshot, dispatcher, modifier)
  moreInfo?.let { entityId ->
    EntityMoreInfoSheet(
      entityId = entityId,
      state = snapshot.states[entityId],
      loadHistory = { hours -> session.fetchHistory(listOf(entityId), hours)[entityId].orEmpty() },
      onOpenHistory = null,
      onDismiss = { moreInfo = null },
      readOnly = locked,
      onAction = dispatcher::dispatch,
      temperatureUnit = snapshot.temperatureUnit,
    )
  }
}

/** Domains a chat card shows but never switches: Terrazzo's MCP tools refuse them too. */
internal val CHAT_READ_ONLY_DOMAINS = setOf("lock", "alarm_control_panel")

/** Whether a chat card showing [slots] is read-only whatever the controls lock says. */
internal fun chatSlotsReadOnly(slots: List<String>): Boolean = slots.any {
  it.substringBefore('.') in CHAT_READ_ONLY_DOMAINS
}
