package ee.schimke.terrazzo

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import ee.schimke.ha.client.a2ui.A2uiSurface
import ee.schimke.ha.client.customcards.isCustomCardDesignId
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.StarterDashboard
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.auth.designTokenLogin
import ee.schimke.terrazzo.auth.rememberDesignSignIn
import ee.schimke.terrazzo.auth.rememberLoginController
import ee.schimke.terrazzo.capture.SessionCaptures
import ee.schimke.terrazzo.core.logs.LogConnectionStatus
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.ReconnectBackoff
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.keepPublicUrl
import ee.schimke.terrazzo.core.session.refusalWhileLocked
import ee.schimke.terrazzo.core.session.terrazzo
import ee.schimke.terrazzo.dashboard.CardActionsSheet
import ee.schimke.terrazzo.dashboard.CardDesignSync
import ee.schimke.terrazzo.dashboard.CardHistoryScreen
import ee.schimke.terrazzo.dashboard.CardStyleSheet
import ee.schimke.terrazzo.dashboard.DashboardEditorScreen
import ee.schimke.terrazzo.dashboard.DashboardListState
import ee.schimke.terrazzo.dashboard.DashboardScreen
import ee.schimke.terrazzo.dashboard.DashboardSelectionScreen
import ee.schimke.terrazzo.dashboard.DashboardSwitcher
import ee.schimke.terrazzo.dashboard.DashboardViewScreen
import ee.schimke.terrazzo.dashboard.DraftLinkRequests
import ee.schimke.terrazzo.dashboard.LocalCustomCards
import ee.schimke.terrazzo.dashboard.ProvideCustomCards
import ee.schimke.terrazzo.dashboard.SkinInstallWorker
import ee.schimke.terrazzo.dashboard.Skins
import ee.schimke.terrazzo.dashboard.StarterDashboardList
import ee.schimke.terrazzo.dashboard.StarterDashboardPreview
import ee.schimke.terrazzo.dashboard.StarterDashboardsState
import ee.schimke.terrazzo.dashboard.StudioCardPreview
import ee.schimke.terrazzo.dashboard.TopBarOverflowMenu
import ee.schimke.terrazzo.dashboard.preferredDashboardPath
import ee.schimke.terrazzo.dashboard.rememberDashboardBackStack
import ee.schimke.terrazzo.dashboard.rememberDashboardListState
import ee.schimke.terrazzo.dashboard.rememberSelectedDashboardListState
import ee.schimke.terrazzo.dashboard.rememberStarterDashboards
import ee.schimke.terrazzo.dashboard.rememberStudioDesignKey
import ee.schimke.terrazzo.discovery.DiscoveryScreen
import ee.schimke.terrazzo.discovery.displayHost
import ee.schimke.terrazzo.shared.AppScreen
import ee.schimke.terrazzo.shared.CardSelectionException
import ee.schimke.terrazzo.shared.CardStudioDefaults
import ee.schimke.terrazzo.shared.CardStudioScreen
import ee.schimke.terrazzo.shared.HomeDesignServer
import ee.schimke.terrazzo.shared.TerrazzoNavigation
import ee.schimke.terrazzo.shared.rememberAgentConnected
import ee.schimke.terrazzo.video.ProvideLiveVideos
import ee.schimke.terrazzo.wearsync.wearInstallPrompts
import ee.schimke.terrazzo.widget.WidgetActionRunner
import ee.schimke.terrazzo.widget.WidgetInstallSheet
import ee.schimke.terrazzo.widget.WidgetOpenRequests
import ee.schimke.terrazzo.widget.WidgetRefreshScheduler
import ee.schimke.terrazzo.widget.WidgetsScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.openid.appauth.AuthorizationException

/**
 * Root composable. Two phases:
 * 1. **Unauthenticated**: discovery + login flow (one screen, no chrome). Completing login — or
 *    enabling demo mode — promotes to phase 2.
 * 2. **Authenticated**: a dashboard-first shell. The dashboard fills the screen; a small
 *    `TopAppBar` carries a [DashboardSwitcher] (current dashboard name + chevron + 1-tap-switch
 *    dropdown) and an overflow menu hosting Settings / Manage widgets / Sign out. No more
 *    `NavigationSuiteScaffold` — there's nothing to navigate to other than dashboards, and Settings
 *    / widgets are rare visits hidden behind one tap of the overflow.
 *
 * Demo mode swaps the live [HaSession] for a deterministic fake. Only test builds can enter it
 * (`MainActivity.EXTRA_TEST_DEMO_MODE`): screenshots and benchmarks need no Home Assistant.
 */
