package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.agent.AgentLiveControls
import ee.schimke.ha.client.agent.AgentPresence
import ee.schimke.ha.client.agent.AgentRelayMessage
import ee.schimke.ha.client.agent.AgentRelayState
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardConflictException
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.openingRequest
import ee.schimke.ha.client.dashboard.scopeLabel
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardKey
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.shared.AgentLivePanel
import ee.schimke.terrazzo.shared.ChatMention
import ee.schimke.terrazzo.shared.DashboardContent
import ee.schimke.terrazzo.shared.LocalScreenCapturer
import ee.schimke.terrazzo.shared.ScreenCaptureRoot
import ee.schimke.terrazzo.shared.ScreenProtectedException
import ee.schimke.terrazzo.shared.drawable
import ee.schimke.terrazzo.shared.encodePng
import ee.schimke.terrazzo.shared.hiddenInScreenshots
import ee.schimke.terrazzo.shared.visibleDashboardCard
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Work on a dashboard with agents, in sessions (docs/architecture/agent-sessions.md). A session has
 * a scope, the whole dashboard or one section ([startScope]), and opens straight into its preview:
 * there is nothing to fill in first. The person talks to the agent in the conversation and pins
 * comments to cards on the preview; the agent's drafts replace the preview as they arrive, drawn
 * with the home's real cards and live states ([renderCard]). Home Assistant's own conversation
 * agent, chosen in the Terrazzo integration, answers every session. **Apply** saves a draft (Home
 * Assistant allows administrators only, and only while the dashboard still holds the config the
 * session started from); **Discard** ends it. One undo is kept.
 *
 * Without [startScope] the screen opens on the dashboard's sessions, open and recent, newest first.
 * The phone and the Terrazzo panel both show this. [writeBlockedReason] (demo mode, say) withholds
 * Apply and Undo: a session can still be started, drafted and reviewed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentEditScreen(
  edits: AgentEdits,
  urlPath: String?,
  title: String?,
  snapshot: HaSnapshot,
  onBack: () -> Unit,
  onApplied: () -> Unit,
  writeBlockedReason: String? = null,
  /** Open straight into a session about this (an open one if there is, else a new one). */
  startScope: EditScope? = null,
  /** A session to open at once: picked up from the dashboard's draft bar. */
  initialSessionId: String? = null,
  /**
   * Back to the dashboard, which keeps showing the session's drafts as they come
   * ([DashboardAgentDraft]): where a session opened from there goes back. Null where the dashboard
   * doesn't show drafts.
   */
  onDashboard: (() -> Unit)? = null,
  /**
   * Takes a draft into the dashboard editor to move and resize by hand before saving: offered as
   * **Adjust** in the menu. Handed the session's baseline too (the config the agent started from),
   * so the editor can refuse a draft made against a dashboard that has since changed, as **Apply**
   * would. Null where there is no editor to take it.
   */
  onEditDraft: ((draft: JsonObject, baseline: JsonObject?) -> Unit)? = null,
  /**
   * The Terrazzo integration's own agent, when it answers every session ([DashboardAgent.enabled]):
   * a connected external client can also join with the session ID.
   */
  dashboardAgent: DashboardAgent = DashboardAgent.Off,
  /**
   * Draws a whole draft exactly as the host's own dashboard screen lays it out, where that isn't
   * [DashboardContent] (the phone's collapsed sections and paired tiles). Its cards do nothing when
   * tapped; the padding keeps the last one clear of what floats over it.
   */
  renderDashboard: (@Composable (Dashboard, HaSnapshot, PaddingValues) -> Unit)? = null,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  // The screen the person can show their agent: the app's own capture root, or this screen's.
  if (LocalScreenCapturer.current == null)
    ScreenCaptureRoot(Modifier.fillMaxSize()) {
      AgentEditScreen(
        edits,
        urlPath,
        title,
        snapshot,
        onBack,
        onApplied,
        writeBlockedReason,
        startScope,
        initialSessionId,
        onDashboard,
        onEditDraft,
        dashboardAgent,
        renderDashboard,
        renderCard,
      )
    }
  else
    AgentEditScreenContent(
      edits,
      urlPath,
      title,
      snapshot,
      onBack,
      onApplied,
      writeBlockedReason,
      startScope,
      initialSessionId,
      onDashboard,
      onEditDraft,
      dashboardAgent,
      renderDashboard,
      renderCard,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentEditScreenContent(
  edits: AgentEdits,
  urlPath: String?,
  title: String?,
  snapshot: HaSnapshot,
  onBack: () -> Unit,
  onApplied: () -> Unit,
  writeBlockedReason: String?,
  startScope: EditScope?,
  initialSessionId: String?,
  onDashboard: (() -> Unit)?,
  onEditDraft: ((draft: JsonObject, baseline: JsonObject?) -> Unit)?,
  dashboardAgent: DashboardAgent,
  renderDashboard: (@Composable (Dashboard, HaSnapshot, PaddingValues) -> Unit)?,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  val capturer = LocalScreenCapturer.current
  val scope = rememberCoroutineScope()
  val snackbars = remember { SnackbarHostState() }
  // Sessions through the design server's relay: presence and the conversation, live.
  val live = edits as? AgentLiveControls
  var sessionId by remember(edits, urlPath) { mutableStateOf(initialSessionId) }
  var session by remember(edits, urlPath) { mutableStateOf<AgentEditSession?>(null) }
  // When the last session reply arrived, and a clock ticking past it: a direct agent's presence
  // ages by elapsed time even when no session event comes (an agent that went quiet sends none).
  var receivedAt by remember(edits, urlPath) { mutableStateOf(0L) }
  var now by remember { mutableStateOf(nowMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(10_000)
      now = nowMillis()
    }
  }
  LaunchedEffect(session) {
    receivedAt = nowMillis()
    now = receivedAt
  }
  val sinceReply = ((now - receivedAt).coerceAtLeast(0) / 1000.0)
  var problem by remember(edits, urlPath) { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }

  // A snackbar suspends until it is dismissed: shown on its own, so the buttons come back at once.
  fun tell(message: String) {
    scope.launch { snackbars.showSnackbar(message) }
  }

  fun run(block: suspend () -> Unit) {
    busy = true
    scope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        tell(agentEditFailure(e))
      } finally {
        busy = false
      }
    }
  }

  suspend fun open(about: EditScope?) {
    // Nothing typed: the opening says what the session is about; the person says the rest.
    val started = edits.start(urlPath, about.openingRequest(title), about)
    session = started.session
    sessionId = started.session.id
  }

  // Asked from a section (or a dashboard's own "Ask your agent"): straight into its session.
  var opened by remember(edits, urlPath, startScope) { mutableStateOf(false) }
  LaunchedEffect(edits, urlPath, startScope) {
    if (startScope == null || opened) return@LaunchedEffect
    opened = true
    run {
      // Every open session on the dashboard, Home Assistant's alone too (started while the
      // design server was out of reach): reopening a section picks its conversation back up.
      val existing = runCatching {
        edits.recent(urlPath)
      }
        .getOrNull()
        ?.firstOrNull { it.isOpen && it.scope sameAs startScope }
      if (existing != null) {
        session = existing
        sessionId = existing.id
      } else open(startScope)
    }
  }

  val id = sessionId
  LaunchedEffect(edits, id) {
    if (id == null) return@LaunchedEffect
    // The subscription ends with its connection: watch again once the app has reconnected.
    while (true) {
      try {
        edits.watch(id).collect {
          session = it
          problem = null
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: HaCommandException) {
        problem = e.reason
      } catch (e: Throwable) {
        // Throwable, not Exception: on Wasm a failed fetch is an Error, and this loop must outlive
        // a network blip or a design server deploy.
        problem = "Reconnecting to Home Assistant…"
      }
      delay(3_000)
    }
  }

  val current = session?.takeIf { it.id == id }
  // The newest draft unless the person picked another, or the applied one once applied.
  var shownDraft by remember(id) { mutableStateOf<String?>(null) }
  val draft = current?.let { s ->
    s.drafts.firstOrNull { it.id == (shownDraft ?: s.applied?.draftId) } ?: s.latestDraft
  }

  // Only from the person's tap: Share screen on the agent's request, or Show the agent unasked.
  fun shareScreen(sessionId: String, requestId: String?) {
    val capture = capturer ?: return
    // Asked again at the tap, by the clock now: nothing is captured for a request that expired.
    val elapsed = (nowMillis() - receivedAt).coerceAtLeast(0) / 1000.0
    if (requestId != null && current?.pendingScreenRequest(elapsed)?.id != requestId) {
      tell("That request has expired. Ask the agent to ask again.")
      return
    }
    run {
      val png =
        try {
          capture.capture()
        } catch (e: ScreenProtectedException) {
          tell(e.message ?: "This screen can't be shared.")
          return@run
        } ?: throw IllegalStateException("The screen couldn't be captured.")
      edits.shareScreen(sessionId, png, requestId)
      tell("Shared your screen with the agent.")
    }
  }

  fun discard(discarded: String) = run {
    edits.discard(discarded)
    // Opened for this one session (a section, the inbox): nothing here to go back to.
    if (startScope != null || initialSessionId != null) onBack()
    else {
      shownDraft = null
      sessionId = null
      session = null
    }
  }
  // Opened on a draft, the preview is all there is, as the dashboard would be; a floating button
  // brings the review tools and hides them again. A session still without one opens on its
  // conversation, and keeps its tools when the first draft arrives. A draft that can't be drawn
  // always has them: they say so.
  val opensOnDraft = remember(id, current == null) { current?.let(::opensFullScreen) == true }
  var toolsPicked by remember(id) { mutableStateOf<Boolean?>(null) }
  val fullScreen =
    !(toolsPicked ?: !opensOnDraft) && draft != null && previewDashboard(draft.config) != null
  val sessionMenu: @Composable () -> Unit = {
    if (current != null && current.isOpen)
      SessionMenu(
        session = current,
        draft = draft,
        busy = busy,
        onShowDraft = { shownDraft = it },
        onEditDraft = onEditDraft.takeUnless { dashboardAgent.enabled },
        onDiscard = { discard(current.id) },
      )
  }

  val barTitle = current?.scopeLabel(title) ?: "Agent sessions"
  val backButton: @Composable () -> Unit = {
    IconButton(
      onClick = {
        when {
          // Opened from the dashboard's draft bar or a section: back there.
          sessionId != null && sessionId == initialSessionId && onDashboard != null -> onDashboard()
          sessionId != null && startScope == null && initialSessionId == null -> {
            sessionId = null
            session = null
          }
          else -> onBack()
        }
      },
    ) {
      Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
    }
  }
  BoxWithConstraints(Modifier.fillMaxSize()) {
    // A landscape keyboard can leave less height than a toolbar and the conversation: the toolbar
    // then scrolls with the content, keeping Back and the field reachable.
    val compactHeight = maxHeight < 240.dp
    val compactBar: (@Composable () -> Unit)? =
      if (!compactHeight) null
      else {
        {
          Row(verticalAlignment = Alignment.CenterVertically) {
            backButton()
            Text(
              barTitle,
              Modifier.weight(1f),
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            sessionMenu()
          }
        }
      }
    Scaffold(
      topBar = {
        if (!compactHeight && !fullScreen)
          TopAppBar(
            title = { Text(barTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = backButton,
            actions = {
              // Only an outside agent over MCP can see a screen: Home Assistant's own can't.
              if (current != null && current.isOpen && current.agentSeesScreens && capturer != null)
                TextButton(
                  onClick = { shareScreen(current.id, null) },
                  enabled = !busy,
                  modifier = Modifier.hiddenInScreenshots(),
                ) {
                  Text(SHOW_THE_AGENT)
                }
              sessionMenu()
            },
          )
      },
      snackbarHost = { SnackbarHost(snackbars) },
    ) { padding ->
      Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
        // Aged by the screen's clock too ([sinceReply], ticking every 10 s): it goes when it
        // expires.
        val request = current?.takeIf { it.isOpen }?.pendingScreenRequest(sinceReply)
        if (request != null && capturer != null)
          ScreenRequestPrompt(
            agentName = current.screenAgentName(),
            request = request,
            busy = busy,
            onShare = { shareScreen(current.id, request.id) },
            onDecline = {
              // The session's subscription brings the answered request back.
              run { edits.declineScreen(current.id, request.id) }
            },
          )
        Box(Modifier.fillMaxWidth().weight(1f)) {
          when {
            id == null && startScope == null ->
              SessionList(
                compactBar = compactBar,
                edits = edits,
                urlPath = urlPath,
                title = title,
                busy = busy,
                snapshot = snapshot,
                run = { block -> run(block) },
                renderCard = renderCard,
                onNew = { run { open(null) } },
                onOpen = { picked ->
                  session = picked
                  sessionId = picked.id
                  // The list leaves out the configurations: the whole session, for its preview.
                  run { edits.get(picked.id).let { if (sessionId == it.id) session = it } }
                },
              )
            current == null ->
              Column {
                compactBar?.invoke()
                Text(problem ?: "Opening the session…", Modifier.padding(24.dp))
              }
            else ->
              SessionReview(
                compactBar = compactBar,
                session = current,
                draft = draft,
                fullScreen = fullScreen,
                onFullScreen = { toolsPicked = !it },
                onShowLatest = { shownDraft = null },
                // A session not relayed by this device (an agent signed in to Home Assistant, or
                // another device) carries its presence and messages itself.
                live =
                  shownLive(
                    relayed = live?.live(current.id)?.collectAsState()?.value,
                    direct =
                      directLive(
                        current,
                        sinceReply,
                        dashboardAgent.shortName.takeIf { dashboardAgent.enabled } ?: "Agent",
                      ),
                  )
                    ?: pendingLive(
                      current,
                      current.agentListening && sinceReply < LISTENING_SECONDS,
                    ),
                liveBusy = busy,
                onComment = { text, target ->
                  run {
                    if (live != null) edits.note(current.id, text, target)
                    else session = edits.note(current.id, text, target)
                  }
                },
                problem = problem,
                snapshot = snapshot,
                busy = busy,
                writeBlockedReason = writeBlockedReason,
                onApply = { draft ->
                  run {
                    session = edits.apply(current.id, draft.id)
                    onApplied()
                    tell(
                      if (current.scope?.isNewDashboard == true) "Done: the dashboard is created."
                      else "Done: your dashboard uses it.",
                    )
                  }
                },
                dashboardAgent = dashboardAgent,
                onUndo = {
                  run {
                    session = edits.undo(current.id)
                    onApplied()
                  }
                },
                // Best effort, quietly: the agent sees the draft as drawn here when it asks.
                onRender = { draftId, png ->
                  scope.launch { runCatching { edits.shareRender(current.id, draftId, png) } }
                },
                onSeen = { draftId -> edits.seen(current.id, draftId) },
                renderDashboard = renderDashboard,
                renderCard = renderCard,
              )
          }
        }
      }
    }
  }
}

/** Whether [session] opens as its draft alone, without the review tools: it has one to review. */
internal fun opensFullScreen(session: AgentEditSession): Boolean =
  session.isOpen && session.drafts.isNotEmpty()

/** Whether two scopes name the same part of a dashboard; a null scope is the whole of it. */
internal infix fun EditScope?.sameAs(other: EditScope?): Boolean {
  val a = this?.takeIf { it.isSection }
  val b = other?.takeIf { it.isSection }
  return a?.view == b?.view && a?.section == b?.section
}

/** What to tell the person when Home Assistant refuses an edit-session command. */
internal fun agentEditFailure(e: Exception): String =
  when {
    e is DashboardConflictException -> e.message.orEmpty()
    e is HaCommandException && e.code == "unauthorized" ->
      "Only a Home Assistant administrator can apply or undo a draft."
    e is HaCommandException && e.code == "unknown_command" ->
      "Update the Terrazzo integration in the Marketplace to ask an agent."
    e is HaCommandException -> e.reason
    else -> e.message ?: "Home Assistant didn't answer."
  }

/**
 * A dashboard's sessions and the one way to start another. The open ones come first, each told
 * apart by where it is, what it changes, how old it is and a small preview of its latest draft; the
 * finished ones (applied or discarded) fold away below, with **Clear finished**. Each row's menu
 * ends it: **Discard** an open session, **Remove from list** a finished one.
 */
@Composable
private fun SessionList(
  compactBar: (@Composable () -> Unit)?,
  edits: AgentEdits,
  urlPath: String?,
  title: String?,
  busy: Boolean,
  snapshot: HaSnapshot,
  onNew: () -> Unit,
  onOpen: (AgentEditSession) -> Unit,
  run: (suspend () -> Unit) -> Unit,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  var sessions by remember(edits, urlPath) { mutableStateOf<List<AgentEditSession>?>(null) }
  var showFinished by remember(edits, urlPath) { mutableStateOf(false) }
  LaunchedEffect(edits, urlPath) {
    sessions = runCatching { edits.recent(urlPath) }.getOrDefault(sessions.orEmpty())
  }
  // Ages move on while the list is open.
  var now by remember { mutableStateOf(nowMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(30_000)
      now = nowMillis()
    }
  }

  fun end(block: suspend () -> Unit) = run {
    block()
    sessions = edits.recent(urlPath)
  }

  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    compactBar?.invoke()
    Button(enabled = !busy, onClick = onNew) { Text("New session") }
    val listed = sessions
    val (open, finished) = listed.orEmpty().partition { it.isOpen }
    @Composable
    fun row(s: AgentEditSession) =
      SessionRow(
        session = s,
        title = title,
        nowMillis = now,
        busy = busy,
        snapshot = snapshot,
        onOpen = { onOpen(s) },
        onEnd = { end { if (s.isOpen) edits.discard(s.id) else edits.close(s.id) } },
        renderCard = renderCard,
      )
    when {
      listed == null ->
        Text("Loading sessions…", color = MaterialTheme.colorScheme.onSurfaceVariant)
      listed.isEmpty() ->
        Text(
          "No sessions on ${title ?: "this dashboard"} yet.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      else -> {
        if (open.isEmpty())
          Text(
            "Nothing waiting on ${title ?: "this dashboard"}.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        open.forEach { row(it) }
        if (finished.isNotEmpty()) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showFinished = !showFinished }) {
              Text(
                if (showFinished) "Hide finished (${finished.size})"
                else "Show finished (${finished.size})",
              )
            }
            Box(Modifier.weight(1f))
            TextButton(
              enabled = !busy,
              onClick = { end { finished.forEach { edits.close(it.id) } } },
            ) {
              Text("Clear finished")
            }
          }
          if (showFinished) finished.forEach { row(it) }
        }
      }
    }
  }
}

