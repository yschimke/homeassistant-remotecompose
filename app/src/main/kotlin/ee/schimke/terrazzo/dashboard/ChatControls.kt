package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.HaActionDispatcher
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.LocalRelativeTimeTick
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.rememberRelativeTimeTick
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.withLiveStates
import ee.schimke.terrazzo.feedback.rememberInteractionFeedback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One card the agent showed in the chat (`show_controls`), on the phone: [card] drawn by
 * [ChatControlCard] against the session's live states (over [loaded], the open dashboard's
 * snapshot, which keeps the instance's metadata), with its taps run as the dashboard's are: a
 * switch switches, unless controls are [readOnly], and more-info opens the entity's sheet.
 *
 * The card follows the app's controls lock ([readOnly]: the top bar's lock, over Settings' "Start
 * with controls unlocked"), with no lock of its own. Locked, it shows a lock badge and a tap runs
 * nothing: it gets the reject cue and, in [prompts], "Controls are locked" with Unlock ([onUnlock],
 * which unlocks the whole app session). A lock or alarm card stays read-only whatever the lock
 * says, and offers no Unlock. See [rememberChatCardDispatcher].
 */
@Composable
internal fun ChatCardHost(
  session: HaSession,
  readOnly: Boolean,
  loaded: HaSnapshot?,
  card: JsonObject,
  slots: List<String>,
  modifier: Modifier = Modifier,
  prompts: ChatCardPrompts? = null,
  onUnlock: () -> Unit = {},
) {
  val type = (card["type"] as? JsonPrimitive)?.content ?: return
  val config = remember(card) { CardConfig(type, card) }
  val live by session.liveStates.collectAsStateWithLifecycle()
  val states =
    when (val now = live) {
      null -> loaded
      else -> loaded?.withLiveStates(now) ?: now
    } ?: return
  // A camera's picture keeps its URL between frames: the dashboard moves it on a frame every few
  // seconds, and the chat's card is outside the dashboard's list, so it asks for the same frames.
  val cameras =
    remember(config, slots) {
      (slots + cardEntityIds(config)).filterTo(mutableSetOf()) { it.startsWith("camera.") }
    }
  val snapshot = rememberLiveCameraFrames(states, cameras)
  var moreInfo by rememberSaveable { mutableStateOf<String?>(null) }
  // A lock or an alarm panel is shown but never switched from a chat card, as Terrazzo's MCP
  // tools refuse them (`mcp.READ_ONLY_DOMAINS`): the agent chose the card, so the person opens
  // the dashboard or the entity sheet to change one.
  val cardEntities = remember(config) { cardEntityIds(config) }
  val chatReadOnly = chatSlotsReadOnly(slots + cardEntities)
  val locked = readOnly || chatReadOnly
  val dispatcher =
    rememberChatCardDispatcher(
      session,
      readOnly = readOnly,
      chatReadOnly = chatReadOnly,
      snapshot = snapshot,
      prompts = prompts,
      onUnlock = onUnlock,
      onMoreInfo = { moreInfo = it },
    )
  // Cards showing a relative time ("3 h ago") move on with this tick, as on the dashboard: the
  // chat sits beside the dashboard's screen, outside its providers.
  CompositionLocalProvider(LocalRelativeTimeTick provides rememberRelativeTimeTick()) {
    Box(modifier) {
      ChatControlCard(session, config, snapshot, dispatcher)
      // The badge marks controls that won't fire: a card that only shows (a sensor, a camera) has
      // none, so it shows no lock.
      if (locked && chatCardHasControls(slots + cardEntities)) {
        Icon(
          Icons.Filled.Lock,
          contentDescription = CHAT_CARD_LOCKED,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(16.dp),
        )
      }
    }
  }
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

/**
 * The taps of a chat card. While controls are locked ([readOnly]) or the card is a lock or an alarm
 * ([chatReadOnly]) every write is dropped with the reject cue; a locked one offers Unlock in
 * [prompts] (not a read-only card's, which Unlock would not let run). Unlocked, a tap runs as on
 * the dashboard, except a high-risk one (`HighRiskActions`: a garage door), which waits for the
 * person to confirm it in [prompts], naming the entity, and with no prompts to ask in runs nothing.
 * [prompts] is shared by every card in the chat, so a newer tap's question replaces the last.
 */
@Composable
internal fun rememberChatCardDispatcher(
  session: HaSession,
  readOnly: Boolean,
  chatReadOnly: Boolean,
  snapshot: HaSnapshot,
  prompts: ChatCardPrompts?,
  onUnlock: () -> Unit = {},
  onMoreInfo: (String) -> Unit = {},
): HaActionDispatcher {
  val locked = readOnly || chatReadOnly
  val unlock by rememberUpdatedState(onUnlock)
  val current by rememberUpdatedState(snapshot)
  val lockedNow by rememberUpdatedState(locked)
  val dashboard =
    rememberDashboardActionDispatcher(
      session,
      readOnly = locked,
      feedback = rememberInteractionFeedback(),
      stateOf = { id -> current.states[id]?.state },
      onMoreInfo = onMoreInfo,
      onLocked = { action, replay ->
        if (!chatReadOnly)
          prompts?.unlock?.offer(lockedAction(action, current, replay)) { unlock() }
      },
    )
  return remember(dashboard, prompts) {
    HaActionDispatcher { action ->
      if (!lockedNow && HighRiskActions.isHighRisk(action, current)) {
        prompts?.confirm?.offer(highRiskConfirm(action, current)) {
          if (!lockedNow) dashboard.dispatch(action)
        }
      } else {
        dashboard.dispatch(action)
      }
    }
  }
}

/**
 * The chat's prompts in [host], one set for every card it shows: "Controls are locked" with Unlock,
 * and a high-risk tap's confirmation. Each replaces the one before, whichever card asked, so Unlock
 * or Run only ever acts on the latest tap. Unlocking some other way (the top bar's lock) drops an
 * Unlock still showing; locking again drops a confirmation, which would run a tap the lock refuses.
 */
@Composable
internal fun rememberChatCardPrompts(host: SnackbarHostState, readOnly: Boolean): ChatCardPrompts {
  val scope = rememberCoroutineScope()
  val prompts =
    remember(host, scope) {
      ChatCardPrompts(UnlockPrompts(host, scope), HighRiskConfirms(host, scope))
    }
  LaunchedEffect(readOnly, prompts) {
    if (readOnly) prompts.confirm.cancel() else prompts.unlock.cancel()
  }
  return prompts
}

internal class ChatCardPrompts(val unlock: UnlockPrompts, val confirm: HighRiskConfirms)

internal const val CHAT_CARD_LOCKED = "Controls locked"
internal const val HIGH_RISK_RUN = "Run"

/** The question before a high-risk [action] runs, naming what it works on. */
internal fun highRiskConfirm(action: HaAction, snapshot: HaSnapshot): String {
  val entityId =
    when (action) {
      is HaAction.Toggle -> action.entityId
      is HaAction.CallService -> action.entityId
      is HaAction.SetValue -> action.entityId
      else -> null
    }
  val name = entityId?.let { id ->
    (snapshot.states[id]?.attributes?.get("friendly_name") as? JsonPrimitive)?.content ?: id
  }
  return if (name != null) "Run this on $name?" else "This opens or unlocks something. Run it?"
}

/** Asks before a high-risk chat tap runs; a newer tap's question replaces the one before. */
internal class HighRiskConfirms(
  private val host: SnackbarHostState,
  private val scope: CoroutineScope,
) {
  private var pending: Job? = null

  fun offer(message: String, run: () -> Unit) {
    cancel()
    pending = scope.launch {
      val result =
        host.showSnackbar(
          message = message,
          actionLabel = HIGH_RISK_RUN,
          withDismissAction = true,
          duration = SnackbarDuration.Short,
        )
      if (result == SnackbarResult.ActionPerformed) run()
    }
  }

  fun cancel() {
    pending?.cancel()
    pending = null
  }
}

/**
 * Domains whose cards only show: nothing on them is switched, so a lock badge would say nothing.
 */
internal val CHAT_DISPLAY_DOMAINS =
  setOf(
    "sensor",
    "binary_sensor",
    "weather",
    "camera",
    "image",
    "calendar",
    "todo",
    "person",
    "device_tracker",
    "zone",
    "sun",
    "event",
  )

/** Whether a chat card for [entityIds] has a control the controls lock holds. */
internal fun chatCardHasControls(entityIds: List<String>): Boolean = entityIds.any {
  it.substringBefore('.') !in CHAT_DISPLAY_DOMAINS
}

/** Domains a chat card shows but never switches: Terrazzo's MCP tools refuse them too. */
internal val CHAT_READ_ONLY_DOMAINS = setOf("lock", "alarm_control_panel")

/** Whether a chat card showing [slots] is read-only whatever the controls lock says. */
internal fun chatSlotsReadOnly(slots: List<String>): Boolean = slots.any {
  it.substringBefore('.') in CHAT_READ_ONLY_DOMAINS
}
