package ee.schimke.terrazzo.dashboard

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import ee.schimke.ha.rc.AlarmKeypadCoordinator
import ee.schimke.ha.rc.CardDocumentCache
import ee.schimke.ha.rc.HaActionDispatcher
import ee.schimke.ha.rc.LocalCardDocumentCache
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.capture.SessionCaptures
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import ee.schimke.terrazzo.core.logs.LogStore
import ee.schimke.terrazzo.core.session.CoverCommand
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.demoCoverPositionPercent
import ee.schimke.terrazzo.feedback.FeedbackCue
import ee.schimke.terrazzo.feedback.InteractionFeedback
import ee.schimke.terrazzo.feedback.feedbackCueFor
import ee.schimke.terrazzo.shared.ActionConfirmDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Build the [HaActionDispatcher] that backs `LocalHaActionDispatcher` for the dashboard surface.
 * The dispatcher fans actions out by type:
 *
 * - [HaAction.Url] → `Intent.ACTION_VIEW` (opens a browser); an app-relative `/path` opens on the
 *   session's Home Assistant.
 * - [HaAction.Toggle] / [HaAction.CallService] → live `HaSession` calls through `call_service`
 *   (`homeassistant.toggle` for the bare `Toggle` form); demo sessions route through
 *   [DemoHaSession.actionRouter] so taps are visible without a network round-trip.
 * - [HaAction.Navigate] → [onNavigate], which moves the dashboard to the path's dashboard and view.
 * - [HaAction.MoreInfo] → [onMoreInfo], which shows the entity's details.
 *
 * With [feedback], every action that changes something is also felt (and, if the user turned sounds
 * on, heard): a toggle-on / toggle-off for switches — [stateOf] tells which way a bare toggle flips
 * — a key tap for keypads, a confirm for an alarm, and a reject when locked controls drop an action
 * or the service call fails.
 *
 * A write dropped because controls are locked goes to [onLocked] with a `replay` that runs it as if
 * they had been unlocked, so the host can offer to unlock right where the tap failed (and, for a
 * low-risk action, still do what was tapped).
 *
 * An action with a `confirmation:` asks it first, in a dialog this composable shows; a locked write
 * asks after its controls are unlocked.
 *
 * A thermostat's or humidifier's new set point goes through [setPoints], so the card shows it at
 * once: the screen draws from [PendingSetPoints.applyTo] and passes each reported snapshot to
 * [PendingSetPoints.observe]. A call that fails goes to [onFailed] (null for a set point Home
 * Assistant took but never reported), so the screen can say so.
 *
 * In demo mode the dispatcher also evicts the [CardDocumentCache] so cards baking state into bytes
 * (e.g. the garage shutter card's `closedFraction`) re-encode against the new snapshot on the next
 * dashboard refresh — without that, toggles fire but the visual doesn't update.
 */
@Composable
fun rememberDashboardActionDispatcher(
  session: HaSession,
  setPoints: PendingSetPoints,
  readOnly: Boolean = true,
  feedback: InteractionFeedback? = null,
  stateOf: (String) -> String? = { null },
  onNavigate: (String) -> Unit = {},
  onMoreInfo: (String) -> Unit = {},
  onControl: (String) -> Unit = {},
  onLocked: (action: HaAction, replay: () -> Unit) -> Unit = { _, _ -> },
  onFailed: (entityId: String?, failure: Throwable?) -> Unit = { _, _ -> },
): HaActionDispatcher {
  val context = LocalContext.current
  val cache = LocalCardDocumentCache.current
  val scope = rememberCoroutineScope()
  val logStore = LocalTerrazzoGraph.current.logStore
  // Read fresh each dispatch so toggling the chip takes effect without
  // recreating the dispatcher (and losing AlarmKeypadCoordinator state).
  val readOnlyState = rememberUpdatedState(readOnly)
  val stateOfState = rememberUpdatedState(stateOf)
  val onNavigateState = rememberUpdatedState(onNavigate)
  val onMoreInfoState = rememberUpdatedState(onMoreInfo)
  val control = rememberUpdatedState(onControl)
  val onLockedState = rememberUpdatedState(onLocked)
  val onFailedState = rememberUpdatedState(onFailed)
  var asked by remember(session) { mutableStateOf<ConfirmedAction?>(null) }
  asked?.let { pending ->
    ActionConfirmDialog(pending.confirmation) { yes ->
      asked = null
      if (yes) pending.run()
    }
  }
  return remember(session, context, cache, scope, logStore, feedback, setPoints) {
    val core =
      DashboardActionDispatcher(
        context.applicationContext,
        session,
        cache,
        scope,
        logStore,
        readOnly = { readOnlyState.value },
        setPoints = setPoints,
        onFailure = { entityId, failure ->
          feedback?.play(FeedbackCue.Reject)
          onFailedState.value(entityId, failure)
        },
        onNavigate = { onNavigateState.value(it) },
        onMoreInfo = { onMoreInfoState.value(it) },
        onControl = { control.value(it) },
        onLocked = { action, replay -> onLockedState.value(action, replay) },
        onConfirm = { action, run ->
          action.confirmation?.let { confirmation ->
            asked =
              ConfirmedAction(confirmation) {
                // The feel of a confirmed action belongs to the yes, not to the tap that asked.
                feedbackCueFor(action) { stateOfState.value(it) }?.let { feedback?.play(it) }
                run()
              }
          }
        },
      )
    // The keypad coordinator buffers per-key host actions and
    // translates ARM intents into a single `call_service` with the
    // entered code attached. Other action variants pass through.
    val dispatcher = AlarmKeypadCoordinator(core, scope)
    if (feedback == null) dispatcher
    else
      HaActionDispatcher { action ->
        // Cue before dispatching: the feel belongs to the touch, not to the round trip.
        feedbackCueFor(action) { stateOfState.value(it) }
          ?.let { cue ->
            // Locked controls drop every write; a keypad key only fills the local buffer.
            val dropped = readOnlyState.value && cue != FeedbackCue.Key
            if (dropped) feedback.play(FeedbackCue.Reject)
            else if (action.confirmation == null) feedback.play(cue)
          }
        dispatcher.dispatch(action)
      }
  }
}

/** An action waiting on its [confirmation]; [run] runs it. */
private class ConfirmedAction(val confirmation: ActionConfirmation, val run: () -> Unit)

private class DashboardActionDispatcher(
  private val context: Context,
  private val session: HaSession,
  private val cache: CardDocumentCache,
  private val scope: CoroutineScope,
  private val logStore: LogStore,
  private val readOnly: () -> Boolean,
  private val setPoints: PendingSetPoints,
  private val onFailure: (String?, Throwable?) -> Unit,
  private val onNavigate: (String) -> Unit = {},
  private val onMoreInfo: (String) -> Unit = {},
  private val onControl: (String) -> Unit,
  private val onLocked: (HaAction, () -> Unit) -> Unit = { _, _ -> },
  private val onConfirm: (HaAction, () -> Unit) -> Unit,
) : HaActionDispatcher {
  override fun dispatch(action: HaAction) {
    // Log every dispatched action (before any network round-trip)
    // so the debug Logs view sees the tap even if the call fails.
    // Unwired variants are still recorded so the screen reflects
    // that the tap landed.
    recordToLog(action)
    capture(action)
    when (action) {
      is HaAction.Url -> confirmed(action) { launchUrl(action.url) }
      is HaAction.Toggle,
      is HaAction.CallService -> runWrite(action)
      // A slider's release: a service call with the value it was dragged to; one released where it
      // rested (a tap) changes nothing and sends nothing.
      is HaAction.SetValue -> if (action.toCallService() != null) runWrite(action)
      // Navigation and more-info only show something: read-only mode keeps them.
      is HaAction.Navigate -> confirmed(action) { onNavigate(action.path) }
      is HaAction.MoreInfo -> confirmed(action) { onMoreInfo(action.entityId) }
      // AlarmKey / AlarmIntent should be intercepted upstream by
      // AlarmKeypadCoordinator; logging here means an alarm-panel
      // action escaped the coordinator (most likely a bug).
      is HaAction.AlarmKey,
      is HaAction.AlarmIntent,
      HaAction.None -> Log.i(TAG, "Action not yet wired: $action")
      is HaAction.AlarmPin ->
        Log.i(TAG, "Alarm PIN action escaped coordinator for ${action.entityId}")
    }
  }

  /** To the session capture, if one runs: what was tapped and what became of it. */
  private fun capture(action: HaAction) {
    val outcome =
      when {
        action is HaAction.Url || action is HaAction.Navigate || action is HaAction.MoreInfo ->
          "shown"
        readOnly() -> "locked"
        action.confirmation != null -> "asked"
        else -> "sent"
      }
    SessionCaptures.action(CaptureSurfaces.DASHBOARD, action, outcome)
  }

  /** Runs [run] at once, or once the person says yes to [action]'s `confirmation:`. */
  private fun confirmed(action: HaAction, run: () -> Unit) {
    if (action.confirmation == null) run() else onConfirm(action, run)
  }

  /** Runs a write, or hands it to [onLocked] while controls are locked. */
  private fun runWrite(action: HaAction) {
    if (readOnly()) {
      // Never the whole action: a locked alarm keypad's call carries its PIN in the service data.
      Log.i(TAG, "Controls locked: dropping ${action.logLabel()}")
      onLocked(action) { confirmed(action) { perform(action) } }
      return
    }
    confirmed(action) { perform(action) }
  }

  private fun HaAction.logLabel(): String =
    when (this) {
      is HaAction.Toggle -> "toggle for $entityId"
      is HaAction.CallService -> "$domain.$service"
      is HaAction.SetValue -> "$domain.$service for $entityId"
      else -> this::class.simpleName.orEmpty()
    }

  private fun perform(action: HaAction) {
    val target =
      when (action) {
        is HaAction.Toggle -> action.entityId
        is HaAction.CallService -> action.entityId
        is HaAction.SetValue -> action.entityId
        else -> null
      }
    if (target != null && !target.startsWith("alarm_control_panel.")) onControl(target)
    when (action) {
      is HaAction.Toggle -> handleToggle(action.entityId)
      is HaAction.CallService -> handleCallService(action)
      is HaAction.SetValue -> action.toCallService()?.let(::handleCallService)
      else -> Unit
    }
  }

  private fun recordToLog(action: HaAction) {
    val (summary, entityId) =
      when (action) {
        is HaAction.Url -> "Open URL: ${action.url}" to null
        is HaAction.Toggle -> "Toggle" to action.entityId
        is HaAction.CallService -> "Call ${action.domain}.${action.service}" to action.entityId
        is HaAction.MoreInfo -> "More info" to action.entityId
        is HaAction.Navigate -> "Navigate to ${action.path}" to null
        is HaAction.AlarmKey -> "Alarm key ${action.key}" to action.entityId
        is HaAction.AlarmPin -> "Alarm PIN submitted" to action.entityId
        is HaAction.AlarmIntent -> "Alarm ${action.service}" to action.entityId
        is HaAction.SetValue ->
          if (action.isUnchanged) return
          else "Set ${action.field} to ${action.serviceValue}" to action.entityId
        HaAction.None -> return
      }
    logStore.recordLocalAction(summary = summary, entityId = entityId)
  }

  private fun launchUrl(url: String) {
    // HA opens an app-relative `url_path` (`/config/areas`) on its own origin.
    val resolved =
      resolveAgainstBase(session.baseUrl, url)
        ?: run {
          Log.w(TAG, "No Home Assistant URL to open $url against")
          return
        }
    val uri =
      runCatching { Uri.parse(resolved) }.getOrNull()
        ?: run {
          Log.w(TAG, "Refusing to launch unparseable URL: $url")
          return
        }
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
      context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
      Log.w(TAG, "No activity found to open $url", e)
    }
  }

  private fun handleToggle(entityId: String) {
    val demo = session as? DemoHaSession
    if (demo != null) {
      val current = DemoData.snapshot(router = demo.actionRouter).states[entityId]?.state ?: return
      demo.actionRouter.applyToggle(entityId, current)
      cache.clear()
    } else {
      // `homeassistant.toggle` flips on/off across every domain
      // that supports it, so we don't have to special-case
      // light vs switch vs input_boolean per entity prefix.
      launchService(domain = "homeassistant", service = "toggle", entityId = entityId)
    }
  }

  private fun handleCallService(action: HaAction.CallService) {
    val demo = session as? DemoHaSession
    if (demo != null) {
      applyDemoCallService(demo, action)
    } else if (
      setPoints.submit(
        action,
        scope,
        send = { session.callService(it.domain, it.service, it.entityId, it.serviceData) },
        onFailed = { failure ->
          Log.w(TAG, "${action.logLabel()} didn't take for ${action.entityId}", failure)
          onFailure(action.entityId, failure)
        },
      )
    ) {
      // Sent, and shown until Home Assistant reports it.
    } else {
      launchService(
        domain = action.domain,
        service = action.service,
        entityId = action.entityId,
        serviceData = action.serviceData,
      )
    }
  }

  private fun applyDemoCallService(demo: DemoHaSession, action: HaAction.CallService) {
    val entityId = action.entityId ?: return
    when (action.domain) {
      "cover" -> {
        val command =
          when (action.service) {
            "open_cover" -> CoverCommand.Open
            "close_cover" -> CoverCommand.Close
            "stop_cover" -> CoverCommand.Stop
            else -> return
          }
        val snapshot = DemoData.snapshot(router = demo.actionRouter)
        val position = snapshot.states[entityId]?.demoCoverPositionPercent() ?: 0
        demo.actionRouter.requestCover(
          entityId = entityId,
          command = command,
          nowMs = System.currentTimeMillis(),
          currentPosition = position,
        )
        cache.clear()
      }
      "homeassistant",
      "switch",
      "light",
      "input_boolean" -> {
        if (action.service in TOGGLE_LIKE_SERVICES) {
          val current =
            DemoData.snapshot(router = demo.actionRouter).states[entityId]?.state ?: return
          // `turn_on` with a brightness (the more-info slider) leaves an on light on.
          val flips =
            when (action.service) {
              "turn_on" -> current == "off"
              "turn_off" -> current == "on"
              else -> true
            }
          if (!flips) return
          demo.actionRouter.applyToggle(entityId, current)
          cache.clear()
        }
      }
      "climate",
      "humidifier" ->
        if (demo.actionRouter.applySetPoint(entityId, action.service, action.serviceData)) {
          cache.clear()
        }
      else -> Log.i(TAG, "Demo router has no handler for ${action.domain}.${action.service}")
    }
  }

  private fun launchService(
    domain: String,
    service: String,
    entityId: String?,
    serviceData: kotlinx.serialization.json.JsonObject =
      kotlinx.serialization.json.JsonObject(emptyMap()),
  ) {
    scope.launch {
      runCatching {
        session.callService(
          domain = domain,
          service = service,
          entityId = entityId,
          serviceData = serviceData,
        )
      }
        .onFailure { e ->
          Log.w(TAG, "call_service $domain.$service failed for $entityId", e)
          onFailure(entityId, e)
        }
    }
  }

  companion object {
    private const val TAG = "DashboardAction"
    private val TOGGLE_LIKE_SERVICES = setOf("toggle", "turn_on", "turn_off")
  }
}