/** One session in the list: where, what, how old and in what state, with its draft drawn small. */
@Composable
private fun SessionRow(
  session: AgentEditSession,
  title: String?,
  nowMillis: Long,
  busy: Boolean,
  snapshot: HaSnapshot,
  onOpen: () -> Unit,
  onEnd: () -> Unit,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  var menu by remember { mutableStateOf(false) }
  val label = session.scopeLabel(title)
  OutlinedCard(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        sessionPlace(session)?.let {
          Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          sessionAgent(session),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          sessionWhat(session, title),
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          listOfNotNull(sessionLine(session), sessionAge(session.lastActivityAt, nowMillis))
            .joinToString(" · "),
          style = MaterialTheme.typography.labelMedium,
          color =
            if (session.isOpen && session.drafts.isNotEmpty()) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      session.preview
        ?.takeIf { it.cards.isNotEmpty() }
        ?.let { preview ->
          DraftThumbnail(
            "agent-list-${session.id}-${session.latestDraft?.id}",
            preview,
            snapshot,
            renderCard,
          )
        }
      Box {
        IconButton(enabled = !busy, onClick = { menu = true }) {
          Icon(Icons.Filled.MoreVert, contentDescription = "Session options for $label")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
          DropdownMenuItem(
            text = { Text(if (session.isOpen) "Discard" else "Remove from list") },
            onClick = {
              menu = false
              onEnd()
            },
          )
        }
      }
    }
  }
}