@Composable
fun TerrazzoApp(sessionHolder: SessionHolder, initialDashboard: String? = null) {
  // The session is hoisted into [SessionHolder] (a ViewModel) so it
  // survives rotation. MainActivity seeds it with a cache-only session
  // for the last-known instance, so the first frame paints from disk,
  // and runs the cold-start resume there. A new sign-in replaces it here.
  var session by sessionHolder::session
  var lastError by remember { mutableStateOf<Throwable?>(null) }

  val graph = LocalTerrazzoGraph.current
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val widgetScheduler = remember(context) { WidgetRefreshScheduler(context.applicationContext) }
  val wearSync = graph.wearSyncManager
  val imageStack = LocalHaImageStack.current

  // Sign out of [signedOut]'s instance: wipe its cached dashboards / snapshots and refresh-token
  // vault entry so the next user on this device can't read the previous account's data, and so
  // cold start goes back to discovery. [reason] is shown on the sign-in screen.
  // What this device keeps for [baseUrl]'s account: its dashboard choices, cached dashboards and
  // snapshots, pictures, refresh token and remote URL. With no instance, just the dashboard
  // choices.
  suspend fun forgetInstance(baseUrl: String?) {
    graph.preferencesStore.clearLastViewedDashboard()
    graph.preferencesStore.clearSelectedDashboardUrls()
    if (baseUrl == null) return
    graph.offlineCache.clearInstance(baseUrl)
    // Its pictures too: camera frames and people outlive the dashboards otherwise.
    runCatching { imageStack?.clearCaches() }
    runCatching { graph.tokenVault.clear(baseUrl) }
    graph.remoteUrlStore.clear(baseUrl)
  }

  fun signOut(signedOut: HaSession?, reason: Throwable? = null) {
    // Delete the account's dashboards, values and pins from the watch too.
    wearSync.clearWatchData()
    // The home chat reads the same sign-in, so it goes with it, bubble and all, and connects
    // again only once that sign-in is deleted.
    graph.homeChats.clear()
    scope.launch {
      try {
        graph.preferencesStore.setDemoMode(false)
        // While the session can still reach Home Assistant: the watches' own tokens.
        if (signedOut != null && signedOut !is DemoHaSession) {
          runCatching { wearSync.revokeWatchAccess(signedOut) }
        }
        forgetInstance(signedOut?.baseUrl)
        signedOut?.close()
      } finally {
        graph.homeChats.signedOut()
        // A car showing this home lets go of it now, not at its next look.
        graph.carHome.signInChanged()
      }
    }
    widgetScheduler.cancelDemo()
    if (session === signedOut) session = null
    lastError = reason
  }

  // A live session whose refresh token HA refuses mid-flight (revoked, user deactivated) can't
  // reconnect; sign out so the user can sign in again instead of retrying forever.
  LaunchedEffect(session) {
    val s = session ?: return@LaunchedEffect
    s.needsReauth.first { it }
    signOut(s, SignedOutException())
  }

  // The demo earlier versions offered is gone, and [PreferencesStore] has turned it off: the watch
  // forgets its made-up dashboards too.
  LaunchedEffect(Unit) {
    if (graph.preferencesStore.takeLeftDemo()) {
      wearSync.clearWatchData()
      widgetScheduler.cancelDemo()
    }
  }

  // Mirror the active session to the wear data layer so the watch
  // can render dashboards / live values from whatever's current.
  LaunchedEffect(session) { wearSync.setSession(session) }

  // Widget taps send their calls on this session while it is connected, instead of opening one.
  LaunchedEffect(session) { ee.schimke.terrazzo.widget.WidgetActionRunner.setAppSession(session) }

  // Home Assistant's notify.mobile_app_<device> messages arrive on this session's socket; post them
  // once the user allows notifications.
  val appContext = LocalContext.current.applicationContext
  LaunchedEffect(session) {
    val s = session ?: return@LaunchedEffect
    ee.schimke.terrazzo.notify.HaPushReceiver.run(appContext, graph, s)
  }

  // While Settings → Assistants offers this phone, Home Assistant's agents reach it on this
  // session.
  LaunchedEffect(session) {
    val s = session ?: return@LaunchedEffect
    ee.schimke.terrazzo.assistant.PhoneTools.serve(appContext, s)
  }

  // The routine refresh runs while there is a widget, on the launcher or a watch, to refresh.
  LaunchedEffect(Unit) {
    kotlinx.coroutines.flow
      .combine(graph.widgetStore.installed, graph.wearSyncManager.watchWidgets) { home, watch ->
        home.isNotEmpty() to watch.isNotEmpty()
      }
      .distinctUntilChanged()
      .collect { ee.schimke.terrazzo.widget.WidgetRoutineRefreshWorker.sync(appContext) }
  }

  // The launcher and watch widgets follow this session's states, holding the Terrazzo
  // integration's lease once registered so it sends no state wakes meanwhile.
  LaunchedEffect(session) {
    val s = session ?: return@LaunchedEffect
    ee.schimke.terrazzo.widget.LiveWidgetUpdates.follow(appContext, s)
  }

  // Each time a live session connects, ask HA for its public address and keep it, so the OkHttp
  // interceptor can use it when the home network is out of reach. A demo / offline session returns
  // null from [fetchInstanceConfig], so this no-ops there.
  LaunchedEffect(session) {
    val s = session ?: return@LaunchedEffect
    keepPublicUrl(s, graph.remoteUrlStore)
  }

  // Plumb session credentials into the process-wide image stack so
  // the singleton OkHttp client adds `Authorization: Bearer …` to
  // same-host fetches without rebuilding the loader. Demo / null
  // sessions clear the bearer (`accessToken=null`) — the
  // interceptor then passes requests through unmodified.
  // A live session re-mints its access token as connects need one, so re-read it on each
  // connection change rather than keeping the bearer it started with.
  LaunchedEffect(imageStack, session) {
    val s = session
    if (s == null) {
      imageStack?.setAuth(null, null)
      return@LaunchedEffect
    }
    s.connectionStatus.collect { imageStack?.setAuth(s.baseUrl, s.accessToken) }
  }

  // A sign-in ends the pending re-auth (MainActivity's resume found the restored instance but no
  // token). Signing in to that instance keeps everything restored for it. Signing in somewhere
  // else forgets it as a sign-out would (its dashboard choices would otherwise
  // hide the new instance's dashboards), so a home the user moved away from isn't left behind.
  fun signedIn(baseUrl: String) {
    val restored = sessionHolder.reauthBaseUrl ?: return
    sessionHolder.reauthBaseUrl = null
    if (restored == baseUrl) return
    wearSync.clearWatchData()
    scope.launch { forgetInstance(restored) }
  }

  val login =
    rememberLoginController(
      onReady = { baseUrl, accessToken ->
        signedIn(baseUrl)
        session = graph.sessionFactory.create(baseUrl, accessToken)
      },
      onError = { lastError = it },
    )
  val connectionPolicy = graph.lanConnectionPolicy
  var connecting by remember { mutableStateOf<Job?>(null) }

  when (val s = session) {
    null ->
      UnauthenticatedScreen(
        onInstancePicked = { baseUrl ->
          when (val verdict = connectionPolicy.check(baseUrl)) {
            LanConnectionPolicy.Verdict.Allow -> {
              lastError = null
              connecting?.cancel()
              // Looked at first: a browser opened on a wrong address shows its own error page, with
              // no way back to this one but Close.
              connecting = scope.launch {
                try {
                  graph.authService.checkHome(baseUrl)
                  login.start(baseUrl)
                } catch (e: CancellationException) {
                  throw e
                } catch (e: Exception) {
                  lastError = e
                } finally {
                  // Cancelled for another address, this ends after that one's check took its place.
                  if (connecting == currentCoroutineContext()[Job]) connecting = null
                }
              }
            }
            is LanConnectionPolicy.Verdict.Deny -> lastError = IllegalStateException(verdict.reason)
          }
        },
        reauthBaseUrl = sessionHolder.reauthBaseUrl,
        connecting = connecting != null,
        error = lastError,
      )
    else ->
      ProvideLiveVideos(s) {
        AuthenticatedShell(
          session = s,
          initialDashboard = initialDashboard,
          onSignOut = { signOut(session) },
        )
      }
  }
}

@Composable
private fun UnauthenticatedScreen(
  onInstancePicked: (String) -> Unit,
  reauthBaseUrl: String?,
  connecting: Boolean,
  error: Throwable?,
) {
  DiscoveryScreen(
    onInstancePicked = onInstancePicked,
    reauthBaseUrl = reauthBaseUrl,
    connecting = connecting,
    problem = error?.let(::signInProblem),
  )
}

