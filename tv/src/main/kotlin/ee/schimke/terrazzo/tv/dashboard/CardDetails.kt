package ee.schimke.terrazzo.tv.dashboard

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.formatState
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.shared.CardControl
import ee.schimke.terrazzo.tv.ui.Confirm
import ee.schimke.terrazzo.tv.ui.TV_EDGE_Y
import ee.schimke.terrazzo.tv.ui.TvButton
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * [card] opened from across the room: the card itself, each entity on it in large type, and the
 * last day as a chart or its latest changes. While [unlocked], an entity that can be switched has
 * its buttons; Back closes.
 */
@Composable
internal fun CardDetails(
  session: HaSession,
  card: CardConfig,
  snapshot: HaSnapshot,
  unlocked: Boolean,
  onUnlock: () -> Unit,
  onClose: () -> Unit,
) {
  Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    ProvideCardUpdates(session) {
      Row(
        Modifier.width(860.dp)
          .padding(vertical = TV_EDGE_Y)
          .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(28.dp))
          .padding(28.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
      ) {
        val registry = remember { defaultRegistry() }
        val entities =
          remember(card, snapshot.states.keys) {
            cardEntityIds(card).filter { it in snapshot.states }.take(MAX_ENTITIES)
          }
        Column(
          Modifier.width(340.dp).verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          cardTitle(card, snapshot)?.let {
            Text(
              it,
              style = MaterialTheme.typography.headlineSmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
          CardPicture(card, snapshot, registry, session.baseUrl)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Entities(
            session,
            entities,
            snapshot,
            unlocked,
            onUnlock,
            onClose,
            Modifier.weight(1f, fill = false),
          )
          val charted =
            entities.filter { hasHistory(snapshot.states.getValue(it)) }.take(MAX_CHARTED)
          val history = rememberHistory(session, charted)
          val readings = history.filterValues(::isReadings)
          if (readings.isNotEmpty())
            CardPicture(
              historyCard(readings.keys),
              snapshot.copy(history = readings),
              registry,
              session.baseUrl,
            )
          LastChanges(recentChanges(history - readings.keys, snapshot), named = entities.size > 1)
        }
      }
    }
  }
}

@Composable
private fun Entities(
  session: HaSession,
  entities: List<String>,
  snapshot: HaSnapshot,
  unlocked: Boolean,
  onUnlock: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scope = rememberCoroutineScope()
  val first = remember { FocusRequester() }
  var asking by remember { mutableStateOf<CardControl?>(null) }
  var refused by remember { mutableStateOf<String?>(null) }
  val controls = entities.associateWith { entityControls(it, snapshot) }
  // Again once unlocked: the button that was pressed goes, and the remote needs somewhere to be.
  LaunchedEffect(unlocked) {
    // Locked again, as leaving the app does: a question still open goes with it.
    if (!unlocked) asking = null
    runCatching { first.requestFocus() }
  }
  val open by rememberUpdatedState(unlocked)

  fun run(action: HaAction.CallService) {
    if (!open) return
    refused = null
    scope.launch {
      if (!runControl(session, action, snapshot))
        refused = "Home Assistant didn't do that. Try again."
    }
  }

  asking
    ?.takeIf { unlocked }
    ?.let { control ->
      val action = control.action ?: return@let
      val name = snapshot.nameOf(action.entityId.orEmpty())
      Confirm("${control.label} $name?", control.label, onNo = { asking = null }) {
        asking = null
        run(action)
      }
    }
  Column(
    modifier.verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    refused?.let {
      Text(
        it,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
      )
    }
    if (!unlocked && controls.values.any { it != null })
      TvButton(
        "Unlock controls",
        onUnlock,
        Modifier.padding(4.dp).focusRequester(first),
        icon = "mdi:lock-open-variant",
      )
    entities.forEachIndexed { index, id ->
      val here = controls.getValue(id).takeIf { unlocked }
      EntityRow(
        snapshot.nameOf(id),
        formatState(snapshot.states[id], snapshot),
        here?.reading,
        here?.primary.orEmpty() + here?.secondary.orEmpty(),
        if (index == 0) first else null,
      ) { control ->
        val action = control.action
        if (action == null || control.selected) return@EntityRow
        if (HighRiskActions.isHighRisk(action, snapshot)) asking = control else run(action)
      }
    }
    if (entities.isEmpty()) TvButton("Close", onClose, Modifier.padding(4.dp).focusRequester(first))
  }
}

/** The signs the shared controls go by, as icons: many TVs draw the signs as colour emoji. */
private val SIGNS =
  mapOf(
    "⏮" to "mdi:skip-previous",
    "⏸" to "mdi:pause",
    "▶" to "mdi:play",
    "⏭" to "mdi:skip-next",
    "🔉" to "mdi:volume-minus",
    "🔊" to "mdi:volume-plus",
    "−" to "mdi:minus",
    "+" to "mdi:plus",
  )

/** One entity, large. Focusable itself only without buttons, so the remote can still scroll by. */
@Composable
private fun EntityRow(
  name: String,
  state: String,
  reading: String?,
  controls: List<CardControl>,
  focus: FocusRequester?,
  onControl: (CardControl) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  val interactions = remember { MutableInteractionSource() }
  val focused by interactions.collectIsFocusedAsState()
  val requested = if (focus == null) Modifier else Modifier.focusRequester(focus)
  Column(
    Modifier.fillMaxWidth()
      .then(
        if (controls.isEmpty()) requested.focusable(interactionSource = interactions) else Modifier,
      )
      .background(colors.surfaceContainerHigh, shape)
      .border(2.dp, if (focused) colors.primary else Color.Transparent, shape)
      .padding(horizontal = 18.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        name,
        Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium,
        color = colors.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.width(16.dp))
      Text(
        listOfNotNull(state, reading).joinToString("  ·  "),
        style = MaterialTheme.typography.titleLarge,
        color = colors.primary,
      )
    }
    if (controls.isNotEmpty())
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        controls.forEachIndexed { index, control ->
          val icon = SIGNS[control.label]
          TvButton(
            if (icon == null) control.label else "",
            // Never disabled as it runs out: the remote would be left on nothing.
            onClick = { onControl(control) },
            modifier = if (index == 0) requested else Modifier,
            icon = icon,
            selected = control.selected,
            description = "${control.description}, $name",
          )
        }
      }
  }
}