/**
 * The latest draft's changed part, drawn with the home's own cards at a third of their size: a few
 * cards of it (the list's preview carries at most eight; this draws [THUMBNAIL_CARDS]), only for
 * rows that have a draft. Not read out card by card: it is one picture.
 */
@Composable
internal fun DraftThumbnail(
  /** The cards' dashboard path in their [CardKey]s: one per draft, so each keeps its own. */
  path: String,
  preview: AgentEditSession.Preview,
  snapshot: HaSnapshot,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
  width: androidx.compose.ui.unit.Dp = THUMBNAIL_WIDTH,
  height: androidx.compose.ui.unit.Dp = THUMBNAIL_HEIGHT,
) {
  val cards =
    remember(preview) {
      preview.cards.mapNotNull { raw ->
        (raw["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.let {
          CardConfig(it, raw)
        }
      }
    }
  Box(
    Modifier.size(width, height)
      .clip(MaterialTheme.shapes.small)
      .background(MaterialTheme.colorScheme.surfaceContainer)
      .clearAndSetSemantics { contentDescription = "Preview of ${preview.title ?: "the draft"}" },
  ) {
    Column(
      Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
        .requiredWidth(width * THUMBNAIL_SCALE)
        .graphicsLayer {
          scaleX = 1 / THUMBNAIL_SCALE
          scaleY = 1 / THUMBNAIL_SCALE
          transformOrigin = TransformOrigin(0f, 0f)
        }
        .padding(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      cards.take(THUMBNAIL_CARDS).forEachIndexed { i, card ->
        visibleDashboardCard(card, snapshot)?.let {
          renderCard(CardKey(path, "view-${preview.view}", preview.section, i, it.type), it)
        }
      }
    }
  }
}

private val THUMBNAIL_WIDTH = 96.dp
private val THUMBNAIL_HEIGHT = 112.dp
private const val THUMBNAIL_SCALE = 3.5f
private const val THUMBNAIL_CARDS = 4

/**
 * A session's state in plain words, for the lists: what it is waiting for while open, else how it
 * ended.
 */
internal fun sessionLine(session: AgentEditSession): String {
  val drafts = session.drafts.size
  val latest = session.latestDraft
  val commentedSince = latest != null && session.notes.any { it.at > latest.at }
  return when {
    session.isApplied -> "Applied"
    !session.isOpen -> "Discarded"
    latest == null || commentedSince -> "Waiting for the agent"
    drafts > 1 -> "Ready for you to review · $drafts drafts"
    else -> "Ready for you to review"
  }
}

/**
 * Where a session is, under its title (which already names a section session's section): "Whole
 * dashboard", or "Just this section" and its view; a whole-dashboard draft adds the sections it
 * changed. An integration too old to say ([AgentEditSession.where] null) gets the scope alone.
 */
internal fun sessionPlace(session: AgentEditSession): String? {
  val where = session.where
  val scope = session.scope
  if (scope?.isNewDashboard == true) return "New dashboard"
  if (where == null) return if (scope?.isSection == true) "Just this section" else "Whole dashboard"
  val view = where.view?.let { " · $it view" }.orEmpty()
  if (!where.whole) {
    val titled = scope?.label ?: "Section ${(scope?.section ?: 0) + 1}"
    val name = where.sections.firstOrNull()?.takeIf { it != titled }
    return (name?.let { "$it section" } ?: "Just this section") + view
  }
  val changed = where.changed ?: where.sections.size
  if (changed == 0 || where.sections.isEmpty()) return "Whole dashboard"
  val more = (changed - where.sections.size).takeIf { it > 0 }?.let { " +$it more" }.orEmpty()
  return "Whole dashboard · changes ${where.sections.joinToString(", ")}$more$view"
}

/**
 * Which agent works on a session, for the list: an outside harness over MCP or Home Assistant's own
 * conversation agent, by name, and its model, or "unknown model" when it didn't say (a harness
 * never does over MCP). "No agent yet" before one joined; "Agent" alone from an integration too old
 * to record which.
 */
internal fun sessionAgent(session: AgentEditSession): String {
  val agent = session.agent ?: return "No agent yet"
  val client = agent.client ?: return "Agent · unknown model"
  val model = client.model ?: "unknown model"
  return when (client.kind) {
    AgentEditSession.Client.HOME_ASSISTANT ->
      "HA agent: ${client.name ?: "conversation agent"} · $model"
    else -> "Harness: ${client.name ?: "MCP client"} · $model"
  }
}

/**
 * What a session is about, in a line: its latest draft's summary, else the person's last note, else
 * what was asked when it started unless that was only the app's standard opening.
 */
internal fun sessionWhat(session: AgentEditSession, dashboardTitle: String?): String {
  session.latestDraft
    ?.summary
    ?.takeIf { it.isNotBlank() }
    ?.let {
      return it
    }
  session.notes
    .lastOrNull()
    ?.text
    ?.takeIf { it.isNotBlank() }
    ?.let {
      return it
    }
  val request = session.request.trim()
  val standard = session.scope.openingRequest(dashboardTitle)
  return if (request.isNotEmpty() && request != standard) request else "Nothing asked for yet"
}

/**
 * How long ago [atSeconds] (Home Assistant's epoch seconds) was, from [nowMillis]: "Just now", "12
 * min ago", "3 h ago", "Yesterday", "4 days ago"; null when unknown.
 */
internal fun sessionAge(atSeconds: Double, nowMillis: Long): String? {
  if (atSeconds <= 0) return null
  val seconds = (nowMillis / 1000.0 - atSeconds).coerceAtLeast(0.0).toLong()
  val minutes = seconds / 60
  val hours = minutes / 60
  val days = hours / 24
  return when {
    minutes < 1 -> "Just now"
    hours < 1 -> "$minutes min ago"
    days < 1 -> "$hours h ago"
    days < 2 -> "Yesterday"
    else -> "$days days ago"
  }
}

private val draftJson = Json {
  ignoreUnknownKeys = true
  isLenient = true
}

/** [config] as the dashboard renderer reads it, or null when it can't be drawn. */
internal fun previewDashboard(config: JsonObject?): Dashboard? = config?.let {
  runCatching { draftJson.decodeFromJsonElement(Dashboard.serializer(), it) }.getOrNull()
}

/** What an MCP client is told to do with a session, for a person who hands it over by hand. */
internal fun agentRequest(sessionId: String) =
  "Use my connected Terrazzo MCP tools. Read get_edit_session with session_id $sessionId " +
    "and get_card_guide. Follow my notes, or ask what to change. Submit a dashboard draft " +
    "with submit_draft for me to review. Do not apply it or operate devices."

/**
 * One session's preview, as the one thing that scrolls: what the draft changes leads it, then the
 * dashboard's cards. What to do with it stays in a bar below, in reach however far down the person
 * is: **Apply** and **Ask for changes**, which opens the conversation over the preview. A window
 * wide enough ([WIDE_REVIEW]) keeps the conversation beside the preview instead.
 *
 * With no draft yet the conversation is the point, so it leads the scrolling content itself.
 *
 * [fullScreen] leaves the draft alone on the screen, as the dashboard will look once applied; the
 * floating button over it toggles all of the above.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionReview(
  compactBar: (@Composable () -> Unit)?,
  session: AgentEditSession,
  /** The draft on screen, null before the first. */
  draft: AgentEditSession.Draft?,
  /** The draft alone, as the dashboard will look: no summary, bar, Comment buttons or chat. */
  fullScreen: Boolean,
  onFullScreen: (Boolean) -> Unit,
  onShowLatest: () -> Unit,
  live: AgentRelayState?,
  liveBusy: Boolean,
  onComment: (String, String?) -> Unit,
  problem: String?,
  snapshot: HaSnapshot,
  busy: Boolean,
  writeBlockedReason: String?,
  onApply: (AgentEditSession.Draft) -> Unit,
  dashboardAgent: DashboardAgent,
  onUndo: () -> Unit,
  onRender: (draftId: String, png: ByteArray) -> Unit,
  onSeen: suspend (draftId: String) -> Unit,
  renderDashboard: (@Composable (Dashboard, HaSnapshot, PaddingValues) -> Unit)?,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  // True for the frame the draft is captured for the agent: no Comment buttons in it.
  var capturing by remember { mutableStateOf(false) }
  // The conversation, open over the preview.
  var asking by remember(session.id) { mutableStateOf(false) }
  // Choosing the card the next message is about: each card shows its Comment button.
  var picking by remember(session.id) { mutableStateOf(false) }
  var target by remember(session.id) { mutableStateOf<String?>(null) }
  // Kept here, so a message half written survives closing the conversation or scrolling past it.
  val message = remember(session.id) { mutableStateOf(TextFieldValue("")) }
  // How much of the preview's top the summary covers: left out of what the agent is shown.
  val summaryBounds = remember(session.id) { SummaryBounds() }
  val building = session.scope?.isNewDashboard == true
  val canWrite = !busy && writeBlockedReason == null
  // What the message box offers after @: the cards on the preview, then the home's entities.
  val mentions =
    remember(draft?.id, session.baseline, snapshot.states.keys) {
      chatMentions(previewDashboard(draft?.config ?: session.baseline), session.scope, snapshot)
    }
  val conversation: @Composable () -> Unit = {
    AgentLivePanel(
      state = live,
      busy = liveBusy,
      onCopyInvite = {},
      onNewCode = {},
      onClaim = {},
      onSend = { text ->
        onComment(text, target)
        target = null
        asking = false
      },
      target = target,
      onClearTarget = { target = null },
      showCodes = false,
      composeBeforeJoin = true,
      compact = compactBar != null,
      mentions = mentions,
      onPin = { target = it },
      message = message,
    )
  }
  val pickCard: @Composable () -> Unit = {
    TextButton(
      onClick = {
        asking = false
        picking = true
      },
    ) {
      Text("Pick a card to comment on")
    }
  }
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= WIDE_REVIEW && compactBar == null
    val summary: @Composable () -> Unit = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        compactBar?.invoke()
        ReviewSummary(
          session = session,
          draft = draft,
          onShowLatest = onShowLatest,
          problem = problem,
          writeBlockedReason = writeBlockedReason,
          dashboardAgent = dashboardAgent,
          // The conversation shows these itself where it is on screen.
          showLastSaid = draft != null && !wide,
        )
        if (session.isOpen && draft == null && !wide && !asking) conversation()
      }
    }
    Row(Modifier.fillMaxSize()) {
      Column(Modifier.weight(1f).fillMaxHeight()) {
        // The preview: the draft once there is one, the dashboard as it is until then.
        val dashboard = previewDashboard(draft?.config ?: session.baseline)
        if (dashboard == null)
          Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            summary()
            if (draft != null)
              Text(
                "This draft can't be drawn here; ask the agent for a dashboard with a views list.",
                color = MaterialTheme.colorScheme.error,
              )
          }
        else
          Box(Modifier.weight(1f)) {
            if (draft != null && session.isOpen) ReportsDraftSeen(session.id, draft.id, onSeen)
            val focus = session.scope?.takeIf { it.isSection }
            // The host's own layout, but for what needs this screen's: a card's Comment button, and
            // a
            // window too short for a summary that doesn't scroll away.
            if (renderDashboard != null && draft != null && !picking && compactBar == null)
              Column(Modifier.fillMaxSize()) {
                if (!fullScreen)
                  Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    summary()
                  }
                Box(
                  Modifier.weight(1f).sharesRender(draft.id, session.isOpen, { 0 }, onRender) {
                    capturing = it
                  },
                ) {
                  renderDashboard(dashboard, snapshot, PaddingValues(bottom = 88.dp))
                }
              }
            else
              DashboardContent(
                dashboard,
                "agent-draft-${session.id}-${draft?.id ?: "baseline"}",
                snapshot,
                Modifier.fillMaxSize()
                  .then(
                    if (draft != null)
                      Modifier.onGloballyPositioned { summaryBounds.preview = it }
                        .sharesRender(draft.id, session.isOpen, summaryBounds::covered, onRender) {
                          capturing = it
                        }
                    else Modifier,
                  ),
                lead =
                  if (fullScreen) null
                  else {
                    {
                      DisposableEffect(summaryBounds) { onDispose { summaryBounds.summary = null } }
                      Box(
                        Modifier.fillMaxWidth().onGloballyPositioned { summaryBounds.summary = it },
                      ) {
                        summary()
                      }
                    }
                  },
                // Room to scroll the last card clear of the floating button.
                bottomPadding = if (draft != null) 88.dp else 16.dp,
              ) { key, card ->
                // A section session comments on its own cards; the rest of the dashboard is
                // context.
                val commentable =
                  session.isOpen &&
                    !capturing &&
                    !fullScreen &&
                    (picking || draft == null) &&
                    (focus == null ||
                      (key.sectionIndex == focus.section && sameView(key, focus, dashboard)))
                // The Comment buttons are this screen's, not the design's: hidden while it is
                // captured.
                if (commentable)
                  Box {
                    renderCard(key, card)
                    // Pin the next message to this card, so the agent knows which one you mean.
                    Surface(
                      color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
                      shape = MaterialTheme.shapes.small,
                      modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                    ) {
                      TextButton(
                        onClick = {
                          target = cardLabel(key, card, snapshot)
                          picking = false
                          if (!wide) asking = true
                        },
                      ) {
                        Text("Comment")
                      }
                    }
                  }
                else renderCard(key, card)
              }
            if (draft != null)
              FloatingActionButton(
                onClick = {
                  picking = false
                  onFullScreen(!fullScreen)
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
              ) {
                if (fullScreen)
                  Icon(Icons.Filled.RateReview, contentDescription = "Show review tools")
                else Icon(Icons.Filled.Fullscreen, contentDescription = "Full screen preview")
              }
          }
        if (!fullScreen && draft != null && (session.isOpen || session.isApplied))
          ReviewBar {
            when {
              session.isApplied -> {
                Text(
                  if (building) "Dashboard created" else "Applied",
                  Modifier.weight(1f),
                  style = MaterialTheme.typography.titleSmall,
                )
                OutlinedButton(enabled = canWrite, onClick = onUndo) { Text("Undo") }
              }
              picking -> {
                Text("Which card?", Modifier.weight(1f))
                TextButton(onClick = { picking = false }) { Text("Cancel") }
              }
              else -> {
                if (!wide)
                  OutlinedButton(
                    enabled = !busy,
                    onClick = { asking = true },
                    modifier = Modifier.weight(1f),
                  ) {
                    Text("Ask for changes", maxLines = 1)
                  }
                Button(
                  enabled = canWrite,
                  onClick = { onApply(draft) },
                  modifier = Modifier.weight(1f),
                ) {
                  Text(if (building) "Create it" else "Apply", maxLines = 1)
                }
              }
            }
          }
      }
      if (wide && session.isOpen && !fullScreen)
        Column(
          Modifier.width(360.dp)
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        ) {
          conversation()
          if (draft != null) pickCard()
        }
    }
    if (asking && session.isOpen && !fullScreen)
      ModalBottomSheet(
        onDismissRequest = { asking = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      ) {
        // From its end: the message box, below what was said.
        Column(
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState(Int.MAX_VALUE))
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp),
        ) {
          conversation()
          pickCard()
        }
      }
  }
}