@Composable
private fun AuthenticatedShell(
  session: HaSession,
  initialDashboard: String?,
  onSignOut: () -> Unit,
) {
  val context = LocalContext.current
  val graph = LocalTerrazzoGraph.current
  val scope = rememberCoroutineScope()

  val backStack =
    rememberSaveable(
      saver =
        androidx.compose.runtime.saveable.listSaver(
          save = { list -> list.map { it.name } },
          restore = { names ->
            androidx.compose.runtime.mutableStateListOf<AppScreen>().apply {
              addAll(names.mapNotNull { runCatching { AppScreen.valueOf(it) }.getOrNull() })
              if (isEmpty()) add(AppScreen.Dashboards)
            }
          },
        ),
    ) {
      androidx.compose.runtime.mutableStateListOf(AppScreen.Dashboards)
    }
  val navigateTo: (AppScreen) -> Unit = { target ->
    if (backStack.lastOrNull() != target) backStack.add(target)
  }
  val navigateBack: () -> Unit = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }

  // A widget's more-info or navigate tap opens on the dashboard, whichever screen was showing.
  // So does an agent's link to a draft.
  val widgetOpen by WidgetOpenRequests.requests.collectAsStateWithLifecycle()
  val linkedDraft by DraftLinkRequests.requests.collectAsStateWithLifecycle()
  LaunchedEffect(widgetOpen, linkedDraft) {
    if (
      (widgetOpen != null || linkedDraft != null) &&
        backStack.lastOrNull() != AppScreen.ChooseDashboards
    ) {
      while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
  }

  // Snapshot of the persisted selection at the moment the user
  // entered the ChooseDashboards screen. Captured here (rather than
  // observed via `collectAsState` inside the screen) because
  // DataStore reads are async: a Flow-based read would start as
  // `null`, the screen would default to "all checked", and the
  // saved subset would silently clobber the user's existing choice
  // when the real value arrived after composition.
  var selectionInitial by remember { mutableStateOf<Set<String>?>(null) }
  var selectionInitialResolved by remember { mutableStateOf(false) }

  // Demo mode has a curated dashboard set: nothing to choose.
  val manageDashboards: (() -> Unit)? =
    if (session is DemoHaSession) null
    else {
      {
        selectionInitialResolved = false
        scope.launch {
          selectionInitial = graph.preferencesStore.selectedDashboardUrlsNow()
          selectionInitialResolved = true
        }
        navigateTo(AppScreen.ChooseDashboards)
      }
    }

  TerrazzoNavigation(backStack, onBack = navigateBack) { destination ->
    when (destination) {
      AppScreen.Dashboards ->
        ProvideCustomCards(session) {
          DashboardsRoot(
            session = session,
            initialDashboard = initialDashboard,
            onOpenSettings = { navigateTo(AppScreen.Settings) },
            onOpenWidgets = { navigateTo(AppScreen.Widgets) },
            onOpenRoom = { navigateTo(AppScreen.Room) },
            onSignOut = onSignOut,
          )
        }
      AppScreen.Settings -> {
        val wallPanels by
          produceState<ee.schimke.ha.client.WallPanels?>(null, session) {
            value = session.terrazzo?.wallPanels()
          }
        val wearReady by graph.wearSyncManager.wearableAvailable.collectAsStateWithLifecycle()
        SettingsScreen(
          session = session,
          onBack = navigateBack,
          onManageDashboards = manageDashboards,
          onWallPanels = wallPanels?.let { { navigateTo(AppScreen.WallPanels) } },
          onOpenLogs = { navigateTo(AppScreen.Logs) },
          onOpenSyncDiagnostics =
            if (wearReady) {
              { navigateTo(AppScreen.SyncDiagnostics) }
            } else null,
        )
      }
      AppScreen.WallPanels -> {
        val wallPanels by
          produceState<ee.schimke.ha.client.WallPanels?>(null, session) {
            value = session.terrazzo?.wallPanels()
          }
        ee.schimke.terrazzo.shared.WallPanelsScreen(wallPanels, onBack = navigateBack)
      }
      AppScreen.Widgets -> WidgetsScreen(onBack = navigateBack)
      AppScreen.SyncDiagnostics -> {
        val streaming by graph.wearSyncManager.streamActive.collectAsStateWithLifecycle()
        ee.schimke.terrazzo.wearsync.SyncDiagnosticsScreen(
          statsStore = graph.syncStatsStore,
          streamActive = streaming,
          onBack = navigateBack,
        )
      }
      AppScreen.Logs -> ee.schimke.terrazzo.logs.LogsScreen(onBack = navigateBack)
      AppScreen.Room -> {
        // The same lock the dashboard's top bar and Settings set: locked shows, doesn't send.
        val permanentWrite by
          graph.preferencesStore.permanentWriteMode.collectAsStateWithLifecycle(
            initialValue = false,
          )
        val sessionWrite by graph.sessionWriteMode.writeMode.collectAsStateWithLifecycle()
        ee.schimke.terrazzo.room.RoomScreen(
          session = session,
          readOnly = !(sessionWrite ?: permanentWrite),
          onBack = navigateBack,
        )
      }
      AppScreen.ChooseDashboards -> {
        val rawList by rememberDashboardListState(session)
        // Render the screen only once we have a snapshot of the
        // persisted selection in hand. Without the gate, the
        // settings re-edit path would briefly mount with
        // `initialSelection = null` (defaulting to "all checked")
        // and the user's saved subset would only arrive after the
        // screen's internal `selected` state was already seeded.
        if (!selectionInitialResolved) {
          DashboardSelectionScreen(
            state = DashboardListState.Loading,
            initialSelection = null,
            onConfirm = {},
            onBack = navigateBack,
            title = "Manage dashboards",
          )
        } else {
          DashboardSelectionScreen(
            state = rawList,
            initialSelection = selectionInitial,
            onConfirm = { urls ->
              scope.launch { graph.preferencesStore.setSelectedDashboardUrls(urls) }
              navigateBack()
            },
            onBack = navigateBack,
            title = "Manage dashboards",
          )
        }
      }
    }
  }
}

