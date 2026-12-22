package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.scopeLabel
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardKey
import ee.schimke.ha.model.HaSnapshot
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The drafts inbox: every draft an agent left on any dashboard, in one list. Home Assistant lists
 * edit sessions by dashboard, and those building a dashboard that doesn't exist yet on their own,
 * so a draft was only found by going to the dashboard it is about, and a new dashboard's only under
 * New dashboard. docs/architecture/dashboard-editing.md.
 */

/**
 * The open sessions with a draft on any of [dashboards] or building a new one, newest draft first.
 * A dashboard that can't be asked (just deleted, not this person's) leaves the rest listed; throws
 * only when none could be.
 */
internal suspend fun loadDraftInbox(
  edits: AgentEdits,
  dashboards: List<DashboardSummary>,
): List<AgentEditSession> = coroutineScope {
  suspend fun asked(block: suspend () -> List<AgentEditSession>) =
    try {
      Result.success(block())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  // The default dashboard has no path of its own, and isn't in every list.
  val paths = (dashboards.map { it.urlPath } + null).distinct()
  val answers =
    (paths.map { path -> async { asked { edits.open(path) } } } +
        async { asked { edits.newDashboards() } })
      .awaitAll()
  if (answers.all { it.isFailure }) answers.first().getOrThrow()
  answers
    .flatMap { it.getOrDefault(emptyList()) }
    .filter { it.isOpen && it.latestDraft != null }
    .distinctBy { it.id }
    .sortedByDescending { it.latestDraft?.at ?: 0.0 }
}

/** Whether [session]'s latest draft waits for the person, rather than for the agent's answer. */
internal fun waitsForPerson(session: AgentEditSession): Boolean {
  val latest = session.latestDraft ?: return false
  return session.isOpen && session.notes.none { it.at > latest.at }
}

/** The drafts on every dashboard, as last read; null before the first answer. */
@Stable
class DraftInboxState(
  internal val edits: AgentEdits,
  internal val dashboards: List<DashboardSummary>,
) {
  var drafts by mutableStateOf<List<AgentEditSession>?>(null)
    private set

  /** Why the last read failed, while there is nothing older to show. */
  var problem by mutableStateOf<String?>(null)
    private set

  val waiting: Int
    get() = drafts.orEmpty().count(::waitsForPerson)

  suspend fun refresh() {
    try {
      drafts = loadDraftInbox(edits, dashboards)
      problem = null
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (drafts == null) problem = agentEditFailure(e)
    }
  }

  /** The name of the dashboard [session] is about: a new one's own title. */
  internal fun title(session: AgentEditSession): String {
    if (session.scope?.isNewDashboard == true) return session.scopeLabel(null)
    val dashboard = dashboards.firstOrNull { it.urlPath == session.urlPath }?.title
    val fallback = session.urlPath ?: "Overview"
    return if (session.scope?.isSection == true)
      "${dashboard ?: fallback} · ${session.scopeLabel(null)}"
    else dashboard ?: fallback
  }
}

/** The inbox over [dashboards], read now, when [refreshKey] changes and every [pollMillis]. */
@Composable
fun rememberDraftInbox(
  edits: AgentEdits?,
  dashboards: List<DashboardSummary>,
  refreshKey: Any? = null,
  pollMillis: Long = DRAFT_INBOX_POLL_MILLIS,
): DraftInboxState? {
  val state = remember(edits, dashboards) { edits?.let { DraftInboxState(it, dashboards) } }
  LaunchedEffect(state, refreshKey) {
    while (state != null) {
      state.refresh()
      delay(pollMillis)
    }
  }
  return state
}

internal const val DRAFT_INBOX_POLL_MILLIS = 60_000L

/** The way in to the inbox from a top bar: nothing while no draft is open anywhere. */
@Composable
fun DraftInboxButton(inbox: DraftInboxState?, onOpen: () -> Unit) {
  if (inbox == null || inbox.drafts.isNullOrEmpty()) return
  val waiting = inbox.waiting
  IconButton(
    onClick = onOpen,
    modifier =
      Modifier.semantics {
        contentDescription =
          when (waiting) {
            0 -> "Drafts"
            1 -> "1 draft to review"
            else -> "$waiting drafts to review"
          }
      },
  ) {
    BadgedBox(badge = { if (waiting > 0) Badge { Text("$waiting") } }) {
      Icon(Icons.Filled.Inbox, contentDescription = null)
    }
  }
}

/**
 * Every draft waiting for the person, then those the agent is changing. A row says which dashboard
 * it is and what changed, with a small picture; tapping it opens its preview ([onOpen]), where it
 * is applied. As a page of its own it has no way back ([onBack] null), only the host's menu
 * ([onOpenHostMenu]), where the host hides its sidebar behind one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftInboxScreen(
  inbox: DraftInboxState,
  snapshot: HaSnapshot,
  onOpen: (AgentEditSession) -> Unit,
  onBack: (() -> Unit)?,
  onOpenHostMenu: (() -> Unit)? = null,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val snackbars = remember { SnackbarHostState() }
  var discarding by remember { mutableStateOf<AgentEditSession?>(null) }
  // Ages move on while the list is open.
  var now by remember { mutableStateOf(kotlin.time.Clock.System.now().toEpochMilliseconds()) }
  LaunchedEffect(inbox) {
    while (true) {
      delay(30_000)
      now = kotlin.time.Clock.System.now().toEpochMilliseconds()
    }
  }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Drafts") },
        navigationIcon = {
          if (onBack != null)
            IconButton(onClick = onBack) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
          else if (onOpenHostMenu != null)
            IconButton(onClick = onOpenHostMenu) {
              Icon(Icons.Filled.Menu, contentDescription = "Open menu")
            }
        },
      )
    },
    snackbarHost = { SnackbarHost(snackbars) },
  ) { padding ->
    val drafts = inbox.drafts
    if (drafts.isNullOrEmpty()) {
      Text(
        when {
          drafts != null -> "No drafts to review."
          else -> inbox.problem ?: "Looking for drafts…"
        },
        Modifier.padding(padding).padding(24.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      return@Scaffold
    }
    val (waiting, asked) = drafts.partition(::waitsForPerson)
    LazyColumn(
      Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      @Composable
      fun row(session: AgentEditSession) =
        DraftRow(
          title = inbox.title(session),
          session = session,
          nowMillis = now,
          snapshot = snapshot,
          onOpen = { onOpen(session) },
          onDiscard = { discarding = session },
          renderCard = renderCard,
        )
      items(waiting, key = { it.id }) { row(it) }
      if (asked.isNotEmpty()) {
        item(key = "asked heading") {
          Text(
            "Waiting for the agent",
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.titleSmall,
          )
        }
        items(asked, key = { it.id }) { row(it) }
      }
    }
  }
  discarding?.let { session ->
    DiscardDraftDialog(
      onDismiss = { discarding = null },
      onDiscard = {
        discarding = null
        scope.launch {
          try {
            inbox.edits.discard(session.id)
            inbox.refresh()
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            snackbars.showSnackbar(agentEditFailure(e))
          }
        }
      },
    )
  }
}

@Composable
private fun DraftRow(
  title: String,
  session: AgentEditSession,
  nowMillis: Long,
  snapshot: HaSnapshot,
  onOpen: () -> Unit,
  onDiscard: () -> Unit,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  var menu by remember { mutableStateOf(false) }
  val quiet = MaterialTheme.colorScheme.onSurfaceVariant
  OutlinedCard(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      session.preview
        ?.takeIf { it.cards.isNotEmpty() }
        ?.let { preview ->
          DraftThumbnail(
            "agent-inbox-${session.id}-${session.latestDraft?.id}",
            preview,
            snapshot,
            renderCard,
          )
        }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          title,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          lastSaidSince(session)
            ?: session.latestDraft?.summary?.takeIf { it.isNotBlank() }
            ?: "A new draft of this dashboard",
          style = MaterialTheme.typography.bodyMedium,
          color = quiet,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
        val about =
          listOfNotNull(
            "New dashboard".takeIf { session.scope?.isNewDashboard == true },
            sessionAge(session.latestDraft?.at ?: 0.0, nowMillis),
          )
        if (about.isNotEmpty())
          Text(
            about.joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = quiet,
          )
      }
      Box {
        IconButton(onClick = { menu = true }) {
          Icon(Icons.Filled.MoreVert, contentDescription = "Options for the $title draft")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
          DropdownMenuItem(
            text = { Text("Discard") },
            onClick = {
              menu = false
              onDiscard()
            },
          )
        }
      }
    }
  }
}