/** From this width the conversation has its own column beside the preview. */
private val WIDE_REVIEW = 840.dp

/** The bar below the preview: what can be done with the draft on screen. */
@Composable
private fun ReviewBar(content: @Composable RowScope.() -> Unit) {
  Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      content = content,
    )
  }
}

/** What leads the preview: what the draft changes, and only what the person has to know with it. */
@Composable
private fun ReviewSummary(
  session: AgentEditSession,
  draft: AgentEditSession.Draft?,
  onShowLatest: () -> Unit,
  problem: String?,
  writeBlockedReason: String?,
  dashboardAgent: DashboardAgent,
  showLastSaid: Boolean,
) {
  val building = session.scope?.isNewDashboard == true
  val quiet = MaterialTheme.colorScheme.onSurfaceVariant
  Text(
    when {
      session.isApplied && building -> "The dashboard is created. Undo deletes it."
      session.isApplied -> "Your dashboard uses it. Undo puts it back."
      !session.isOpen -> "This session was ${session.status}."
      draft == null && building ->
        "A new dashboard: tell ${dashboardAgent.name ?: "the agent"} what it should show."
      draft == null && dashboardAgent.enabled ->
        "The dashboard as it is: comment on a card, or tell ${dashboardAgent.displayName} " +
          "what to change: its layout, a card, or a new section."
      draft == null -> "The dashboard as it is: comment on a card, or tell the agent below."
      else -> draft.summary.ifBlank { "Draft from the agent" }
    },
    style = MaterialTheme.typography.bodyMedium,
    color = quiet,
    maxLines = 6,
    overflow = TextOverflow.Ellipsis,
  )
  if (session.isOpen && draft != null && draft.id != session.latestDraft?.id)
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        "An older draft: ${session.drafts.indexOf(draft) + 1} of ${session.drafts.size}",
        Modifier.weight(1f),
        style = MaterialTheme.typography.bodySmall,
      )
      TextButton(onClick = onShowLatest) { Text("Show the latest") }
    }
  if (showLastSaid && session.isOpen)
    lastSaidSince(session)?.let {
      Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 4)
    }
  problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
  session.assistantError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
  writeBlockedReason?.let {
    Text(
      "$it Drafts can be reviewed but not applied.",
      style = MaterialTheme.typography.bodySmall,
      color = quiet,
    )
  }
}