/** When doors, lights and the like last changed, newest first: what a chart has no line for. */
@Composable
private fun LastChanges(changes: List<Change>, named: Boolean) {
  if (changes.isEmpty()) return
  val context = LocalContext.current
  val clock = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
  val colors = MaterialTheme.colorScheme
  Column(
    Modifier.fillMaxWidth()
      .background(colors.surfaceContainerHigh, RoundedCornerShape(16.dp))
      .padding(horizontal = 18.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text("Last changes", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
    changes.forEach { change ->
      val at = Date(change.at.toEpochMilliseconds())
      val time = clock.format(at)
      Row {
        Text(
          if (named) "${change.name}: ${change.state}" else change.state,
          Modifier.weight(1f),
          style = MaterialTheme.typography.bodyLarge,
          color = colors.onSurface,
        )
        Text(
          if (DateUtils.isToday(at.time)) time else "Yesterday $time",
          style = MaterialTheme.typography.bodyLarge,
          color = colors.onSurfaceVariant,
        )
      }
    }
  }
}

/** The last day of [entities]; empty until it is read, and where there is none. */
@Composable
private fun rememberHistory(
  session: HaSession,
  entities: List<String>,
): Map<String, List<HistoryPoint>> {
  val history by
    produceState(emptyMap<String, List<HistoryPoint>>(), session, entities) {
      if (entities.isEmpty()) return@produceState
      value =
        try {
          session.fetchHistory(entities, HISTORY_HOURS)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          emptyMap() // The card and its states are still worth showing.
        }
    }
  return history
}

private fun historyCard(entities: Collection<String>) =
  CardConfig(
    CardTypes.HISTORY_GRAPH,
    JsonObject(
      mapOf(
        "type" to JsonPrimitive(CardTypes.HISTORY_GRAPH),
        "title" to JsonPrimitive("Last 24 hours"),
        "hours_to_show" to JsonPrimitive(HISTORY_HOURS),
        "entities" to JsonArray(entities.map(::JsonPrimitive)),
      ),
    ),
  )

private const val HISTORY_HOURS = 24
private const val MAX_ENTITIES = 20
/** As many as a chart stays readable with from a sofa. */
private const val MAX_CHARTED = 4
