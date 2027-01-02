package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDetails
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.components.HaAction
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Domains whose cards only show: nothing on them is switched, so a lock badge would say nothing.
 */
val CHAT_DISPLAY_DOMAINS: Set<String> =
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

/** Whether a chat card for [entityIds] has a control a host's checks hold. */
fun chatCardHasControls(entityIds: List<String>): Boolean = entityIds.any {
  it.substringBefore('.') !in CHAT_DISPLAY_DOMAINS
}

/** Domains a chat card shows but never switches: Terrazzo's MCP tools refuse them too. */
val CHAT_READ_ONLY_DOMAINS: Set<String> = setOf("lock", "alarm_control_panel")

/** Whether a chat card showing [slots] is read-only, whatever else the host allows. */
fun chatSlotsReadOnly(slots: List<String>): Boolean = slots.any {
  it.substringBefore('.') in CHAT_READ_ONLY_DOMAINS
}

/** What a high-risk chat tap asks before it runs, naming the entity it acts on. */
fun highRiskConfirm(action: HaAction, snapshot: HaSnapshot): String {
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

/** The confirmation's button. */
const val HIGH_RISK_RUN = "Run"

private val actionJson = Json { ignoreUnknownKeys = true }

/** The action a card's tap [payload] carries, or null if it isn't one this app reads. */
internal fun chatCardAction(payload: String): HaAction? =
  try {
    actionJson.decodeFromString(HaAction.serializer(), payload)
  } catch (_: Exception) {
    null
  }

/**
 * Runs a dashboard card's tap [payload] as the signed-in person: Home Assistant's panel runs it
 * when the app is drawn in one ([AppConnection.hostedAction]); otherwise a navigation opens and
 * anything else is a service call.
 */
internal suspend fun dispatchDashboardPayload(
  connection: AppConnection,
  payload: String,
  uriHandler: UriHandler,
) {
  if (connection.hostedAction?.invoke(payload) == true) return
  val navUri = standaloneNavigationUri(payload, connection.config.baseUrl)
  if (navUri != null) uriHandler.openUri(navUri) else dispatchCardAction(connection.client, payload)
}

/** The payload of a toggle of [entityId]. */
internal fun togglePayload(entityId: String): String = buildJsonObject {
  put("type", "ee.schimke.ha.rc.components.HaAction.Toggle")
  put("entityId", entityId)
}
  .toString()

/**
 * The cards the agent shows in the web and desktop chat (`show_controls`), drawn as the dashboard
 * draws them, with live states, and their taps checked before they fire: a lock's or an alarm
 * panel's card only shows ([chatSlotsReadOnly]), and a tap that opens the house (a garage door, a
 * gate: [HighRiskActions]) asks first ([confirm]). Everything else runs as on the dashboard, which
 * on web and desktop has no controls lock. Draw [Prompts] once, where the chat is.
 */
@Stable
internal class ChatCards(
  private val connection: AppConnection,
  private val scope: CoroutineScope,
  private val uriHandler: UriHandler,
  private val snapshot: () -> HaSnapshot,
) {
  /** The question a high-risk tap waits on, and the tap. */
  var confirm by mutableStateOf<Pair<String, String>?>(null)
    private set

  /** Why the last tap failed. */
  var problem by mutableStateOf<String?>(null)

  /** The card whose details are open: one of several entities, shown together. */
  var details by mutableStateOf<CardDetails?>(null)

  /** The home's states now, which taps are checked against. */
  fun snapshotNow(): HaSnapshot = snapshot()

  /** A card's tap: checked, then run. */
  fun tap(payload: String) {
    val action = chatCardAction(payload)
    // One with its own `confirmation:` was asked about on its card ([ConfirmedWrites]).
    if (
      action != null &&
        action.confirmation == null &&
        HighRiskActions.isHighRisk(action, snapshot())
    )
      confirm = highRiskConfirm(action, snapshot()) to payload
    else run(payload)
  }

  fun run(payload: String) {
    problem = null
    scope.launch {
      try {
        dispatchDashboardPayload(connection, payload, uriHandler)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        problem = "The action could not be completed."
      }
    }
  }

  fun answer(run: Boolean) {
    val asked = confirm ?: return
    confirm = null
    if (run) run(asked.second)
  }

  fun moreInfo(entityId: String) {
    val payload = buildJsonObject {
      put("type", "ee.schimke.ha.rc.components.HaAction.MoreInfo")
      put("entityId", entityId)
    }
      .toString()
    try {
      if (connection.hostedAction?.invoke(payload) != true)
        uriHandler.openUri(
          connection.config.baseUrl.trimEnd('/') + "/lovelace?more-info-entity-id=" + entityId,
        )
    } catch (_: Exception) {
      problem = "Could not open Home Assistant entity details."
    }
  }

  /** The confirmation a high-risk tap waits on, while one does. */
  @Composable
  fun Prompts() {
    details?.let { shown ->
      CardDetailsDialog(
        shown,
        snapshot(),
        remember(connection) { connection.client.historyLoader() },
        onEntity = ::moreInfo,
        onOpenInHomeAssistant = { run(cardActionPayload(HaAction.Navigate(shown.historyPath))) },
        onDismiss = { details = null },
      )
    }
    problem?.let {
      AlertDialog(
        onDismissRequest = { problem = null },
        text = { Text(it) },
        confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } },
      )
    }
    val asked = confirm ?: return
    AlertDialog(
      onDismissRequest = { answer(false) },
      text = { Text(asked.first) },
      confirmButton = { TextButton(onClick = { answer(true) }) { Text(HIGH_RISK_RUN) } },
      dismissButton = { TextButton(onClick = { answer(false) }) { Text("Cancel") } },
    )
  }
}