/** The newest thing said since the latest draft, with who said it; null when nothing was. */
internal fun lastSaidSince(session: AgentEditSession): String? {
  val since = session.latestDraft?.at ?: return null
  val note = session.notes.lastOrNull { it.at > since }
  val message = session.messages.lastOrNull { it.at > since }
  return when {
    message != null && (note == null || message.seq > note.seq) -> "Your agent: ${message.text}"
    note != null -> "You asked: ${note.text}"
    else -> null
  }
}

/**
 * Where the summary and the preview it leads are laid out, to tell how far one covers the other.
 */
private class SummaryBounds {
  var preview: LayoutCoordinates? = null
  var summary: LayoutCoordinates? = null

  /** Pixels of the preview's top taken by the summary: 0 once it has scrolled away. */
  fun covered(): Int {
    val over = preview?.takeIf { it.isAttached } ?: return 0
    val part = summary?.takeIf { it.isAttached } ?: return 0
    return over.localBoundingBoxOf(part, clipBounds = false).bottom.toInt().coerceAtLeast(0)
  }
}

/**
 * What a session's screen offers besides its bar: its earlier drafts, adjusting one by hand,
 * handing the session to another agent, and ending it.
 */
@Composable
private fun SessionMenu(
  session: AgentEditSession,
  draft: AgentEditSession.Draft?,
  busy: Boolean,
  onShowDraft: (String) -> Unit,
  onEditDraft: ((draft: JsonObject, baseline: JsonObject?) -> Unit)?,
  onDiscard: () -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  var ending by remember { mutableStateOf(false) }
  @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
  Box {
    IconButton(enabled = !busy, onClick = { open = true }) {
      Icon(Icons.Filled.MoreVert, contentDescription = "More for this draft")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      @Composable
      fun item(label: String, onClick: () -> Unit) =
        DropdownMenuItem(
          text = { Text(label) },
          onClick = {
            open = false
            onClick()
          },
        )
      if (session.drafts.size > 1)
        session.drafts.forEachIndexed { i, d ->
          if (d.id != draft?.id) item("Show draft ${i + 1}") { onShowDraft(d.id) }
        }
      val config = draft?.config
      if (onEditDraft != null && config != null)
        item("Adjust by hand") { onEditDraft(config, session.baseline) }
      item("Copy request for an MCP agent") {
        clipboard.setText(AnnotatedString(agentRequest(session.id)))
      }
      item(if (draft == null) "Stop" else "Discard") {
        // Nothing drafted yet is nothing to lose.
        if (draft == null) onDiscard() else ending = true
      }
    }
  }
  if (ending)
    DiscardDraftDialog(
      onDismiss = { ending = false },
      onDiscard = {
        ending = false
        onDiscard()
      },
    )
}

