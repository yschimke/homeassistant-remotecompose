package ee.schimke.terrazzo.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.liveDashboardSnapshots
import ee.schimke.terrazzo.core.session.terrazzo
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/**
 * How the phone reaches agent sessions: Home Assistant's own, answered by its conversation agent.
 */
internal class PhoneAgentEdits(val edits: AgentEdits)

/**
 * The agent sessions [session] can hold: the Terrazzo integration's, in Home Assistant; null when
 * this session can't hold any (no integration, or demo mode without it).
 */
@Composable
internal fun rememberPhoneAgentEdits(session: HaSession): PhoneAgentEdits? =
  remember(session) { session.terrazzo?.agentEdits?.let { PhoneAgentEdits(it) } }

/**
 * The phone's agent sessions on one dashboard ([AgentEditScreen]): its open and recent sessions, or
 * straight into one about [startScope] (a section's long press). Drafts are drawn with the
 * dashboard's own cards and live states.
 */
@Composable
internal fun AgentSessionsScreen(
  session: HaSession,
  edits: PhoneAgentEdits,
  urlPath: String?,
  title: String?,
  saveBlockedReason: String?,
  startScope: EditScope?,
  onBack: () -> Unit,
  onApplied: () -> Unit,
  /** Takes a draft into the dashboard editor to adjust by hand ([AgentEditScreen]'s Adjust). */
  onEditDraft: ((draft: JsonObject, baseline: JsonObject?) -> Unit)? = null,
  /** A session to open at once: a new dashboard just started. */
  initialSessionId: String? = null,
  dashboardAgent: DashboardAgent = DashboardAgent.Off,
) {
  // Cards in a draft are live: they keep up with Home Assistant as the dashboard does.
  val snapshot by
    rememberLiveSnapshot(session, urlPath, initial = null) {
      runCatching<Pair<Dashboard?, HaSnapshot>> { session.loadDashboard(urlPath) }
        .recoverCatching { null to session.loadSnapshot() }
        .getOrThrow()
    }
  AgentEditScreen(
    edits = edits.edits,
    urlPath = urlPath,
    title = title,
    snapshot = snapshot,
    onBack = onBack,
    onApplied = onApplied,
    writeBlockedReason = saveBlockedReason,
    startScope = startScope,
    onEditDraft = onEditDraft,
    initialSessionId = initialSessionId,
    dashboardAgent = dashboardAgent,
    renderDashboard = { draft, states, padding ->
      DashboardPreview(session, draft, states, padding)
    },
  ) { _, card ->
    DashboardCardPreview(session, card, snapshot)
  }
}

/**
 * The phone's drafts inbox ([DraftInboxScreen]), its small previews drawn with the home's states:
 * [shown], the dashboard's own, until they are read afresh, then kept live.
 */
@Composable
internal fun PhoneDraftInbox(
  session: HaSession,
  inbox: DraftInboxState,
  shown: HaSnapshot?,
  onOpen: (AgentEditSession) -> Unit,
  onBack: () -> Unit,
) {
  val snapshot by
    rememberLiveSnapshot(session, null, initial = shown) { null to session.loadSnapshot() }
  DraftInboxScreen(inbox, snapshot, onOpen, onBack) { _, card ->
    DashboardCardPreview(session, card, snapshot)
  }
}

/**
 * The home's states for cards outside a saved dashboard: [initial] until [load] answers, then kept
 * up to date as the dashboard's are (the lists of the dashboard it answers with too), by its
 * subscription or, where [HaSession.refreshIntervalMillis] asks for it, by loading again.
 */
@Composable
internal fun rememberLiveSnapshot(
  session: HaSession,
  key: Any?,
  initial: HaSnapshot?,
  load: suspend () -> Pair<Dashboard?, HaSnapshot>,
): State<HaSnapshot> {
  val snapshot = remember(session, key) { mutableStateOf(initial ?: HaSnapshot()) }
  LaunchedEffect(session, key) {
    val (dashboard, loaded) =
      runCatching { load() }.getOrNull() ?: initial?.let { null to it } ?: return@LaunchedEffect
    snapshot.value = loaded
    val interval = session.refreshIntervalMillis
    if (interval != null) {
      while (true) {
        delay(interval)
        runCatching { load() }.onSuccess { snapshot.value = it.second }
      }
    }
    session.liveDashboardSnapshots(loaded, dashboard).collect { snapshot.value = it }
  }
  return snapshot
}