/** [ChatCards] for [connection], checking taps against [snapshot] as it is when they come. */
@Composable
internal fun rememberChatCards(connection: AppConnection, snapshot: HaSnapshot): ChatCards {
  val scope = rememberCoroutineScope()
  val uriHandler = LocalUriHandler.current
  val current by rememberUpdatedState(snapshot)
  return remember(connection, scope, uriHandler) {
    ChatCards(connection, scope, uriHandler) { current }
  }
}

/**
 * The renderer the web and desktop chat draws the agent's cards with: [cards]' checks, the
 * dashboard's own card drawing ([AuthenticatedCard]) and its design and picture caches.
 */
internal fun chatCardRenderer(
  cards: ChatCards,
  connection: AppConnection,
  snapshot: () -> HaSnapshot,
  designCache: DashboardLoadCache<LibraryDesignKey, ByteArray?>,
  pictureCache: DashboardLoadCache<EntityPictureKey, androidx.compose.ui.graphics.ImageBitmap>,
  cardStyle: String,
  dark: Boolean,
): ChatCardRenderer = { card, slots, modifier ->
  val type = (card["type"] as? JsonPrimitive)?.content
  if (type != null) {
    val config = remember(card) { CardConfig(type, card) }
    // A camera moves on a frame every few seconds, as the phone's chat cameras do.
    val cameras =
      remember(card, slots) {
        (slots + listOfNotNull((card["entity"] as? JsonPrimitive)?.content)).filterTo(
          mutableSetOf(),
        ) {
          it.startsWith("camera.")
        }
      }
    val framed = rememberCameraFrames(snapshot(), cameras, pictureCache)
    Box(modifier) {
      AuthenticatedCard(
        config,
        framed,
        connection.client,
        designCache,
        pictureCache,
        cardStyle,
        dark,
        onMoreInfo = cards::moreInfo,
        onDetails = { cards.details = it },
        onAction = cards::tap,
        onToggle = { cards.tap(togglePayload(it)) },
        onService = { domain, service, data ->
          cards.tap(
            buildJsonObject {
              put("type", "ee.schimke.ha.rc.components.HaAction.CallService")
              put("domain", domain)
              put("service", service)
              put("serviceData", data)
            }
              .toString(),
          )
        },
        // A lock or an alarm panel is shown, never switched, from a card the agent chose.
        readOnly = chatSlotsReadOnly(slots),
      )
    }
  }
}