/** Asked before a draft is discarded: it can't be brought back. */
@Composable
internal fun DiscardDraftDialog(onDismiss: () -> Unit, onDiscard: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Discard this draft?") },
    text = { Text("Your dashboard stays as it is. The draft can't be brought back.") },
    confirmButton = { TextButton(onClick = onDiscard) { Text("Discard") } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Keep it") } },
  )
}

/**
 * Whether [key] is in [focus]'s view of [dashboard]: a card's view path is its view's own path, or
 * `view-<index>` for a view without one.
 */
internal fun sameView(key: CardKey, focus: EditScope, dashboard: Dashboard): Boolean {
  val path = key.viewPath ?: return focus.view == 0
  val index =
    dashboard.views.indices.firstOrNull { i ->
      (dashboard.views[i].path?.takeIf { it.isNotEmpty() } ?: "view-$i") == path
    }
  return index == focus.view
}

/**
 * Whose presence and conversation the panel shows: the relay's, unless an agent joined through Home
 * Assistant instead (its prompt, copied on a device without the relay's agent token) while none has
 * joined through the relay, so that agent's replies are seen.
 */
internal fun shownLive(relayed: AgentRelayState?, direct: AgentRelayState?): AgentRelayState? =
  when {
    relayed == null -> direct
    direct != null && !relayed.agent.joined -> direct
    else -> relayed
  }