/**
 * The dashboard-first shell. Loads the dashboards list once for the session and renders
 * [DashboardTopBar] with the [DashboardSwitcher] + [TopBarOverflowMenu].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardsRoot(
  session: HaSession,
  initialDashboard: String?,
  onOpenSettings: () -> Unit,
  onOpenWidgets: () -> Unit,
  onOpenRoom: () -> Unit,
  onSignOut: () -> Unit,
) {
  val graph = LocalTerrazzoGraph.current
  val scope = rememberCoroutineScope()
  // Bumped once a dashboard the dashboard agent built is created, to list it.
  var dashboardListRefresh by remember { mutableIntStateOf(0) }
  val dashboards by rememberSelectedDashboardListState(session, dashboardListRefresh)
  val context = LocalContext.current
  // Home Assistant's internet address, for Continue in Claude's connector hint.
  val externalUrl by
    remember(session.baseUrl) { graph.remoteUrlStore.externalUrl(session.baseUrl) }
      .collectAsStateWithLifecycle(initialValue = null)
  val readyDashboards = (dashboards as? DashboardListState.Ready)?.dashboards.orEmpty()
  var opened by rememberSaveable {
    mutableStateOf(preferredDashboardPath(readyDashboards, initialDashboard))
  }
  // The view a card's navigation asked for in the opened dashboard; the switcher clears
  // it.
  var openedView by rememberSaveable { mutableStateOf<String?>(null) }
  // Two-layer write-mode state:
  //   - `permanentWriteMode` is the persisted opt-in (Settings).
  //   - `sessionWriteMode` is a process-scoped override the chip writes
  //     to. Null means "no override yet" — fall back to the permanent
  //     setting, which on a fresh cold start is the read-only default.
  val permanentWrite by
    graph.preferencesStore.permanentWriteMode.collectAsStateWithLifecycle(initialValue = false)
  val sessionWrite by graph.sessionWriteMode.writeMode.collectAsStateWithLifecycle()
  val writeMode = sessionWrite ?: permanentWrite
  val readOnly = !writeMode
  var installPending by remember { mutableStateOf<Pair<CardConfig, HaSnapshot>?>(null) }
  // The screens open over the dashboard: a card's history or Card Studio, the dashboard editor, the
  // agent's sessions and drafts. Everything here above them carries on while one is open.
  val screens = rememberDashboardBackStack()
  // The states the card on its history or Card Studio screen was pressed against, so its preview
  // matches the dashboard frame. Too big to save: a recreated Activity reads the latest instead.
  var pressedSnapshot by remember { mutableStateOf<HaSnapshot?>(null) }
  // Long-press first offers the card's actions (CardActionsSheet): home screen, watch, style,
  // history, Card Studio. Each target below is one of those, opened from the sheet.
  var actionsTarget by remember { mutableStateOf<Pair<CardConfig, HaSnapshot>?>(null) }
  // The cards of the section the actions' card was pressed in (none outside a section), so its
  // widget can be the whole section, the card, or one cell of it.
  var actionsSection by remember { mutableStateOf<List<CardConfig>>(emptyList()) }
  var styleTarget by remember { mutableStateOf<Pair<CardConfig, HaSnapshot>?>(null) }
  // Home screen widgets drawn without the design their card names: the menu says so.
  val installedWidgets by
    graph.widgetStore.installed.collectAsStateWithLifecycle(initialValue = emptyList())
  val widgetsWithoutDesign = installedWidgets.count { it.designProblem != null }
  // A count of the editor's and drafts' saves, that re-keys the dashboard to reload.
  var dashboardSaves by remember { mutableIntStateOf(0) }
  val studioServer by
    graph.preferencesStore.designServerUrl.collectAsStateWithLifecycle(
      initialValue = "https://ha.coo.ee/designs/v1",
    )
  // "Ask your agent" and "Plan a card" are offered only while an AI agent is connected (Settings →
  // Designers), on the server Card Studio talks to.
  val agentServer = studioServer.ifBlank { "https://ha.coo.ee" }
  val agentConnected = rememberAgentConnected(agentServer)
  val designToken by
    graph.preferencesStore.designToken.collectAsStateWithLifecycle(initialValue = "")
  val privateDesignServer by
    graph.preferencesStore.privateDesignServer.collectAsStateWithLifecycle(initialValue = "")
  // This Home Assistant's own design server, when the one it found is this session's.
  val homeDesignServer =
    remember(session, privateDesignServer) {
      session
        .takeIf { privateDesignServer.isNotBlank() && it.baseUrl == privateDesignServer }
        ?.let { home ->
          HomeDesignServer(
            haBaseUrl = home.baseUrl,
            accessToken = { WidgetActionRunner.accessToken(graph, home.baseUrl) },
            link = { path -> home.terrazzo?.privateDesignLink(path) },
            // Card Studio asks again on opening and on a 404: the add-on may have been removed
            // since this connect, and forgetting it here moves every design read off it too.
            stillAvailable = { recheckPrivateDesignServer(home, graph.preferencesStore) ?: true },
          )
        }
    }
  val studioDefaults by
    graph.preferencesStore.cardStudioDefaults.collectAsStateWithLifecycle(
      initialValue = null as String?,
    )
  val designSignIn = rememberDesignSignIn()
  val openedValue = opened
  // Phone-only, in memory while this dashboard is open. No states, payloads or timestamps.
  val recentControls = remember(session, openedValue) { ArrayDeque<String>() }

  var startupResolved by rememberSaveable { mutableStateOf(dashboards is DashboardListState.Ready) }
  LaunchedEffect(dashboards) {
    if (!startupResolved && dashboards is DashboardListState.Ready) {
      opened = preferredDashboardPath(readyDashboards, opened)
      startupResolved = true
    }
  }

  // A widget's tap opens on a dashboard ([DashboardViewScreen] opens it): back out of the card
  // screens over it. A widget made from a dashboard's card opens that dashboard, where the card is;
  // one this instance doesn't show (another instance's, or no longer listed) opens where it is.
  val widgetOpen by WidgetOpenRequests.requests.collectAsStateWithLifecycle()
  LaunchedEffect(widgetOpen, dashboards) {
    val target = widgetOpen ?: return@LaunchedEffect
    screens.backToDashboard()
    actionsTarget = null
    styleTarget = null
    val card = target.card ?: return@LaunchedEffect
    when {
      card.baseUrl != session.baseUrl -> WidgetOpenRequests.dropCard(target)
      dashboards is DashboardListState.Loading -> Unit
      readyDashboards.none { it.urlPath == card.dashboardUrlPath } ->
        WidgetOpenRequests.dropCard(target)
      opened != card.dashboardUrlPath -> {
        startupResolved = true
        opened = card.dashboardUrlPath
        openedView = null
        graph.preferencesStore.setLastViewedDashboard(card.dashboardUrlPath)
      }
    }
  }
  val connectionStatus = rememberMobileConnectionStatus(session)
  val snackbars = remember { SnackbarHostState() }
  val deviceAppOffer = ee.schimke.terrazzo.devices.rememberDeviceAppOffer()
  // Offers the watch app on a connected watch without it.
  val installOnWatch = wearInstallPrompts(snackbars)
  val lifecycleOwner = LocalLifecycleOwner.current
  val activity = LocalActivity.current
  val notifications by session.notifications.collectAsStateWithLifecycle()

  // Snackbar pop on arrival: remember the ids we've already announced, per instance and across
  // launches ([SeenNotifications]), so a refetch or the next cold start doesn't re-fire them. The
  // first list an instance ever shows is taken as already there, as it was when the user opened the
  // app; an empty one seeds nothing, since it is usually a list that hasn't been fetched yet.
  val seenNotifications = remember(context) { SeenNotifications(context) }
  LaunchedEffect(notifications, session.baseUrl) {
    val current = notifications.map { it.notificationId }.toSet()
    val previous = seenNotifications.seen(session.baseUrl)
    if (previous == null) {
      if (current.isNotEmpty()) seenNotifications.record(session.baseUrl, current)
      return@LaunchedEffect
    }
    val fresh = notifications.filter { it.notificationId !in previous }
    if (current.isNotEmpty() || fresh.isNotEmpty()) {
      seenNotifications.record(session.baseUrl, current)
    }
    fresh.forEach { n ->
      val label = n.title?.takeIf { it.isNotBlank() } ?: n.notificationId
      snackbars.showSnackbar(label)
    }
  }

  // Say once which public address was found for this home; Settings keeps showing it.
  LaunchedEffect(externalUrl, session.baseUrl) {
    val found = externalUrl ?: return@LaunchedEffect
    if (!isAwayAddress(session.baseUrl, found)) return@LaunchedEffect
    if (graph.remoteUrlStore.announcedUrl(session.baseUrl) == found) return@LaunchedEffect
    snackbars.showSnackbar(
      "Found your home's public address, ${displayHost(found)}. " +
        "It will be used when you're away.",
      duration = SnackbarDuration.Long,
    )
    graph.remoteUrlStore.setAnnouncedUrl(session.baseUrl, found)
  }

  // Tie the HA connection to the app being on screen. We hold the socket open while the activity is
  // STARTED:
  //
  //  - On coming on screen, connect at once unless connected already.
  //  - While there, watch for a Failed status and retry with an exponential backoff (2 s doubling
  //    to 5 min, reset on success). Each retry lands at Connected (loop idles) or at Failed
  //    (StateFlow re-emits and we retry again). A session whose credentials HA refused stops
  //    retrying; TerrazzoApp signs out.
  //  - On leaving the screen, cleanly disconnect. Without this the OS tears the idle socket down in
  //    the background, which reads as a fault. Being covered in part (a permission question, Play's
  //    update sheet) isn't leaving: waiting for RESUMED, each of those closed the socket and opened
  //    another. Nor is a configuration change (rotation): the session outlives the Activity in
  //    [SessionHolder], so keep the socket for the recreated one.
  val logStore = graph.logStore
  val networkChanges = graph.lanConnectionPolicy.networkChanges
  LaunchedEffect(session, lifecycleOwner) {
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      val backoff = ReconnectBackoff()
      val policy = graph.lanConnectionPolicy
      logStore.note(LogConnectionStatus.Note, "app on screen, on ${policy.networkName}")
      launch {
        networkChanges.drop(1).collect {
          logStore.note(LogConnectionStatus.Note, "network changed: ${policy.networkName}")
          graph.httpEngineFactory.dropIdleConnections()
          // The socket may have been on the network that went: ask, rather than find out at the
          // next ping, up to a minute later.
          if (
            session.connectionStatus.value == SessionConnectionStatus.Connected &&
              !session.checkConnection()
          ) {
            runCatching { session.connect() }
          }
        }
      }
      try {
        graph.httpEngineFactory.dropIdleConnections()
        if (
          session.connectionStatus.value != SessionConnectionStatus.Connected ||
            !session.checkConnection()
        ) {
          runCatching { session.connect() }
        }
        while (true) {
          session.connectionStatus.first { it == SessionConnectionStatus.Failed }
          if (session.needsReauth.value) awaitCancellation()
          // Wait out the backoff, or less: the network coming back (or changing) retries at once.
          val network = networkChanges.value
          val wait = backoff.next()
          logStore.note(LogConnectionStatus.Note, "trying again in $wait")
          withTimeoutOrNull(wait) { networkChanges.first { it != network } }
          if (session.connectionStatus.value == SessionConnectionStatus.Failed) {
            runCatching { session.connect() }
          }
          if (session.connectionStatus.value == SessionConnectionStatus.Connected) backoff.reset()
        }
      } finally {
        // repeatOnLifecycle has cancelled us; release the widget lease while the socket is still
        // open, park it cleanly, and keep following in the background if a widget entity is moving.
        if (activity?.isChangingConfigurations != true) {
          withContext(NonCancellable) {
            ee.schimke.terrazzo.widget.LiveWidgetUpdates.parkAndHandOff(context, session)
            graph.httpEngineFactory.dropIdleConnections()
          }
        }
      }
    }
  }

  // What the person saw of it, beside the session's own steps, which it logs itself.
  LaunchedEffect(connectionStatus) {
    when (connectionStatus) {
      ConnectionStatus.Connecting ->
        logStore.note(LogConnectionStatus.Note, "showing the progress line")
      ConnectionStatus.Failed ->
        logStore.note(LogConnectionStatus.Note, "showing the offline banner")
      ConnectionStatus.Pending,
      ConnectionStatus.Connected -> Unit
    }
  }
  // Whether this Home Assistant runs its own design server (the Card Designs add-on), asked on each
  // connect so installing or removing the add-on takes effect then. The design choice follows the
  // preference, and a change syncs (TerrazzoApplication). The socket can drop between Connected and
  // the reply (backgrounding disconnects it); that fails the call rather than answering it, so keep
  // the preference as it is and ask again on the next connect.
  LaunchedEffect(session) {
    if (session is DemoHaSession) return@LaunchedEffect
    session.connectionStatus.collectLatest { status ->
      if (status != SessionConnectionStatus.Connected) return@collectLatest
      recheckPrivateDesignServer(session, graph.preferencesStore)
    }
  }
  // Signed in to card designs here, hand the device token to this Home Assistant once (an
  // administrator's, and only for ha.coo.ee), so its web panel, the desktop app and other phones
  // draw this account's private `user:` designs through it without signing in themselves
  // (custom_components/terrazzo/design_account.py). Asked on each connect and each sign-in; the
  // integration says when it already holds this token, so nothing is sent again then.
  LaunchedEffect(session) {
    if (session is DemoHaSession) return@LaunchedEffect
    combine(
        session.connectionStatus,
        graph.preferencesStore.designToken,
        graph.preferencesStore.designServerUrl,
      ) { status, token, server ->
        Triple(status, token, server)
      }
      .collectLatest { (status, token, server) ->
        // A blank server turns card designs off: nothing to link for.
        if (status != SessionConnectionStatus.Connected || server.isBlank()) return@collectLatest
        val terrazzo = session.terrazzo ?: return@collectLatest
        try {
          if (token.isNotBlank()) terrazzo.linkDesignAccount(token, server)
          // Whether this Home Assistant now holds a working link: a phone signed out of card
          // designs then reads that account's private designs through it (CardDesignChoice.
          // homeAccount). The design choice follows the preference, and a change syncs.
          val found = if (terrazzo.designAccountLinked()) session.baseUrl else ""
          if (graph.preferencesStore.accountDesignHome.first() != found) {
            graph.preferencesStore.setAccountDesignHome(found)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // Asked again on the next connect; the preference stays as it was.
        }
      }
  }
  val sharedSelectionOwner = remember(session) { Any() }
  val customCards = LocalCustomCards.current
  LaunchedEffect(session, customCards) {
    val selections = graph.cardDesignOverrideStore
    val owner = sharedSelectionOwner
    try {
      selections.beginShared(owner)
      if (session !is DemoHaSession) {
        session.connectionStatus.collectLatest { status ->
          if (status == SessionConnectionStatus.Connected) {
            while (true) {
              try {
                val terrazzo = session.terrazzo
                if (terrazzo != null && terrazzo.privateDesignServer()) {
                  val chosen =
                    if (customCards == null) terrazzo.sharedDesignSelections()
                    else customCards.readSelections { terrazzo.sharedDesignSelections() }
                  // A custom card's own design is no design server's to download.
                  if (chosen != null)
                    selections.setShared(owner, chosen.filterValues { !isCustomCardDesignId(it) })
                } else selections.setShared(owner, emptyMap())
              } catch (e: CancellationException) {
                throw e
              } catch (_: Exception) {
                // A temporary outage leaves the last answer until the next refresh.
              }
              delay(30_000)
            }
          }
        }
      }
    } finally {
      withContext(NonCancellable) { selections.endShared(owner) }
    }
  }
  LaunchedEffect(session) {
    // Every status, for a session capture.
    session.connectionStatus.collect { status ->
      SessionCaptures.active.value?.connection(status.name, session.baseUrl)
    }
  }

  val onRetryConnection: () -> Unit = {
    scope.launch {
      runCatching { session.connect() }
      if (session.connectionStatus.value != SessionConnectionStatus.Connected) {
        snackbars.showSnackbar("Couldn't connect to ${session.baseUrl}")
      }
    }
  }

  // Offline, the dashboard shows its cached snapshot (live pushes are saved to it as they come):
  // the strip says how old that is. Demo boards are never cached.
  val cachedDataAtMs =
    remember(connectionStatus, openedValue, session) {
      if (connectionStatus != ConnectionStatus.Failed || session is DemoHaSession) {
        null
      } else {
        graph.offlineCache.snapshotSavedAtMs(session.baseUrl, openedValue)
      }
    }

  val uriHandler = LocalUriHandler.current
  val chatContext = LocalContext.current
  // The conversation agent answering the integration's edit sessions: while one does, the
  // dashboard's "Ask <agent>" button chats with it, and Edit dashboard stays the editor.
  var dashboardAgent by remember(session) { mutableStateOf(DashboardAgent.Off) }
  LaunchedEffect(session, connectionStatus) {
    if (connectionStatus == ConnectionStatus.Connected)
      dashboardAgent =
        try {
          session.terrazzo?.dashboardAgent() ?: DashboardAgent.Off
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          dashboardAgent
        }
  }
  val phoneAgentEdits = ee.schimke.terrazzo.dashboard.rememberPhoneAgentEdits(session)
  // Read again on coming back from a draft: it may have been applied or discarded there.
  val draftInbox =
    ee.schimke.terrazzo.dashboard.rememberDraftInbox(
      phoneAgentEdits?.edits,
      readyDashboards,
      refreshKey =
        Triple(
          connectionStatus == ConnectionStatus.Connected,
          screens.screens.none { it is DashboardScreen.AgentSessions },
          DashboardScreen.Drafts in screens.screens,
        ),
    )
  // The dashboard chat: Home Assistant's agent, told what this dashboard shows. Kept above the
  // session screen a draft opens, so coming back carries the same conversation and session on.
  val shown = remember(openedValue) { ShownDashboard() }
  val currentAgent by rememberUpdatedState(dashboardAgent)
  val chat =
    ee.schimke.terrazzo.shared.rememberDashboardChat(session, openedValue) {
      text,
      urlPath,
      view,
      entityIds,
      conversationId,
      sessionId ->
      // Read as it is sent: the lock may have been tapped since the chat opened.
      val locked =
        !(graph.sessionWriteMode.writeMode.value
          ?: graph.preferencesStore.permanentWriteMode.first())
      currentAgent.refusalWhileLocked(locked, conversationId, sessionId)?.let {
        return@rememberDashboardChat it
      }
      // The phone draws Terrazzo's cards (ChatCardHost) and A2UI's basic components (ChatSurface).
      session.terrazzo?.dashboardChat(
        text,
        urlPath,
        view,
        entityIds,
        conversationId,
        sessionId,
        listOf(A2uiSurface.HA_CATALOG_ID, A2uiSurface.BASIC_CATALOG_ID),
        controlsLocked = locked,
      ) ?: throw IllegalStateException("The dashboard chat needs the Terrazzo integration")
    }
  // Ready-made dashboards: offered from the switcher, and in place of the dashboard for a home that
  // has none the app can draw, as every new Home Assistant is.
  val live = session !is DemoHaSession
  // One just added, while the list that will hold it is read again.
  var added by rememberSaveable { mutableStateOf<String?>(null) }
  val firstRun =
    live && dashboards is DashboardListState.Ready && readyDashboards.isEmpty() && added == null
  val starters: @Composable () -> StarterDashboardsState = {
    rememberStarterDashboards(
      session to (connectionStatus == ConnectionStatus.Connected),
    ) {
      session.loadSnapshot()
    }
  }
  val addStarter: suspend (StarterDashboard) -> String = { starter ->
    val urlPath = session.addStarterDashboard(starter)
    // A home with chosen dashboards shows only those: this is one too.
    graph.preferencesStore.selectedDashboardUrlsNow()?.let {
      graph.preferencesStore.setSelectedDashboardUrls(it + urlPath)
    }
    graph.preferencesStore.setLastViewedDashboard(urlPath)
    urlPath
  }
  var newDashboardOpen by remember { mutableStateOf(false) }
  // The top bar's "Ask <agent>": the home chat over this dashboard, told what is on it.
  var asking by rememberSaveable { mutableStateOf(false) }
  val canAsk = dashboardAgent.chatAvailable && session.terrazzo != null && session !is DemoHaSession
  if (newDashboardOpen && phoneAgentEdits != null)
    // Also where a dashboard still being built is picked back up: the switcher lists only
    // dashboards Home Assistant has.
    ee.schimke.terrazzo.dashboard.NewDashboardChooser(
      phoneAgentEdits.edits,
      dashboardAgent,
      onDismiss = { newDashboardOpen = false },
      onOpen = {
        newDashboardOpen = false
        screens.open(DashboardScreen.AgentSessions(urlPath = it.urlPath, sessionId = it.id))
      },
    )
  // An agent's link to a draft opens over whatever was here; Back from the draft is the dashboard.
  val linkedDraft by DraftLinkRequests.requests.collectAsStateWithLifecycle()
  LaunchedEffect(linkedDraft) {
    val sessionId = linkedDraft ?: return@LaunchedEffect
    screens.backToDashboard(DashboardScreen.DraftLink(sessionId))
    actionsTarget = null
    styleTarget = null
    newDashboardOpen = false
    // The link is on the back stack now, which outlives the Activity.
    DraftLinkRequests.consume(sessionId)
  }
  // Restored with no pressed card: the states the dashboard under it starts from.
  val latestSnapshot =
    remember(session, openedValue) {
      lazy {
        session.dashboardNow(openedValue)?.second
          ?: graph.offlineCache.snapshot(session.baseUrl, openedValue)
          ?: HaSnapshot()
      }
    }
  TerrazzoNavigation(screens.screens, screens::back, DashboardScreen::contentKey) { screen ->
    when (screen) {
      is DashboardScreen.DraftLink ->
        ee.schimke.terrazzo.dashboard.OpenDraftLink(
          edits = phoneAgentEdits?.edits,
          sessionId = screen.sessionId,
          onFound = {
            screens.close(
              screen,
              DashboardScreen.AgentSessions(urlPath = it.urlPath, sessionId = it.id),
            )
          },
          onBack = { screens.close(screen) },
        )
      is DashboardScreen.AgentSessions -> {
        // This session can't hold any, such as one restored before the home was reached.
        if (phoneAgentEdits == null) {
          LaunchedEffect(screen) { screens.close(screen) }
          return@TerrazzoNavigation
        }
        val sessionPath = if (screen.sessionId != null) screen.urlPath else openedValue
        ee.schimke.terrazzo.dashboard.AgentSessionsScreen(
          session = session,
          edits = phoneAgentEdits,
          urlPath = sessionPath,
          title = readyDashboards.firstOrNull { it.urlPath == sessionPath }?.title,
          saveBlockedReason =
            when {
              // The controls lock guards the home's devices, which a draft's preview can't reach
              // (its cards do nothing when tapped): applying a draft works while it is on.
              session is DemoHaSession -> "Demo dashboards can't be saved."
              else -> null
            },
          startScope = screen.scope,
          onBack = { screens.close(screen) },
          onApplied = {
            dashboardSaves++
            dashboardListRefresh++
          },
          initialSessionId = screen.sessionId,
          dashboardAgent = dashboardAgent,
        )
      }
      DashboardScreen.Drafts -> {
        if (draftInbox == null) {
          LaunchedEffect(screen) { screens.close(screen) }
          return@TerrazzoNavigation
        }
        ee.schimke.terrazzo.dashboard.PhoneDraftInbox(
          session = session,
          inbox = draftInbox,
          shown = shown.snapshot,
          onOpen = {
            screens.open(DashboardScreen.AgentSessions(urlPath = it.urlPath, sessionId = it.id))
          },
          onBack = { screens.close(screen) },
        )
      }
      DashboardScreen.Starters ->
        Scaffold(
          topBar = {
            TopAppBar(
              title = { Text("Ready-made dashboards") },
              navigationIcon = {
                IconButton(onClick = { screens.close(screen) }) {
                  Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
              },
            )
          },
        ) { padding ->
          StarterDashboardList(
            starters(),
            onOpen = { screens.open(DashboardScreen.Starter(it)) },
            contentPadding = padding,
          )
        }
      is DashboardScreen.Starter -> {
        val state = starters()
        val starter =
          (state as? StarterDashboardsState.Ready)?.starters?.find { it.kind == screen.kind }
        if (state is StarterDashboardsState.Ready && starter != null)
          StarterDashboardPreview(
            starter,
            state.snapshot,
            add = addStarter,
            onAdded = { urlPath ->
              added = urlPath
              startupResolved = true
              opened = urlPath
              openedView = null
              dashboardListRefresh++
              screens.backToDashboard()
            },
            onBack = { screens.close(screen) },
          ) { dashboard, snapshot, padding ->
            ee.schimke.terrazzo.dashboard.DashboardPreview(session, dashboard, snapshot, padding)
          }
        else
          StarterDashboardList(
            state,
            onOpen = {},
            contentPadding = WindowInsets.safeDrawing.asPaddingValues(),
          )
      }
      DashboardScreen.Editor ->
        DashboardEditorScreen(
          recentControls = recentControls.toList(),
          session = session,
          urlPath = openedValue,
          title = readyDashboards.firstOrNull { it.urlPath == openedValue }?.title,
          saveBlockedReason =
            when {
              session is DemoHaSession -> "Demo dashboards can't be saved."
              readOnly -> "Controls are locked: unlock them in the top bar to save."
              else -> null
            },
          onBack = { screens.close(screen) },
          onSaved = { dashboardSaves++ },
          dashboardAgent = dashboardAgent,
          onAgentChecked = { dashboardAgent = it },
        )
      is DashboardScreen.CardStudio -> {
        // Read from disk: a moment after a recreated Activity opens straight on this screen.
        if (studioDefaults == null) return@TerrazzoNavigation
        val card = screen.card
        val snapshot = pressedSnapshot ?: latestSnapshot.value
        CardStudioScreen(
          card,
          snapshot,
          onBack = { screens.close(screen) },
          initialServerUrl = studioServer.ifBlank { "https://ha.coo.ee" },
          designToken = designToken,
          // A Custom Tab: it signs the browser in to UI Builder too, so the editor opens signed in.
          onSignIn = { designSignIn(studioServer.ifBlank { "https://ha.coo.ee/designs/v1" }) },
          account = designTokenLogin(designToken),
          defaults = CardStudioDefaults.decode(studioDefaults.orEmpty()),
          onDefaultsChange = {
            scope.launch { graph.preferencesStore.setCardStudioDefaults(it.encode()) }
          },
          openEditorInBrowser = true,
          designKey = rememberStudioDesignKey(card, snapshot),
          // Downloads the published design and switches this card to it, as the card's skin picker
          // does, even once the studio has closed.
          onPublished = { designId ->
            // Read afresh: Card Studio may have found the add-on gone and published elsewhere.
            val onHome = graph.preferencesStore.privateDesignServer.first() == session.baseUrl
            if (homeDesignServer == null || !onHome)
              SkinInstallWorker.enqueue(context, card, designId)
            else {
              val choice = CardDesignSync.choice(context, graph.preferencesStore).first()
              if (Skins.install(context, choice, designId) != Skins.Installed.Yes)
                throw CardSelectionException(
                  "The design was published but could not be downloaded. Try again.",
                )
              try {
                val terrazzo =
                  session.terrazzo
                    ?: throw UnsupportedOperationException("Shared card selections are unavailable")
                terrazzo.setSharedDesignSelection(cardFingerprint(card), designId)
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                throw CardSelectionException(
                  "The design was downloaded but Home Assistant couldn't select it. Try again.",
                )
              }
              val overrides = graph.cardDesignOverrideStore
              overrides.setPublishedShared(sharedSelectionOwner, cardFingerprint(card), designId)
              WidgetRefreshScheduler(context).refreshAllNow()
            }
          },
          homeServer = homeDesignServer,
          refreshSnapshot = {
            val current = session.loadDashboard(openedValue).second
            pressedSnapshot = current
            current
          },
        ) {
          StudioCardPreview(session, card, snapshot)
        }
      }
      is DashboardScreen.CardHistory ->
        CardHistoryScreen(
          session = session,
          card = screen.card,
          snapshot = pressedSnapshot ?: latestSnapshot.value,
          onBack = { screens.close(screen) },
          onShowActions = {
            actionsTarget = screen.card to (pressedSnapshot ?: latestSnapshot.value)
          },
        )
      DashboardScreen.Dashboard ->
        Box(Modifier.fillMaxSize()) {
          Scaffold(
            topBar = {
              DashboardTopBar(
                title = {
                  if (firstRun) Text("Terrazzo")
                  else
                    DashboardSwitcher(
                      dashboards = readyDashboards,
                      currentUrlPath = openedValue,
                      onSwitch = { newPath ->
                        startupResolved = true
                        opened = newPath
                        openedView = null
                        scope.launch { graph.preferencesStore.setLastViewedDashboard(newPath) }
                      },
                      // New dashboards sit with the dashboards, built with the agent.
                      onNewDashboard =
                        if (dashboardAgent.enabled && phoneAgentEdits != null)
                          ({ newDashboardOpen = true })
                        else null,
                      onReadyMade =
                        if (live) ({ screens.open(DashboardScreen.Starters) }) else null,
                    )
                },
                notifications = notifications,
                onDismissNotification = { n ->
                  scope.launch { runCatching { session.dismissNotification(n.notificationId) } }
                },
                onClearNotifications = {
                  scope.launch { runCatching { session.dismissAllNotifications() } }
                },
                connectionStatus = connectionStatus,
                onRetryConnection = onRetryConnection,
                writeMode = writeMode,
                onWriteModeChange = { graph.sessionWriteMode.set(it) },
                drafts = {
                  ee.schimke.terrazzo.dashboard.DraftInboxButton(draftInbox) {
                    screens.open(DashboardScreen.Drafts)
                  }
                },
                onAsk = if (canAsk) ({ asking = true }) else null,
                agentName = dashboardAgent.displayName,
                overflowMenu = {
                  TopBarOverflowMenu(
                    onOpenSettings = onOpenSettings,
                    onOpenWidgets = onOpenWidgets,
                    onSignOut = onSignOut,
                    signOutLabel = if (session is DemoHaSession) "Exit demo" else "Sign out",
                    onInstallOnWatch = installOnWatch,
                    onEditDashboard =
                      if (firstRun) null else ({ screens.open(DashboardScreen.Editor) }),
                    // Changing this dashboard with the agent: its chat, or where there is none its
                    // sessions.
                    onChatWithAgent =
                      if (canAsk) ({ chat.open = true })
                      else if (dashboardAgent.enabled && phoneAgentEdits != null)
                        ({ screens.open(DashboardScreen.AgentSessions()) })
                      else null,
                    chatWithAgentLabel =
                      if (canAsk) "Edit with ${dashboardAgent.displayName}"
                      else ee.schimke.terrazzo.dashboard.CHAT_WITH_AGENT,
                    onOpenRoom = onOpenRoom,
                    // An administrator's way to set the agent up while it isn't: the home chat,
                    // which walks through it; for one that already chats and only lacks tools,
                    // Home Assistant's settings for it, in the browser.
                    onSetUpAgent =
                      if (session is DemoHaSession) null
                      else
                        dashboardAgent.setupUrl(session.baseUrl)?.let { url ->
                          {
                            if (dashboardAgent.chatAvailable) uriHandler.openUri(url)
                            else
                              chatContext.startActivity(
                                android.content
                                  .Intent(
                                    chatContext,
                                    ee.schimke.terrazzo.chat.ChatActivity::class.java,
                                  )
                                  .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                              )
                          }
                        },
                    setUpAgentLabel = dashboardAgent.setupLabel ?: "Set up a chat agent",
                    widgetsWithoutDesign = widgetsWithoutDesign,
                  )
                },
              )
            },
            bottomBar = {
              ConnectionStatusStrip(
                status = connectionStatus,
                onRetry = onRetryConnection,
                cachedDataAtMs = cachedDataAtMs,
              )
            },
            snackbarHost = { SnackbarHost(hostState = snackbars) },
            // Scaffold consumes the top inset for the bar; we hand the
            // bottom + sides to the content as the inner contentPadding.
            contentWindowInsets = WindowInsets.safeDrawing,
          ) { padding ->
            // Key on the opened dashboard so switching dashboards
            // disposes the previous one's whole render subtree —
            // crucially the per-card `AndroidView` players — instead of
            // reusing their composition slots. The players are hosted via
            // `AndroidView(factory = { view })`, whose factory runs once
            // per node; without a fresh node on switch, a reused slot
            // keeps showing the previous dashboard's view until a
            // collapse/expand forces recreation. Re-seeding from the
            // offline cache makes the new dashboard paint immediately.
            Box(Modifier.fillMaxSize()) {
              if (firstRun)
                StarterDashboardList(
                  starters(),
                  onOpen = { screens.open(DashboardScreen.Starter(it)) },
                  firstRun = true,
                  contentPadding = padding,
                )
              else
                key(openedValue, dashboardSaves) {
                  DashboardViewScreen(
                    onControl = { entity ->
                      if (recentControls.size >= 32) recentControls.removeFirst()
                      recentControls.addLast(entity)
                      deviceAppOffer.used(entity, shown.snapshot)
                    },
                    onDetails = { deviceAppOffer.used(it, shown.snapshot) },
                    session = session,
                    urlPath = openedValue,
                    readOnly = readOnly,
                    connectionPending =
                      connectionStatus == ConnectionStatus.Pending ||
                        connectionStatus == ConnectionStatus.Connecting,
                    // A tap dropped by the lock says so where it was made, with Unlock right there.
                    unlockSnackbars = snackbars,
                    onUnlock = { graph.sessionWriteMode.set(true) },
                    // Long-press opens the card's actions, handed the live
                    // snapshot the card was pressed against so a fork or the
                    // history preview matches the dashboard frame.
                    onCardLongPress = { card, snapshot, section ->
                      actionsTarget = card to snapshot
                      actionsSection = section
                    },
                    contentPadding = padding,
                    initialViewPath = openedView,
                    // A card's navigation to another dashboard the user can open switches to it.
                    onOpenDashboard = { urlPath, viewPath ->
                      val known = readyDashboards.any { it.urlPath == urlPath }
                      if (known) {
                        opened = urlPath
                        openedView = viewPath
                        scope.launch { graph.preferencesStore.setLastViewedDashboard(urlPath) }
                      }
                      known
                    },
                    // Once shown, the view isn't asked for again when the screen is recreated.
                    onInitialViewShown = { openedView = null },
                    canPlanCards = agentConnected,
                    onAskAgentAboutSection =
                      // Home Assistant's own conversation agent answers this one.
                      if (phoneAgentEdits != null && dashboardAgent.enabled)
                        ({ view, section, title ->
                          screens.open(
                            DashboardScreen.AgentSessions(
                              ee.schimke.ha.client.dashboard.EditScope.section(
                                view,
                                section,
                                title,
                              ),
                            ),
                          )
                        })
                      else null,
                    onShown = { dashboard, snapshot ->
                      shown.dashboard = dashboard
                      shown.snapshot = snapshot
                    },
                  )
                }
              deviceAppOffer.Card(
                Modifier.align(Alignment.BottomCenter).padding(padding).padding(16.dp),
              )
              // One set of prompts for every card in the chat: a newer tap's question replaces the
              // last.
              val chatPrompts =
                ee.schimke.terrazzo.dashboard.rememberChatCardPrompts(snackbars, readOnly)
              if (canAsk) {
                val chatFillsPhone = chat.open && LocalConfiguration.current.screenWidthDp < 600
                ee.schimke.terrazzo.shared.DashboardChat(
                  dashboardAgent,
                  chat,
                  lock =
                    ee.schimke.terrazzo.shared.ControlsLock(!readOnly, graph.sessionWriteMode::set),
                  screen = { shown.screen() },
                  // The draft shows in the thread as a card, to apply there; its picture opens the
                  // session with the dashboard's own cards.
                  onDraft = {},
                  // An open chat on a phone is the whole screen, edge to edge; a tablet's floats.
                  modifier =
                    Modifier.align(Alignment.BottomEnd)
                      .then(
                        // Its colour goes on behind the navigation bar, not the dashboard.
                        if (chatFillsPhone)
                          Modifier.padding(top = padding.calculateTopPadding())
                            .background(MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp))
                            .padding(bottom = padding.calculateBottomPadding())
                        else Modifier.padding(padding).padding(16.dp),
                      ),
                  // The top bar asks and the menu edits; the corner is for a draft that needs the
                  // person.
                  askButton = false,
                  // The cards the agent shows, live and working as this dashboard draws them.
                  haCard = { card, slots, cardModifier ->
                    ee.schimke.terrazzo.dashboard.ChatCardHost(
                      session,
                      readOnly,
                      shown.snapshot,
                      card,
                      slots,
                      cardModifier,
                      prompts = chatPrompts,
                      onUnlock = { graph.sessionWriteMode.set(true) },
                    )
                  },
                  drafts =
                    phoneAgentEdits?.let { edits ->
                      remember(edits, session, openedValue) {
                        ee.schimke.terrazzo.shared.ChatDraftHost(
                          edits.edits,
                          renderCard = { _, card ->
                            ee.schimke.terrazzo.dashboard.DashboardCardPreview(
                              session,
                              card,
                              shown.snapshot ?: HaSnapshot(),
                            )
                          },
                          // As the session screen's: a draft that creates a dashboard (or an undo
                          // that deletes it) changes the switcher's list too.
                          onApplied = {
                            dashboardSaves++
                            dashboardListRefresh++
                          },
                          onOpenSession = { id ->
                            screens.open(
                              DashboardScreen.AgentSessions(urlPath = openedValue, sessionId = id),
                            )
                          },
                        )
                      }
                    },
                  snapshot = shown.snapshot ?: HaSnapshot(),
                  onContinueInClaude = { prompt ->
                    openInClaude(
                      context,
                      ee.schimke.terrazzo.shared.withConnectorAddress(prompt, externalUrl),
                    )
                  },
                  onOpenSessions =
                    if (phoneAgentEdits != null) ({ screens.open(DashboardScreen.AgentSessions()) })
                    else null,
                  // A session on this dashboard that needs the person: the button picks it back up.
                  resume =
                    ee.schimke.terrazzo.shared.rememberChatResume(
                      phoneAgentEdits?.edits,
                      openedValue,
                    ),
                  onResume = {
                    screens.open(
                      DashboardScreen.AgentSessions(
                        urlPath = openedValue,
                        sessionId = it.sessionId,
                      ),
                    )
                  },
                )
              }
            }
          }
          if (asking && canAsk) {
            val over =
              remember(dashboardAgent, openedValue) {
                ee.schimke.terrazzo.chat.ChatOverDashboard(
                  dashboardAgent,
                  dashboard = {
                    val screen = shown.screen()
                    ee.schimke.terrazzo.core.session.OpenDashboard(
                      openedValue,
                      screen.viewTitle,
                      screen.entityIds,
                    )
                  },
                  prompts = { unlocked ->
                    val states = shown.snapshot?.states.orEmpty()
                    ee.schimke.terrazzo.shared.quickPrompts(
                      shown.screen().entityIds.mapNotNull { states[it] },
                      unlocked,
                    )
                  },
                  onOpenDraft = {
                    asking = false
                    screens.open(
                      DashboardScreen.AgentSessions(urlPath = openedValue, sessionId = it),
                    )
                  },
                )
              }
            ee.schimke.terrazzo.chat.ChatSheet(onClosed = { asking = false }) {
              ee.schimke.terrazzo.chat.HomeChatScreen(
                graph.homeChats,
                onBubble = close,
                modifier = Modifier.fillMaxSize(),
                onTall = resize,
                over = over,
              )
            }
          }
        }
    }
  }

  val dashboardUrlPath = openedValue ?: ""
  actionsTarget?.let { target ->
    val (card, snapshot) = target
    // Read as the sheet opens, so an agent connected since the dashboard opened counts.
    val agentForCard = rememberAgentConnected(agentServer)
    // Settings → Designers can offer the studio with no agent too.
    val studioEntry by
      graph.preferencesStore.cardStudioEntry.collectAsStateWithLifecycle(initialValue = false)
    CardActionsSheet(
      baseUrl = session.baseUrl,
      dashboardUrlPath = dashboardUrlPath,
      card = card,
      snapshot = snapshot,
      onAddToHomeScreen = { installPending = target },
      onChangeStyle = { styleTarget = target },
      // Reopened from the history screen, the sheet doesn't offer the screen it sits on.
      onShowHistory =
        if (screens.screens.none { it is DashboardScreen.CardHistory })
          ({
            pressedSnapshot = snapshot
            screens.open(DashboardScreen.CardHistory(card))
          })
        else null,
      onOpenInStudio =
        if (agentForCard || studioEntry)
          ({
            pressedSnapshot = snapshot
            screens.open(DashboardScreen.CardStudio(card))
          })
        else null,
      studioLabel = if (agentForCard) "Ask your agent" else "Card Studio",
      onDismiss = { actionsTarget = null },
      // Only offer monitoring in demo mode — the service pulls
      // state from DemoData today. Live mode needs a shared
      // non-UI HA session; landing in a follow-up.
      onMonitor =
        if (session is DemoHaSession && graph.cardMonitor.isEnabled) {
          { graph.cardMonitor.start(card) }
        } else null,
      onStopCustomDesign =
        customCards
          ?.takeIf { it.approves(card) }
          ?.let { cards ->
            {
              scope.launch {
                try {
                  cards.withdraw(card)
                } catch (e: CancellationException) {
                  throw e
                } catch (_: Exception) {
                  snackbars.showSnackbar("Home Assistant couldn't save your choice. Try again.")
                }
              }
            }
          },
    )
  }

  styleTarget?.let { (card, snapshot) ->
    CardStyleSheet(
      session = session,
      card = card,
      snapshot = snapshot,
      onDismiss = { styleTarget = null },
    )
  }

  installPending?.let { (card, snapshot) ->
    WidgetInstallSheet(
      baseUrl = session.baseUrl,
      dashboardUrlPath = openedValue,
      card = card,
      snapshot = snapshot,
      sectionCards = actionsSection.takeIf { card in it }.orEmpty(),
      onDismiss = { installPending = null },
      refreshSnapshot = { session.loadDashboard(openedValue).second },
    )
  }
}

/** Home Assistant refused the stored refresh token; shown on the sign-in screen. */
/** What to say about a sign-in that didn't work; null for one the person left themselves. */
internal fun signInProblem(error: Throwable): String? =
  when {
    error == AuthorizationException.GeneralErrors.USER_CANCELED_AUTH_FLOW -> null
    error is AuthorizationException -> "Home Assistant didn't finish the sign-in. Try again."
    else -> error.message?.takeIf { it.isNotBlank() } ?: "Couldn't sign in. Try again."
  }