/**
 * The live panel's state before anyone joined a session not relayed by this device: the person's
 * notes so far, and whether an agent signed in to Home Assistant is listening for it.
 */
internal fun pendingLive(session: AgentEditSession, agentListening: Boolean) =
  AgentRelayState(
    version = session.chatMessages().lastOrNull()?.seq ?: 0,
    kind = "dashboard",
    title = session.request,
    revision = session.drafts.size.toLong(),
    messages = session.chatMessages(),
    linked = agentListening,
  )

/**
 * The session's conversation and the agent's steps as the live panel shows them, in the order they
 * happened (they share one sequence).
 */
internal fun AgentEditSession.chatMessages(): List<AgentRelayMessage> =
  (conversation.map {
      AgentRelayMessage(
        it.seq,
        if (it.fromAgent) "agent" else "person",
        if (it.fromAgent) "message" else "comment",
        it.text,
        it.target,
      )
    } +
      steps.map {
        AgentRelayMessage(
          it.seq,
          "agent",
          AgentRelayMessage.TOOL,
          it.output,
          tool = it.tool,
          arguments = it.arguments,
          ok = it.ok,
        )
      })
    .sortedBy { it.seq }

/**
 * What the message box offers after @: each card of [dashboard] (only [scope]'s section's, for a
 * section session), pinned by the label its Comment button gives it, then [snapshot]'s entities,
 * named as Home Assistant names them and sent with their entity id.
 */
internal fun chatMentions(
  dashboard: Dashboard?,
  scope: EditScope?,
  snapshot: HaSnapshot,
): List<ChatMention> {
  val focus = scope?.takeIf { it.isSection }
  val cards = buildList {
    dashboard?.views?.forEachIndexed { v, view ->
      val viewPath = view.path?.takeIf { it.isNotEmpty() } ?: "view-$v"
      view.sections.forEachIndexed { s, section ->
        if (focus != null && (focus.view != v || focus.section != s)) return@forEachIndexed
        section.cards.forEachIndexed { c, card ->
          if (card.type != "heading") add(CardKey(null, viewPath, s, c, card.type) to card)
        }
      }
      if (focus == null)
        view.cards.forEachIndexed { c, card ->
          add(CardKey(null, viewPath, null, c, card.type) to card)
        }
    }
  }
  val cardMentions = cards.map { (key, card) ->
    val label = cardLabel(key, card, snapshot)
    ChatMention(
      display = label.substringBefore(" ("),
      subtitle = label.substringAfter(" (", "").removeSuffix(")").ifBlank { null },
      category = "Card",
      pin = label,
    )
  }
  val entityMentions =
    snapshot.states.values
      .map { state ->
        val name =
          (state.attributes["friendly_name"] as? kotlinx.serialization.json.JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() } ?: state.entityId
        ChatMention(
          display = name,
          subtitle = state.entityId,
          category = "Entity",
          expandTo = "@$name (${state.entityId})",
        )
      }
      .sortedBy { it.display.lowercase() }
  return cardMentions + entityMentions
}

/**
 * How a message names a card, for the person and the agent: its title, else its entity's name as
 * Home Assistant shows it ([snapshot]), else the entity id; and where it sits.
 */
internal fun cardLabel(key: CardKey, card: CardConfig, snapshot: HaSnapshot? = null): String {
  fun field(name: String) =
    (card.raw[name] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
  val entity = field("entity")
  val friendly =
    entity
      ?.let { snapshot?.states?.get(it)?.attributes?.get("friendly_name") }
      ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
      ?.takeIf { it.isString }
      ?.content
      ?.takeIf { it.isNotBlank() }
  val name = field("title") ?: field("name") ?: field("heading") ?: friendly ?: entity ?: card.type
  val where = buildString {
    // A view without a path of its own gets a made-up one ("view-0"): name it by position.
    key.viewPath?.let { path ->
      val position = Regex("view-(\\d+)").matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()
      append(if (position != null) "view ${position + 1}, " else "view $path, ")
    }
    key.sectionIndex?.let { append("section ${it + 1}, ") }
    append("card ${key.cardIndex + 1}")
  }
  return "$name ($where)"
}

/**
 * The live panel's state for a session whose agent is signed in to Home Assistant directly: null
 * until the agent has been active, so the prompt to hand it shows until then. Presence counts as
 * connected for a minute and a half after the agent's last call, by Home Assistant's clock.
 */
internal fun directLive(
  session: AgentEditSession,
  sinceReply: Double = 0.0,
  /** How the agent is named: the dashboard agent's name, else just "Agent". */
  name: String = "Agent",
): AgentRelayState? {
  val agent = session.agent ?: return null
  val idle = session.agentIdleSeconds?.let { it + sinceReply }
  return AgentRelayState(
    version = session.chatMessages().lastOrNull()?.seq ?: 0,
    kind = "dashboard",
    title = session.request,
    revision = session.drafts.size.toLong(),
    agent =
      AgentPresence(
        joined = true,
        connected = idle != null && idle < 90,
        name = name,
        status = agent.status,
        lastSeenSecondsAgo = idle?.toLong(),
      ),
    messages = session.chatMessages(),
    decision = if (session.isApplied) "accepted" else null,
  )
}

/**
 * Tells Home Assistant ([report]) once [draftId]'s preview has stayed on screen a moment
 * ([DRAFT_SEEN_AFTER_MS]): the person's agent may apply only a draft they were shown
 * (`apply_draft`). Best effort, quietly: an older integration doesn't know the command.
 */
@Composable
internal fun ReportsDraftSeen(
  sessionId: String,
  draftId: String,
  report: suspend (draftId: String) -> Unit,
) {
  val latest by androidx.compose.runtime.rememberUpdatedState(report)
  LaunchedEffect(sessionId, draftId) {
    delay(DRAFT_SEEN_AFTER_MS)
    try {
      latest(draftId)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {}
  }
}

/** How long a draft's preview is on screen before it counts as seen: not one flashing past. */
internal const val DRAFT_SEEN_AFTER_MS = 1_000L

/**
 * Records what this draws and, a moment after a draft appears (its cards and pictures loaded),
 * hands it to [onRender] as a PNG at most [MAX_RENDER_WIDTH] wide: what the agent sees when it asks
 * how its draft looks.
 */
@Composable
private fun Modifier.sharesRender(
  draftId: String,
  enabled: Boolean,
  /** How many pixels at the top aren't the draft (this screen's summary): left out. */
  coveredTop: () -> Int,
  onRender: (String, ByteArray) -> Unit,
  onCapturing: (Boolean) -> Unit,
): Modifier {
  val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
  val latest by androidx.compose.runtime.rememberUpdatedState(onRender)
  LaunchedEffect(draftId, enabled) {
    if (!enabled) return@LaunchedEffect
    delay(2_000)
    // Draw one frame without this screen's own chrome, capture it, then put the chrome back.
    onCapturing(true)
    val drawn =
      try {
        androidx.compose.runtime.withFrameNanos {}
        androidx.compose.runtime.withFrameNanos {}
        runCatching { layer.toImageBitmap() }.getOrNull()
      } finally {
        onCapturing(false)
      } ?: return@LaunchedEffect
    val shown = drawn.belowTop(coveredTop())
    if (shown.width == 0 || shown.height == 0) return@LaunchedEffect
    // Best effort: a render that can't be made is simply not shared.
    runCatching {
      shown.drawable().scaledTo(MAX_RENDER_WIDTH, MAX_RENDER_HEIGHT).encodePng()?.takeIf {
        it.size <= MAX_RENDER_BYTES
      }
    }
      .getOrNull()
      ?.let { latest(draftId, it) }
  }
  return drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
  }
}

private const val MAX_RENDER_WIDTH = 1080
/** No image this project shares is over 1800px in either dimension. */
private const val MAX_RENDER_HEIGHT = 1800
private const val MAX_RENDER_BYTES = 1_400_000

/** This image without its top [pixels]; whole when that would leave almost nothing. */
internal fun androidx.compose.ui.graphics.ImageBitmap.belowTop(
  pixels: Int,
): androidx.compose.ui.graphics.ImageBitmap {
  if (pixels <= 0 || pixels > height * 3 / 4) return this
  val source = drawable()
  val rest = androidx.compose.ui.unit.IntSize(width, height - pixels)
  val target = androidx.compose.ui.graphics.ImageBitmap(rest.width, rest.height)
  androidx.compose.ui.graphics
    .Canvas(target)
    .drawImageRect(
      source,
      srcOffset = androidx.compose.ui.unit.IntOffset(0, pixels),
      srcSize = rest,
      dstSize = rest,
      paint = androidx.compose.ui.graphics.Paint(),
    )
  return target
}

/** This image no wider than [maxWidth] and no taller than [maxHeight], keeping its aspect ratio. */
internal fun androidx.compose.ui.graphics.ImageBitmap.scaledTo(
  maxWidth: Int,
  maxHeight: Int = Int.MAX_VALUE,
): androidx.compose.ui.graphics.ImageBitmap {
  if (width <= maxWidth && height <= maxHeight) return this
  val scale = minOf(maxWidth.toDouble() / width, maxHeight.toDouble() / height)
  val newWidth = (width * scale).toInt().coerceIn(1, maxWidth)
  val newHeight = (height * scale).toInt().coerceIn(1, maxHeight)
  val target = androidx.compose.ui.graphics.ImageBitmap(newWidth, newHeight)
  androidx.compose.ui.graphics
    .Canvas(target)
    .drawImageRect(
      this,
      dstSize = androidx.compose.ui.unit.IntSize(newWidth, newHeight),
      paint =
        androidx.compose.ui.graphics.Paint().apply {
          filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium
        },
    )
  return target
}

/** How long after an agent's last `await_request` it still counts as listening. */
private const val LISTENING_SECONDS = 90

private fun nowMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