private class SignedOutException :
  IllegalStateException("Home Assistant signed this device out. Sign in again.")

/** The dashboard on screen, as the dashboard chat names it; not state: read only when sending. */
private class ShownDashboard {
  var dashboard: ee.schimke.ha.model.Dashboard? = null
  /** Read by the chat's draft cards as they draw: state, so they follow the home live. */
  var snapshot: HaSnapshot? by mutableStateOf(null)

  fun screen(): ee.schimke.terrazzo.shared.ChatScreen {
    val dashboard = dashboard ?: return ee.schimke.terrazzo.shared.ChatScreen()
    val states = snapshot?.states.orEmpty()
    return ee.schimke.terrazzo.shared.ChatScreen(
      viewTitle = dashboard.views.singleOrNull()?.title,
      entityIds =
        ee.schimke.terrazzo.core.logs
          .referencedEntities(dashboard)
          .filter { it in states }
          .take(ee.schimke.ha.client.dashboard.DashboardChatReply.MAX_ENTITIES),
    )
  }
}

/**
 * Asks [session]'s Home Assistant whether it runs its own design server (the Card Designs add-on)
 * and records the answer as [PreferencesStore.privateDesignServer]: whether it does, or null when
 * it couldn't be asked (the socket dropped), which leaves the preference as it is.
 */
internal suspend fun recheckPrivateDesignServer(
  session: HaSession,
  prefs: PreferencesStore,
): Boolean? {
  val available =
    try {
      session.terrazzo?.privateDesignServer() == true
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      return null
    }
  val found = if (available) session.baseUrl else ""
  if (prefs.privateDesignServer.first() != found) prefs.setPrivateDesignServer(found)
  return available
}
