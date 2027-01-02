@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.dashboard

import android.util.Log
import androidx.activity.compose.ReportDrawn
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Grid
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.JinjaTemplate
import ee.schimke.ha.model.LovelacePath
import ee.schimke.ha.model.SectionCardFlow
import ee.schimke.ha.model.SectionCardGrid
import ee.schimke.ha.model.SectionsGrid
import ee.schimke.ha.model.SectionsGridLayout
import ee.schimke.ha.model.TemplateBindings
import ee.schimke.ha.model.View
import ee.schimke.ha.model.arrayOrNull
import ee.schimke.ha.model.listRequests
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.model.withCardData
import ee.schimke.ha.rc.CachedCardPreview
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardDetails
import ee.schimke.ha.rc.CardRebuilds
import ee.schimke.ha.rc.CardWidthClass
import ee.schimke.ha.rc.HarcTraceSections
import ee.schimke.ha.rc.LocalCardCaptureEpoch
import ee.schimke.ha.rc.LocalHaActionDispatcher
import ee.schimke.ha.rc.LocalRcDebugBorders
import ee.schimke.ha.rc.LovelaceSectionCardFlow
import ee.schimke.ha.rc.LovelaceSectionsGrid
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.StablePictures
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardIconSignature
import ee.schimke.ha.rc.cardWidthClass
import ee.schimke.ha.rc.cards.cardVisibilitySignature
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.cards.shutter.withEnhancedShutter
import ee.schimke.ha.rc.components.HaTheme
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LocalHostPicksOptions
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import ee.schimke.ha.rc.components.googleFontFamily
import ee.schimke.ha.rc.converterFor
import ee.schimke.ha.rc.framedDesignProperties
import ee.schimke.ha.rc.harcTrace
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.image.CoilBitmapLoader
import ee.schimke.ha.rc.liveViewCameras
import ee.schimke.ha.rc.sectionFlowItems
import ee.schimke.terrazzo.LocalHaImageStack
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.capture.SessionCaptures
import ee.schimke.terrazzo.capture.rememberCardCapture
import ee.schimke.terrazzo.core.capture.CaptureSources
import ee.schimke.terrazzo.core.logs.referencedEntities
import ee.schimke.terrazzo.core.pin.MobilePinnedSection
import ee.schimke.terrazzo.core.pin.PinStore
import ee.schimke.terrazzo.core.pin.PinnedCardData
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.LatestWins
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.liveDashboardSnapshots
import ee.schimke.terrazzo.feedback.rememberInteractionFeedback
import ee.schimke.terrazzo.shared.CustomCard
import ee.schimke.terrazzo.shared.inThisWindow
import ee.schimke.terrazzo.shared.isUnknownCustomCard
import ee.schimke.terrazzo.ui.LayoutConfig
import ee.schimke.terrazzo.ui.LocalCardStyle
import ee.schimke.terrazzo.ui.LocalIsDarkTheme
import ee.schimke.terrazzo.ui.LocalThemeStyle
import ee.schimke.terrazzo.ui.rememberLayoutConfig
import ee.schimke.terrazzo.video.LiveVideoProblem
import ee.schimke.terrazzo.video.PlayIntoPictures
import ee.schimke.terrazzo.video.playingCameras
import ee.schimke.terrazzo.widget.WidgetOpenRequests
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Renders every top-level card in a dashboard as an independent `.rc` document hosted in its own
 * `RemotePreview`. This matches the widget-per-card model — a dashboard here is a stack of players,
 * not one giant document.
 *
 * Layout follows the dashboard's own structure as faithfully as the window allows:
 * - **Header** — a sections view's `header` card renders first, centred and at most 700 dp wide, as
 *   HA's view header does.
 * - **Sections grid** — sections are placed with HA's sections-view rules ([SectionsGrid], shared
 *   with the preview harness): as many 320 dp-minimum columns as fit, clamped to the view's
 *   `max_columns` (default 4) and to the sections' total `column_span`, each section spanning
 *   `min(column_span, columns)` in authored row order, the grid at most 500 dp per column and
 *   centred. Section titles sit at the top of each section.
 * - **One column** — when every section spans the full width (always on a phone, and for the common
 *   `column_span: 4` dashboards on small tablets) sections stack with their titles as inline
 *   headings, collapsible, and capped at [LayoutConfig.maxContentWidth] from Medium width up. All
 *   of them start open unless the user chose collapsed sections in Settings.
 * - **Section tabs** — a dashboard longer than the screen names its sections in a row of tabs above
 *   the cards ([SectionTabs]), to see where you are and go straight to another.
 * - **Cards in a section** — HA's section grid ([SectionCardGrid], shared with the preview
 *   harness): 12 columns per view column the section spans, each card spanning its `grid_options`
 *   columns (its type's HA default otherwise: a tile is 6, so two share a row) in authored order.
 *   Legacy `view.cards` still pack consecutive [CardWidthClass.Compact] cards into rows.
 *
 * View titles are not rendered: each top-level dashboard has one "view" in the typical case, and
 * the user already saw the view name in the picker. Multi-view dashboards are an HA tab construct;
 * we'd surface them as tabs, not stacked, when we get to that.
 *
 * A card's `navigate` action (or a markdown link to `/dashboard/view`) scrolls to that view when it
 * is in this dashboard; another dashboard goes to [onOpenDashboard], which returns false when it
 * knows no such dashboard. In demo mode a path naming no dashboard but a view here (the bundled
 * dashboards' links carry their author's dashboard name) still lands on the view; anything else
 * opens on Home Assistant, so a frontend route like `/config/areas` is never taken for a view.
 * [initialViewPath] is the view to show first; [onInitialViewShown] runs once the list has scrolled
 * to it, so a host can stop asking for it. A `more-info` action opens [EntityMoreInfoSheet] on the
 * live snapshot.
 *
 * A tap the controls lock drops ([readOnly]) is answered on [unlockSnackbars] with an Unlock prompt
 * ([UnlockPrompts]) that calls [onUnlock] and replays the tap. The prompt belongs to this screen:
 * it is dropped when the screen leaves composition (another dashboard, the editor, an overlay),
 * whose dispatcher could no longer run the tap, and when controls are unlocked some other way.
 */
@Composable
fun DashboardViewScreen(
  session: HaSession,
  urlPath: String?,
  onCardLongPress: (card: CardConfig, snapshot: HaSnapshot, section: List<CardConfig>) -> Unit,
  contentPadding: PaddingValues = PaddingValues(0.dp),
  readOnly: Boolean = true,
  initialViewPath: String? = null,
  onOpenDashboard: (urlPath: String?, viewPath: String?) -> Boolean = { _, _ -> false },
  onInitialViewShown: () -> Unit = {},
  connectionPending: Boolean = false,
  /** A section heading's long press: start an agent session about that section. */
  onAskAgentAboutSection: ((view: Int, section: Int, title: String) -> Unit)? = null,
  /**
   * Whether a section heading's long press offers "Plan a card": only while an AI agent is
   * connected, which is who fills a planned card in.
   */
  canPlanCards: Boolean = false,
  unlockSnackbars: SnackbarHostState? = null,
  onUnlock: () -> Unit = {},
  onControl: (String) -> Unit = {},
  /** An entity's details were opened. */
  onDetails: (String) -> Unit = {},
  /** The dashboard and its states each time they change: what the dashboard chat names. */
  onShown: ((Dashboard, HaSnapshot) -> Unit)? = null,
) {
  val cache = LocalTerrazzoGraph.current.offlineCache
  // Seed from the session (demo mode's boards need no round trip) or
  // from disk, so the first composition shows the last-known
  // dashboard + snapshot instead of a spinner. The polling loop
  // refreshes in place; transient failures don't blank the UI
  // because Ready isn't reset on failure.
  var state by
    remember(session, urlPath) {
      val seed: DashboardState =
        session.dashboardNow(urlPath)?.let { (dashboard, snapshot) ->
          DashboardState.Ready(dashboard, snapshot)
        }
          ?: cache.dashboard(session.baseUrl, urlPath)?.let {
            DashboardState.Ready(it, cache.snapshot(session.baseUrl, urlPath) ?: HaSnapshot())
          }
          ?: DashboardState.Loading
      mutableStateOf(seed)
    }

  // The poll loop, the live feed and a demo tap's refetch all write `state`: only the most recently
  // started load may, so a slow poll landing after a tap's refetch can't bring stale values back.
  val loads = remember(session, urlPath) { LatestWins() }
  val logStore = LocalTerrazzoGraph.current.logStore
  val imageStack = LocalHaImageStack.current
  LaunchedEffect(session, urlPath) {
    suspend fun loadOnce() {
      try {
        loads.load({ session.loadDashboard(urlPath) }) { (dashboard, snapshot) ->
          state = DashboardState.Ready(dashboard, snapshot)
          // Feed the debug log buffer. The store diffs each
          // snapshot against the previous one and emits a
          // DataUpdate per changed entity, filtered to entities
          // this dashboard actually references.
          logStore.recordDashboardSnapshot(dashboard, snapshot)
        }
      } catch (ce: CancellationException) {
        // Dashboard switch or composition leaving — let the new
        // LaunchedEffect take over. `runCatching` used to absorb
        // this and overwrite state with the cancellation message.
        throw ce
      } catch (t: Throwable) {
        // Log so logcat actually carries the cause. Previously
        // the message was stuffed straight into the UI state
        // with no stack trace, so reports like "Software caused
        // connection abort" arrived with nothing to debug from.
        Log.w(TAG, "loadDashboard($urlPath) failed", t)
        if (state !is DashboardState.Ready) {
          state = DashboardState.Error(loadProblem(t))
        }
      }
    }

    // Poll when the session opts in (demo mode does, at ~1s) so
    // values visibly change.
    val interval = session.refreshIntervalMillis
    if (interval != null) {
      while (true) {
        loadOnce()
        delay(interval)
      }
    }

    // Live sessions push HA's `state_changed` events instead of being polled. The first load may
    // only have reached the cache (an offline start, or the socket not up yet), so the dashboard
    // loads again each time the session connects: its config as HA has it now, and any states
    // missed while disconnected. Then pushed states follow until the next disconnect.
    val connectedAtStart = session.connectionStatus.value == SessionConnectionStatus.Connected
    loadOnce()
    var loadedLive = connectedAtStart
    // Pushed states also go to disk, debounced, so the next offline start shows the values last
    // on screen rather than those of the last full load.
    val toSave = MutableStateFlow<HaSnapshot?>(null)
    launch(Dispatchers.IO) {
      toSave.filterNotNull().collectLatest { snapshot ->
        delay(LIVE_SNAPSHOT_SAVE_DEBOUNCE_MS)
        cache.putSnapshot(session.baseUrl, urlPath, snapshot)
      }
    }
    session.connectionStatus.collectLatest { status ->
      if (status != SessionConnectionStatus.Connected) return@collectLatest
      if (!loadedLive) loadOnce()
      loadedLive = false
      val ready = state as? DashboardState.Ready ?: return@collectLatest
      // Pictures of cards not yet on screen, onto disk for the next offline start.
      imageStack?.prewarm(dashboardPictureUrls(ready.dashboard, ready.snapshot))
      session.liveDashboardSnapshots(ready.snapshot, ready.dashboard).collect { snapshot ->
        // A pushed state is the newest there is: it supersedes any load still in flight.
        loads.begin()
        state = DashboardState.Ready(ready.dashboard, snapshot)
        logStore.recordDashboardSnapshot(ready.dashboard, snapshot)
        toSave.value = snapshot
      }
    }
  }

  // Demo mode: refresh as soon as a tap mutates state so the next
  // dashboard frame reflects the new override (cover animation,
  // toggle flip) instead of waiting up to a full poll interval.
  val demoEpoch: Long =
    if (session is DemoHaSession) {
      val epoch by session.actionRouter.epoch.collectAsStateWithLifecycle()
      LaunchedEffect(session, urlPath, epoch) {
        // Skip the seed value (epoch == 0). Subsequent bumps are
        // user-driven taps and warrant an immediate re-fetch.
        if (epoch > 0L) {
          runCatching {
            loads.load({ session.loadDashboard(urlPath) }) { (dashboard, snapshot) ->
              state = DashboardState.Ready(dashboard, snapshot)
              logStore.recordDashboardSnapshot(dashboard, snapshot)
            }
          }
        }
      }
      epoch
    } else {
      0L
    }

  // Cards draw a set point the user just asked for until Home Assistant reports it.
  val setPoints = remember(session) { PendingSetPoints() }
  val reported = (state as? DashboardState.Ready)?.snapshot
  LaunchedEffect(setPoints, reported) { reported?.let(setPoints::observe) }

  val feedback = rememberInteractionFeedback()
  val latestState = rememberUpdatedState(state)
  val context = androidx.compose.ui.platform.LocalContext.current
  // The view a navigation asked for, until the list has scrolled to it; and the open more-info.
  var pendingView by remember(urlPath) { mutableStateOf(initialViewPath?.let(::ViewTarget)) }
  // The card a widget tap asked to show, until the list has opened its section and scrolled to it.
  var pendingCard by remember(urlPath) { mutableStateOf<CardTarget?>(null) }
  var moreInfoEntity by remember(urlPath) { mutableStateOf<String?>(null) }
  // A card with several entities, whose details show them together.
  var cardDetails by
    rememberSaveable(urlPath, stateSaver = CardDetailsSaver) { mutableStateOf<CardDetails?>(null) }
  val navigate: (String) -> Unit = navigate@{ path ->
    val dashboard = (latestState.value as? DashboardState.Ready)?.dashboard
    val target = LovelacePath.parse(path)
    when {
      target == null -> Unit
      target.isIn(urlPath) -> {
        pendingView = ViewTarget(target.view)
        return@navigate
      }
      onOpenDashboard(target.dashboardUrlPath, target.view) -> return@navigate
      // The bundled dashboards' `/<their author's dashboard>/view` links.
      session is DemoHaSession && dashboard != null -> {
        val segment = target.view ?: target.dashboard
        if (dashboard.viewIndexOf(segment) != null) {
          pendingView = ViewTarget(segment)
          return@navigate
        }
      }
    }
    openInBrowser(context, resolveAgainstBase(session.baseUrl, path))
  }
  // A launcher widget's tap, opened as the card's own tap would be, over the widget's card.
  val widgetOpen by WidgetOpenRequests.requests.collectAsStateWithLifecycle()
  LaunchedEffect(widgetOpen) {
    val target = widgetOpen ?: return@LaunchedEffect
    val card = target.card
    // The widget's card is on another dashboard: the shell opens that one (and this screen with
    // it), or drops the card when it can't.
    if (card != null && (card.baseUrl != session.baseUrl || card.dashboardUrlPath != urlPath)) {
      return@LaunchedEffect
    }
    when (target) {
      is WidgetOpenRequests.Target.MoreInfo -> moreInfoEntity = target.entityId
      is WidgetOpenRequests.Target.Navigate -> navigate(target.path)
      is WidgetOpenRequests.Target.ShowCard -> Unit
    }
    card?.let { pendingCard = CardTarget(it.card) }
    // Details stay asked for until they are closed: on a cold start this screen is made again once
    // the live session takes over from the saved copy, and would forget them.
    if (target !is WidgetOpenRequests.Target.MoreInfo) WidgetOpenRequests.consume(target)
  }
  val promptScope = rememberCoroutineScope()
  val unlockPrompts =
    remember(unlockSnackbars, promptScope) {
      unlockSnackbars?.let { UnlockPrompts(it, promptScope) }
    }
  val onUnlockState = rememberUpdatedState(onUnlock)
  // Unlocked from the top bar or Settings: a prompt still waiting would replay a stale tap.
  LaunchedEffect(readOnly, unlockPrompts) { if (!readOnly) unlockPrompts?.cancel() }
  val actionDispatcher =
    rememberDashboardActionDispatcher(
      session,
      readOnly = readOnly,
      feedback = feedback,
      stateOf = { id ->
        (latestState.value as? DashboardState.Ready)?.snapshot?.states?.get(id)?.state
      },
      onControl = onControl,
      onNavigate = navigate,
      onMoreInfo = {
        moreInfoEntity = it
        onDetails(it)
      },
      onLocked = { action, replay ->
        val snapshot = (latestState.value as? DashboardState.Ready)?.snapshot
        unlockPrompts?.offer(lockedAction(action, snapshot, replay)) { onUnlockState.value() }
      },
      setPoints = setPoints,
      onFailed = { entityId, failure ->
        val snapshot = (latestState.value as? DashboardState.Ready)?.snapshot
        promptScope.launch {
          unlockSnackbars?.showSnackbar(callFailureMessage(entityId, failure, snapshot))
        }
      },
    )

  CompositionLocalProvider(
    LocalHaActionDispatcher provides actionDispatcher,
    LocalCardDetails provides
      remember(onDetails) {
        { details ->
          details.series.singleOrNull()?.let {
            moreInfoEntity = it.entityId
            onDetails(it.entityId)
          } ?: run { cardDetails = details }
        }
      },
    ee.schimke.ha.rc.LocalHaInputEditing provides (!readOnly && session !is DemoHaSession),
    LocalCardCaptureEpoch provides demoEpoch,
    LocalCustomCardOffers provides true,
    // Cards showing a relative time ("3 h ago") refresh on this tick, not only on new data.
    ee.schimke.ha.rc.LocalRelativeTimeTick provides ee.schimke.ha.rc.rememberRelativeTimeTick(),
  ) {
    // Keep an uncached connection error behind the same grace period as the status strip.
    val visibleState =
      if (connectionPending && state is DashboardState.Error) DashboardState.Loading else state
    when (val s = visibleState) {
      DashboardState.Loading ->
        Box(
          Modifier.fillMaxSize()
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding)
            .padding(24.dp),
        ) {
          CircularProgressIndicator()
        }
      is DashboardState.Error ->
        Box(
          Modifier.fillMaxSize()
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding)
            .padding(24.dp),
        ) {
          Text(s.message, style = MaterialTheme.typography.bodyMedium)
          ReportDrawn()
        }
      is DashboardState.Ready -> {
        val currentOnShown by androidx.compose.runtime.rememberUpdatedState(onShown)
        androidx.compose.runtime.SideEffect { currentOnShown?.invoke(s.dashboard, s.snapshot) }
        val sessionCapture by SessionCaptures.active.collectAsStateWithLifecycle()
        LaunchedEffect(sessionCapture, s.dashboard) {
          withContext(Dispatchers.Default) { sessionCapture?.dashboard(urlPath, s.dashboard) }
        }
        DashboardList(
          dashboard = s.dashboard,
          placeholderSession = session,
          // The dashboard's cameras move on a frame every few seconds; live ones (from a card's
          // long-press sheet) every couple.
          states =
            rememberLiveCameraFrames(
              setPoints.applyTo(s.snapshot),
              remember(s.dashboard) {
                referencedEntities(s.dashboard).filterTo(mutableSetOf()) {
                  it.startsWith("camera.")
                }
              },
              playing = playingCameras(),
            ),
          baseUrl = session.baseUrl,
          dashboardUrlPath = urlPath ?: "",
          onCardLongPress = onCardLongPress,
          onAskAgentAboutSection = onAskAgentAboutSection,
          canPlanCards = canPlanCards,
          contentPadding = contentPadding,
          pendingView = pendingView,
          onViewShown = {
            pendingView = null
            onInitialViewShown()
          },
          pendingCard = pendingCard,
          onCardShown = { pendingCard = null },
        )
      }
    }
  }

  cardDetails?.let { details ->
    val historyUrl = resolveAgainstBase(session.baseUrl, details.historyPath)
    CardDetailsSheet(
      details = details,
      snapshot = reported?.let(setPoints::applyTo) ?: HaSnapshot(),
      loadHistory = session::fetchHistory,
      onEntity = {
        moreInfoEntity = it
        onDetails(it)
      },
      onOpenHistory = historyUrl?.let { url -> { openInBrowser(context, url) } },
      onDismiss = { cardDetails = null },
    )
  }

  // Over the card's details when it was opened from them, and back to them when it closes.
  moreInfoEntity?.let { entityId ->
    val historyUrl = resolveAgainstBase(session.baseUrl, "/history?entity_id=$entityId")
    val ready = state as? DashboardState.Ready
    val pairedCamera =
      remember(ready?.dashboard, entityId) { ready?.dashboard?.let { pairedCamera(it, entityId) } }
    EntityMoreInfoSheet(
      entityId = entityId,
      state = reported?.let(setPoints::applyTo)?.states?.get(entityId),
      loadHistory = { hours -> session.fetchHistory(listOf(entityId), hours)[entityId].orEmpty() },
      onOpenHistory = historyUrl?.let { url -> { openInBrowser(context, url) } },
      onDismiss = {
        moreInfoEntity = null
        (widgetOpen as? WidgetOpenRequests.Target.MoreInfo)?.let(WidgetOpenRequests::consume)
      },
      readOnly = readOnly,
      onAction = actionDispatcher::dispatch,
      temperatureUnit = (state as? DashboardState.Ready)?.snapshot?.temperatureUnit,
      camera = pairedCamera?.let { CameraView(it, ready?.snapshot?.states?.get(it)) },
    )
  }
}

/**
 * A view a navigation asked the list to show; a fresh instance per request, so asking for the same
 * view again scrolls again.
 */
private class ViewTarget(val segment: String?)

/**
 * A card a widget tap asked the list to show, as the dashboard has it; a fresh instance per
 * request, so tapping the same widget again shows it again.
 */
private class CardTarget(val card: CardConfig)

private fun openInBrowser(context: android.content.Context, url: String?) {
  if (url == null) {
    Log.i(TAG, "Nowhere to open a navigation without a Home Assistant URL")
    return
  }
  val intent =
    android.content
      .Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
      .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
  try {
    context.startActivity(intent)
  } catch (e: android.content.ActivityNotFoundException) {
    Log.w(TAG, "No activity found to open $url", e)
  }
}

private const val TAG = "DashboardView"

/** The `entity_picture` of each entity [dashboard]'s cards name, where [snapshot] has one. */
private fun dashboardPictureUrls(dashboard: Dashboard, snapshot: HaSnapshot): List<String> =
  referencedEntities(dashboard).mapNotNull { id ->
    (snapshot.states[id]?.attributes?.get("entity_picture") as? JsonPrimitive)
      ?.contentOrNull
      ?.takeIf { it.isNotBlank() }
  }

/** How long pushed states settle before the dashboard's cached snapshot is rewritten. */
private const val LIVE_SNAPSHOT_SAVE_DEBOUNCE_MS = 5_000L

/** Why a dashboard couldn't be opened, for the person rather than the log. */
internal fun loadProblem(t: Throwable): String =
  when {
    t is ee.schimke.ha.client.UnsupportedDashboardException ||
      (t as? ee.schimke.ha.client.HaCommandException)?.code == "config_not_found" ->
      "This dashboard is put together by Home Assistant's web page, so it can't be opened here. " +
        "Choose another from the title."
    t is ee.schimke.ha.client.HaCommandException -> "Home Assistant said: ${t.reason}"
    else -> "Couldn't reach Home Assistant. It opens as soon as it's back."
  }

private sealed interface DashboardState {
  data object Loading : DashboardState

  data class Error(val message: String) : DashboardState

  data class Ready(val dashboard: Dashboard, val snapshot: HaSnapshot) : DashboardState
}

@Composable
private fun DashboardList(
  dashboard: Dashboard,
  placeholderSession: HaSession,
  states: HaSnapshot,
  baseUrl: String,
  dashboardUrlPath: String,
  onCardLongPress: (card: CardConfig, snapshot: HaSnapshot, section: List<CardConfig>) -> Unit,
  onAskAgentAboutSection: ((view: Int, section: Int, title: String) -> Unit)?,
  canPlanCards: Boolean,
  contentPadding: PaddingValues,
  pendingView: ViewTarget? = null,
  onViewShown: () -> Unit = {},
  pendingCard: CardTarget? = null,
  onCardShown: () -> Unit = {},
  /** A draft ([DashboardPreview]): no card briefs, and nothing in it can be pinned. */
  preview: Boolean = false,
) {
  // The inner card renderers only carry a `(CardConfig) -> Unit`
  // long-press lambda; bind the current snapshot here (DashboardList is
  // the lowest point that holds both) so callers upstairs get the exact
  // frame the user pressed. [renderView] adds the cards of the section pressed in (none outside
  // one), so a widget can be made of the whole section rather than only the card.
  val onLongPress: (CardConfig, List<CardConfig>) -> Unit = { card, section ->
    onCardLongPress(card, states, section)
  }
  // What the cards draw from: the states, and this window's width for `screen` conditions.
  val snapshot = states.inThisWindow()
  val registry = remember { defaultRegistry().withEnhancedShutter() }
  val configured = remember(dashboard) { buildDashboardLayout(dashboard) }
  // Equal until a card or section shows or hides, so what is keyed on it restarts only then.
  val layout = remember(configured, snapshot) { configured.shown(snapshot) }
  val cfg = rememberLayoutConfig()
  val pinStore = LocalTerrazzoGraph.current.pinStore
  val pinScope = rememberCoroutineScope()
  // Long-pressing a section heading plans a placeholder card for this dashboard. Its editor sits at
  // the top of the list, so scroll there: the section pressed may be far down.
  var planningCard by remember(baseUrl, dashboardUrlPath) { mutableStateOf(false) }
  val listState = rememberLazyListState()
  LaunchedEffect(planningCard) { if (planningCard) listState.animateScrollToItem(0) }
  val preferencesStore = LocalTerrazzoGraph.current.preferencesStore
  val useGridLayout by
    preferencesStore.experimentalGridLayout.collectAsStateWithLifecycle(initialValue = false)
  val collapsedMode by
    preferencesStore.collapsedMode.collectAsStateWithLifecycle(initialValue = false)
  // Debug data-visualisation toggles (Settings). Both default off so
  // production renders are untouched; reads are cheap StateFlows.
  val flashOnDataChange by
    preferencesStore.flashOnDataChange.collectAsStateWithLifecycle(initialValue = false)
  val dataGridOverlay by
    preferencesStore.dataGridOverlay.collectAsStateWithLifecycle(initialValue = false)
  val showDesignMisses by
    preferencesStore.showDesignMisses.collectAsStateWithLifecycle(initialValue = false)
  // The card designs the user's settings choose from the design server (off when its URL is empty),
  // preloaded at app start so the first frame plays them; null only while that first read runs.
  val preloadedDesigns = rememberPreloadedCardDesigns()
  // Pull the process-singleton image stack (a Metro AppScope binding —
  // see AppGraph.haImageStack). Coil documents that exactly one
  // DiskCache per directory is safe; the stack owns that single
  // instance, plus the OkHttp client whose bearer / LAN-policy
  // interceptors read the current session through provider lambdas.
  // Falls back to the default Coil singleton in preview / test hosts
  // that don't wire a stack — those paths render the URL-fetch
  // first paint via BitmapLoader but skip the live picture-entity
  // override.
  val context = androidx.compose.ui.platform.LocalContext.current
  val haImageStack = LocalHaImageStack.current
  val imageLoader: ImageLoader =
    haImageStack?.imageLoader
      ?: remember(context) { SingletonImageLoader.get(context.applicationContext) }

  // The readable width for one-column content at this window size (none on a phone).
  val readableCap: Dp? = cfg.maxContentWidth.takeIf { it != Dp.Unspecified }

  val style = LocalThemeStyle.current
  val dark = LocalIsDarkTheme.current
  // Same haTheme each card resolves; computed once here so the
  // section-group surface upstairs and the per-card paint downstairs
  // are derived from a single source.
  // The user's card style brings its own palette (Classic follows the app palette), so section
  // surfaces match the cards drawn on them.
  val cardStyle = LocalCardStyle.current
  val haTheme = remember(style, dark, cardStyle) { cardStyle.cardPalette(style, dark) }

  val background = dashboardBackground()
  val dashboardModifier =
    if (background.isSpecified) Modifier.fillMaxSize().background(background)
    else Modifier.fillMaxSize()
  BoxWithConstraints(modifier = dashboardModifier, contentAlignment = Alignment.TopCenter) {
    // Each sections view is placed with HA's sections-grid rules (shared with the preview
    // harness via [ViewLayout.sectionsGrid]): HA's responsive column gap (8 dp up to a 600 dp
    // window, 32 dp above) as padding either side, columns that fit at HA's 320 dp minimum,
    // clamped to `max_columns` and to the sections' total `column_span`, each section spanning
    // `min(column_span, columns)`. A view whose sections all span the full width reads as one
    // column and takes the readable cap, so a tablet doesn't stretch every card.
    val viewWidthDp = maxWidth.value
    val sectionGrids =
      remember(layout, viewWidthDp, readableCap) {
        layout.views.map { it.sectionsGrid(viewWidthDp, viewWidthDp, readableCap?.value) }
      }
    val singleTrackViews = sectionGrids.map { it.singleTrack }
    // The width each list item gets: the window less the list's gutters and content padding. A
    // one-column section flows its cards into rows at this width before the list lays them out,
    // so each row can be an item of its own (see [renderView]).
    val layoutDirection = LocalLayoutDirection.current
    val listWidth =
      (maxWidth -
          cfg.horizontalGutter * 2 -
          contentPadding.calculateLeftPadding(layoutDirection) -
          contentPadding.calculateRightPadding(layoutDirection))
        .coerceAtLeast(0.dp)

    // The sections the user opened (true) or closed (false) themselves, by view and
    // [SectionLayout.index]. The rest are open, or in collapsed mode only the view's first shown
    // one is. Opening one leaves the others as they are: closing one above it would pull the tapped
    // heading out from under the finger. Emptied when the dashboard changes so we don't carry stale
    // indices across dashboards, but not when a card or section shows or hides. Only consulted by
    // views that render as one column — a view laid out side by side shows everything regardless.
    val setByUser: SnapshotStateMap<Pair<Int, Int>, Boolean> =
      remember(configured, collapsedMode) { mutableStateMapOf() }
    fun openSectionsOf(viewIndex: Int): Set<Int> {
      val sections = layout.views[viewIndex].sections
      return sections
        .filterIndexed { position, section ->
          setByUser[viewIndex to section.index] ?: (!collapsedMode || position == 0)
        }
        .mapTo(mutableSetOf()) { it.index }
    }

    // Hold the cards (briefly, see rememberPreloadedCardDesigns) rather than paint them through
    // their converters and swap to the server's designs a moment later.
    val cardDesigns =
      preloadedDesigns
        ?: run {
          Box(Modifier.fillMaxSize().padding(contentPadding).padding(24.dp)) {
            CircularProgressIndicator()
          }
          return@BoxWithConstraints
        }
    // The cards compose from here on: the launch is fully drawn (`timeToFullDisplayMs`).
    ReportDrawn()
    val cardDesignOverrides by
      LocalTerrazzoGraph.current.cardDesignOverrideStore.overrides.collectAsStateWithLifecycle()
    // Every card's template resolved in the background, top to bottom, so a card scrolling on
    // screen for the first time finds it ready rather than capturing, folding and decoding it on
    // that frame. Snapshot changes don't restart it: they move values, which arrive as bindings.
    // Not in previews: a render harness composes each card on its own and wants no other work.
    val inspecting = androidx.compose.ui.platform.LocalInspectionMode.current
    val warmSnapshot by rememberUpdatedState(snapshot)
    // A card that names its design (`design_id:`) draws from it once the sync keeps it: install
    // each one this device lacks, with the person's design token, so their private `user:`
    // designs come too. Installed, the next start reads it from the cache before the first frame.
    // Keyed on the named set alone: one install landing (a new installed set) mustn't cancel the
    // others mid-download. The installed set is read as each install starts.
    val skinStore = LocalTerrazzoGraph.current.skinStore
    val namedDesigns = remember(configured) { NamedDesigns.namedIn(configured.cardsInOrder()) }
    LaunchedEffect(namedDesigns) {
      if (inspecting || namedDesigns.isEmpty()) return@LaunchedEffect
      NamedDesigns.installMissing(context.applicationContext, preferencesStore, namedDesigns) {
        skinStore.installed.value
      }
    }
    LaunchedEffect(layout, cardDesigns, cardDesignOverrides, style, dark, cardStyle) {
      if (inspecting) return@LaunchedEffect
      warmCardTemplates(
        context.applicationContext,
        layout.cardsInOrder(),
        warmSnapshot,
        cardDesigns,
        cardDesignOverrides,
        style,
        dark,
        registry,
        cardStyle,
      )
    }
    // One view's sections as the list stacks them, with the section [renderView] shows open.
    fun stackedOf(viewIndex: Int, view: ViewLayout = layout.views[viewIndex]) =
      view.stackedSections(
        sectionGrids[viewIndex],
        listWidth = listWidth,
        gutter = cfg.horizontalGutter,
        collapsedMode = collapsedMode && singleTrackViews[viewIndex],
        openSections = openSectionsOf(viewIndex),
        snapshot = snapshot,
        registry = registry,
      )
    fun widthClassOf(card: CardConfig) = registry.cardWidthClass(card, snapshot)
    // The list index of view [viewIndex]'s first item: the placeholder briefs are item 0, and each
    // view before this one adds its own items.
    fun firstItemOf(viewIndex: Int): Int =
      1 +
        (0 until viewIndex).sumOf { i ->
          layout.views[i].itemCount(
            sectionGrids[i],
            compactPerRow = cfg.compactCardsPerRow,
            stackedSections = { view -> stackedOf(i, view) },
            widthClassOf = ::widthClassOf,
          )
        }
    // An opened section's rows join the list on the next composition: wait until the list has laid
    // them out, so what follows sees the items counted by [firstItemOf].
    suspend fun awaitListItems() {
      val items = firstItemOf(layout.views.size)
      withTimeoutOrNull(CARD_LAYOUT_WAIT_MS) {
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it == items }
      }
    }
    // Section [sectionIndex]'s items in the list, from its heading (or first row), or from the row
    // of the [from] card when it is open, to its last row.
    fun itemsOfSection(viewIndex: Int, sectionIndex: Int, from: CardConfig? = null): IntRange {
      val view = layout.views[viewIndex]
      val position = view.sections.indexOfFirst { it.index == sectionIndex }
      val stacked = stackedOf(viewIndex)
      val start =
        firstItemOf(viewIndex) +
          (if (view.header?.card != null) 1 else 0) +
          packAndChunk(view.orphanCards, cfg.compactCardsPerRow, ::widthClassOf).size +
          stacked.take(position).sumOf { it.itemCount }
      val section = stacked[position]
      val row = section.rows.indexOfFirst { row -> row.any { it === from } }
      val skipped = if (row < 0) 0 else row + if (section.heading != null) 1 else 0
      return start + skipped until start + section.itemCount
    }
    val stops = remember(layout, sectionGrids) { layout.sectionStops(sectionGrids) }
    // The list item each stop starts at. The first stop is the top of the dashboard, and a view's
    // first is the view's top: with what sits above it.
    fun stopItems(): List<Int> {
      var viewIndex = -1
      return stops.mapIndexed { index, stop ->
        val opensView = stop.viewIndex != viewIndex
        viewIndex = stop.viewIndex
        when {
          index == 0 -> 0
          opensView -> firstItemOf(viewIndex)
          else -> itemsOfSection(viewIndex, checkNotNull(stop.sectionIndex), stop.heading).first
        }
      }
    }
    var tappedStop by remember(configured) { mutableStateOf<SectionStop?>(null) }
    // The tabs earn their row once there is somewhere to scroll to, and then stay: folding a
    // section away mustn't move the cards up under the finger. Saved, so that coming back to the
    // end of the dashboard finds the list as tall as it was, and the same place in it.
    var scrolls by
      rememberSaveable(configured, viewWidthDp, collapsedMode) { mutableStateOf(false) }
    LaunchedEffect(configured, viewWidthDp, collapsedMode) {
      snapshotFlow { listState.canScrollForward || listState.canScrollBackward }.first { it }
      scrolls = true
    }
    val listScope = rememberCoroutineScope()
    fun goTo(stop: SectionStop) {
      tappedStop = stop
      listScope.launch {
        if (stop.sectionIndex != null) {
          setByUser[stop.viewIndex to stop.sectionIndex] = true
          awaitListItems()
        }
        listState.scrollToStop(stopItems()[stops.indexOf(stop)])
      }
    }
    fun toggleSection(viewIndex: Int, sectionIndex: Int) {
      val opens = sectionIndex !in openSectionsOf(viewIndex)
      setByUser[viewIndex to sectionIndex] = opens
      if (!opens) return
      listScope.launch {
        awaitListItems()
        // Opened where it was tapped. Only when it runs off the screen does its heading go to the
        // top, so what shows is its start.
        val items = itemsOfSection(viewIndex, sectionIndex)
        if (!listState.shows(items.last, whole = true)) listState.animateScrollToItem(items.first)
      }
    }
    // A navigation to one of this dashboard's views: open its first section if all are closed, and
    // scroll to the view's first item.
    LaunchedEffect(pendingView, layout) {
      val target = pendingView ?: return@LaunchedEffect
      val viewIndex = dashboard.viewIndexOf(target.segment)
      if (viewIndex != null && viewIndex in layout.views.indices) {
        tappedStop = null
        if (openSectionsOf(viewIndex).isEmpty())
          layout.views[viewIndex].sections.firstOrNull()?.let {
            setByUser[viewIndex to it.index] = true
          }
        listState.animateScrollToItem(firstItemOf(viewIndex))
      }
      onViewShown()
    }
    // A widget tap on a card of this dashboard: open the card's section if collapsed mode closed
    // it, and scroll to the card's row only when it isn't already on screen. A card no longer on
    // the dashboard (edited since the widget was made) leaves the list where it is.
    LaunchedEffect(pendingCard, layout) {
      val target = pendingCard ?: return@LaunchedEffect
      val place = layout.placeOf(target.card)
      if (place != null) {
        val (viewIndex, sectionIndex) = place
        tappedStop = null
        val view = layout.views[viewIndex]
        val stacks = singleTrackViews[viewIndex]
        if (sectionIndex != null) setByUser[viewIndex to view.sections[sectionIndex].index] = true
        val orphanRows = packAndChunk(view.orphanCards, cfg.compactCardsPerRow, ::widthClassOf)
        val headerItems = if (view.header?.card != null) 1 else 0
        val inView =
          when {
            sectionIndex == null && view.header?.card == target.card -> 0
            sectionIndex == null ->
              headerItems + orphanRows.indexOfFirst { target.card in it.cards }.coerceAtLeast(0)
            // Side by side, the view's sections are one item.
            !stacks -> headerItems + orphanRows.size
            else -> {
              val stacked = stackedOf(viewIndex)
              val section = stacked[sectionIndex]
              val headingItems = if (section.heading != null) 1 else 0
              // A card that is the section's heading, or hidden, is in no row: its heading.
              val row = section.rows.indexOfFirst { target.card in it }
              headerItems +
                orphanRows.size +
                stacked.take(sectionIndex).sumOf { it.itemCount } +
                if (row >= 0) headingItems + row else 0
            }
          }
        val item = firstItemOf(viewIndex) + inView
        awaitListItems()
        // Side by side, the sections are one tall item: on screen at all is enough.
        if (!listState.shows(item, whole = stacks || sectionIndex == null)) {
          listState.animateScrollToItem(item)
        }
      }
      onCardShown()
    }
    CompositionLocalProvider(
      LocalFlashOnDataChange provides flashOnDataChange,
      LocalShowDesignMisses provides showDesignMisses,
      LocalCardDesigns provides cardDesigns,
      LocalCardDesignOverrides provides cardDesignOverrides,
    ) {
      val tabbed = scrolls && stops.size > 1
      val topPadding = contentPadding.calculateTopPadding()
      Column(Modifier.fillMaxSize()) {
        if (tabbed)
          SectionTabs(
            stops = stops,
            items = stopItems(),
            listState = listState,
            tapped = tappedStop,
            onDragged = { tappedStop = null },
            onSelect = ::goTo,
            modifier =
              Modifier.padding(
                start = contentPadding.calculateStartPadding(layoutDirection),
                top = topPadding,
                end = contentPadding.calculateEndPadding(layoutDirection),
              ),
          )
        LazyColumn(
          state = listState,
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .consumeWindowInsets(contentPadding)
              .padding(horizontal = cfg.horizontalGutter),
          contentPadding =
            PaddingValues(
              start = contentPadding.calculateStartPadding(layoutDirection),
              // Under the tabs, which take the top padding themselves.
              top = if (tabbed) 0.dp else topPadding,
              end = contentPadding.calculateEndPadding(layoutDirection),
              bottom = contentPadding.calculateBottomPadding(),
            ),
          // Every item after the first opens with [ItemGap] itself, rather than the list spacing
          // them: a one-column section's items join up with no gap between them.
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          item(key = "local-card-briefs", contentType = "local-card-briefs") {
            if (!preview)
              DashboardPlaceholders(
                session = placeholderSession,
                urlPath = dashboardUrlPath.takeIf { it.isNotEmpty() },
                planning = planningCard,
                onPlanningDone = { planningCard = false },
              )
          }
          layout.views.forEachIndexed { viewIndex, view ->
            val grid = sectionGrids[viewIndex]
            renderView(
              viewIndex = viewIndex,
              view = view,
              grid = grid,
              listWidth = listWidth,
              snapshot = snapshot,
              registry = registry,
              cfg = cfg,
              orphanMaxWidth = readableCap ?: Dp.Infinity,
              useGridLayout = useGridLayout,
              haTheme = haTheme,
              collapsedMode = collapsedMode && grid.singleTrack,
              openSections = openSectionsOf(viewIndex),
              onToggleSection = { sectionIndex -> toggleSection(viewIndex, sectionIndex) },
              baseUrl = baseUrl,
              imageLoader = imageLoader,
              onLongPress = onLongPress,
              pinContext =
                SectionPinContext(
                  baseUrl = baseUrl,
                  dashboardUrlPath = dashboardUrlPath,
                  viewPath = view.viewPath,
                  pinStore = pinStore,
                  onPinAction = { action -> if (!preview) pinScope.launch { action() } },
                  onPlanCard = if (canPlanCards) ({ planningCard = true }) else null,
                  onAskAgent =
                    onAskAgentAboutSection?.let { ask ->
                      { sectionIndex, title -> ask(viewIndex, sectionIndex, title) }
                    },
                ),
            )
          }
        }
      }
    }
    if (dataGridOverlay) {
      DataGridOverlay(
        dashboard = dashboard,
        snapshot = snapshot,
        onClose = { pinScope.launch { preferencesStore.setDataGridOverlay(false) } },
        contentPadding = contentPadding,
      )
    }
  }
}

/**
 * Wraps a `type: sections` group in a Material 3 surface tinted with [HaTheme.sectionBackground].
 * Themes that opt into the M3 elevation stack (`Material3`, `Mushroom`, `Kiosk`) set this distinct
 * from `dashboardBackground`, so each section reads as a grouped container. Flat themes
 * (`TerrazzoHome`, `Minimalist`) set it equal to `dashboardBackground`, so the wrap renders as a
 * no-op and preserves the single-surface HA / matt8707 look.
 */
@Composable
private fun SectionGroupSurface(
  haTheme: HaTheme,
  modifier: Modifier = Modifier,
  shape: RoundedCornerShape = SectionShape,
  contentTop: Dp = 0.dp,
  content: @Composable () -> Unit,
) {
  Surface(color = haTheme.sectionBackground, shape = shape, modifier = modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier.padding(start = 8.dp, top = contentTop, end = 8.dp),
      verticalArrangement = Arrangement.spacedBy(SectionContentGap),
    ) {
      content()
    }
  }
}

private val SectionCorner = 20.dp
private val SectionShape = RoundedCornerShape(SectionCorner)

/** The surface's horizontal padding either side of a section's heading and cards. */
private val SectionInset = 8.dp

/** Between a section's heading and its cards. */
private val SectionContentGap = 4.dp

/** Between the dashboard list's blocks: the placeholder briefs, a header, a row, a section. */
private val ItemGap = 12.dp

/**
 * A one-column section as list items: its heading (null when it shows none) and its cards' rows, as
 * [SectionCardFlow] fills them at the section's width. Hidden cards are in no row.
 */
private class StackedSection(val heading: SectionHeadingModel?, val rows: List<List<CardConfig>>) {
  val itemCount: Int
    get() = (if (heading != null) 1 else 0) + rows.size
}

/**
 * [ViewLayout.sections] of a [SectionsGridLayout.singleTrack] view as [renderView] stacks them in a
 * list [listWidth] wide: those not in [openSections] show only their heading. One with nothing to
 * name it ([SectionLayout.namesItself]) has a heading, to open it with, only in [collapsedMode].
 */
private fun ViewLayout.stackedSections(
  grid: SectionsGridLayout,
  listWidth: Dp,
  gutter: Dp,
  collapsedMode: Boolean,
  openSections: Set<Int>,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
): List<StackedSection> {
  val sectionsPadding = sectionsPadding(grid, gutter)
  val sectionWidth = minOf(listWidth - sectionsPadding * 2, grid.maxWidthDp.dp)
  val cardsWidth = (sectionWidth - SectionInset * 2).coerceAtLeast(0.dp)
  return sections.map { section ->
    val headingModel = resolveSectionHeading(section, section.index)
    val heading = headingModel.takeIf { collapsedMode || section.namesItself }
    val expanded = heading == null || section.index in openSections
    val cards =
      when {
        !expanded -> emptyList()
        heading != null -> headingModel.visibleCards
        else -> section.cards
      }
    val rows =
      SectionCardFlow.rows(
          sectionFlowItems(cards, snapshot, registry),
          cardsWidth.value,
          SectionCardGrid.COLUMN_GAP_DP,
        )
        .map { row -> row.indices.map(cards::get) }
    StackedSection(heading, rows)
  }
}

/**
 * Every card [CardSlot] draws, in the order the dashboard shows them: each view's header, its loose
 * cards, then its sections'.
 */
private fun DashboardLayout.cardsInOrder(): List<CardConfig> = views.flatMap { view ->
  listOfNotNull(view.header?.card) + view.orphanCards + view.sections.flatMap { it.cards }
}

/**
 * Where [card] sits in the dashboard: its view's index, and its section's (null for the view's
 * header and loose cards). The first match, by config: a widget keeps a copy of the card it was
 * made from.
 */
private fun DashboardLayout.placeOf(card: CardConfig): Pair<Int, Int?>? {
  views.forEachIndexed { viewIndex, view ->
    if (view.header?.card == card || card in view.orphanCards) return viewIndex to null
    val sectionIndex = view.sections.indexOfFirst { card in it.cards }
    if (sectionIndex >= 0) return viewIndex to sectionIndex
  }
  return null
}

/**
 * Whether item [index] is on screen, clear of the content padding under the bars: [whole] when all
 * of it must be, else any of it.
 */
private fun androidx.compose.foundation.lazy.LazyListState.shows(
  index: Int,
  whole: Boolean,
): Boolean {
  val info = layoutInfo
  val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
  // Offsets count from the end of the top padding; the bottom padding ends the clear area.
  val end = info.viewportEndOffset - info.afterContentPadding
  return if (whole) item.offset >= 0 && item.offset + item.size <= end
  else item.offset < end && item.offset + item.size > 0
}

/** How long a widget tap waits for an opened section's rows to be laid out before scrolling. */
private const val CARD_LAYOUT_WAIT_MS = 1_000L

/** HA pads the sections wrapper by one column gap either side; the list already has [gutter]. */
private fun sectionsPadding(grid: SectionsGridLayout, gutter: Dp): Dp =
  (grid.horizontalPaddingDp.dp - gutter).coerceAtLeast(0.dp)

/**
 * Emit one view's blocks into the parent [LazyListScope]: the view header's card, then orphan cards
 * (legacy `view.cards`) as a single column, then the sections as [grid] placed them. A
 * [SectionsGridLayout.singleTrack] grid (every section full width — always the case on a phone)
 * stacks the sections, collapsible and with compact cards packed into rows; otherwise one
 * [LovelaceSectionsGrid] item lays them out side by side honouring `column_span`. [useGridLayout]
 * swaps that for the experimental Compose `Grid`, fed the same spans.
 */
private fun LazyListScope.renderView(
  viewIndex: Int,
  view: ViewLayout,
  grid: SectionsGridLayout,
  listWidth: Dp,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  cfg: LayoutConfig,
  orphanMaxWidth: Dp,
  useGridLayout: Boolean,
  haTheme: HaTheme,
  collapsedMode: Boolean,
  openSections: Set<Int>,
  onToggleSection: (Int) -> Unit,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (card: CardConfig, section: List<CardConfig>) -> Unit,
  pinContext: SectionPinContext,
) {
  val viewKey = "v$viewIndex"
  // The header and loose cards sit in no section.
  val onLooseLongPress: (CardConfig) -> Unit = { onLongPress(it, emptyList()) }
  val contentWidth = grid.maxWidthDp.dp
  val sectionsPadding = sectionsPadding(grid, cfg.horizontalGutter)
  val contentModifier =
    Modifier.padding(top = ItemGap)
      .padding(horizontal = sectionsPadding)
      .widthIn(max = contentWidth)
      .fillMaxWidth()

  val header = view.header
  val headerCard = header?.card
  if (headerCard != null) {
    item(key = "$viewKey-header", contentType = "view-header") {
      ViewHeaderCard(
        card = headerCard,
        centered = header.centered,
        snapshot = snapshot,
        registry = registry,
        baseUrl = baseUrl,
        imageLoader = imageLoader,
        onLongPress = onLooseLongPress,
        modifier = contentModifier,
      )
    }
  }

  if (view.orphanCards.isNotEmpty()) {
    cardRows(
      keyPrefix = "$viewKey-orphan",
      cards = view.orphanCards,
      snapshot = snapshot,
      registry = registry,
      compactPerRow = cfg.compactCardsPerRow,
      baseUrl = baseUrl,
      imageLoader = imageLoader,
      onLongPress = onLooseLongPress,
      modifier = Modifier.padding(top = ItemGap).widthIn(max = orphanMaxWidth).fillMaxWidth(),
    )
  }

  if (view.sections.isEmpty()) return

  if (grid.singleTrack) {
    // One column: each section is its heading's item, then one item per row of its cards, drawn as
    // pieces of one [SectionGroupSurface] (rounded only at the section's top and bottom). Not one
    // item per section: every card in it would compose, subcompose its player and measure in the
    // same frame — a dropped frame each time a section scrolled on screen, which prefetch can't
    // spread out. Row by row, the list composes only what comes into view, and prefetches the next
    // row ahead of it.
    val stacked =
      view.stackedSections(
        grid,
        listWidth = listWidth,
        gutter = cfg.horizontalGutter,
        collapsedMode = collapsedMode,
        openSections = openSections,
        snapshot = snapshot,
        registry = registry,
      )
    val pieceModifier = Modifier.padding(horizontal = sectionsPadding).widthIn(max = contentWidth)
    view.sections.forEachIndexed { position, section ->
      val sectionKey = "$viewKey-s${section.index}"
      val pieces = stacked[position]
      val heading = pieces.heading
      val lastPiece = pieces.itemCount - 1
      fun shape(piece: Int) =
        RoundedCornerShape(
          topStart = if (piece == 0) SectionCorner else 0.dp,
          topEnd = if (piece == 0) SectionCorner else 0.dp,
          bottomStart = if (piece == lastPiece) SectionCorner else 0.dp,
          bottomEnd = if (piece == lastPiece) SectionCorner else 0.dp,
        )
      fun Modifier.gapAbove(piece: Int) = if (piece == 0) padding(top = ItemGap) else this
      if (heading != null) {
        item(key = "$sectionKey-heading", contentType = "section-heading") {
          SectionGroupSurface(haTheme, modifier = pieceModifier.gapAbove(0), shape = shape(0)) {
            PinnableSectionHeading(
              title = heading.title,
              icon = heading.icon,
              collapsible = true,
              expanded = section.index in openSections,
              onClick = { onToggleSection(section.index) },
              pinContext = pinContext,
              section = section,
            )
          }
        }
      }
      val firstRowPiece = if (heading != null) 1 else 0
      pieces.rows.forEachIndexed { rowIndex, row ->
        val piece = firstRowPiece + rowIndex
        item(key = "$sectionKey-r$rowIndex", contentType = "section-row") {
          SectionGroupSurface(
            haTheme,
            modifier = pieceModifier.gapAbove(piece),
            shape = shape(piece),
            // The heading's gap to the cards, or the section grid's between rows.
            contentTop =
              when {
                rowIndex > 0 -> SectionCardGrid.ROW_GAP_DP.dp
                heading != null -> SectionContentGap
                else -> 0.dp
              },
          ) {
            SectionCards(
              cards = row,
              snapshot = snapshot,
              registry = registry,
              baseUrl = baseUrl,
              imageLoader = imageLoader,
              onLongPress = { card -> onLongPress(card, section.authoredCards) },
            )
          }
        }
      }
    }
  } else if (useGridLayout) {
    item(key = "$viewKey-grid", contentType = "section-grid") {
      SectionGrid(
        sections = view.sections,
        grid = grid,
        snapshot = snapshot,
        registry = registry,
        haTheme = haTheme,
        baseUrl = baseUrl,
        imageLoader = imageLoader,
        onLongPress = onLongPress,
        pinContext = pinContext,
        modifier = contentModifier,
      )
    }
  } else {
    item(key = "$viewKey-sections", contentType = "sections") {
      LovelaceSectionsGrid(
        grid = grid,
        modifier = contentModifier,
      ) {
        view.sections.forEach { section ->
          SectionColumn(
            section = section,
            snapshot = snapshot,
            registry = registry,
            haTheme = haTheme,
            baseUrl = baseUrl,
            imageLoader = imageLoader,
            onLongPress = { card -> onLongPress(card, section.authoredCards) },
            pinContext = pinContext,
          )
        }
      }
    }
  }
}

/**
 * How many [LazyListScope] items [renderView] emits for this view: its header, its orphan card
 * rows, then each stacked section's heading and card rows ([stackedSections]) in a single track, or
 * one item for the side-by-side grid.
 */
private fun ViewLayout.itemCount(
  grid: SectionsGridLayout,
  compactPerRow: Int,
  stackedSections: (ViewLayout) -> List<StackedSection>,
  widthClassOf: (CardConfig) -> CardWidthClass,
): Int {
  val header = if (header?.card != null) 1 else 0
  val orphans =
    if (orphanCards.isEmpty()) 0 else packAndChunk(orphanCards, compactPerRow, widthClassOf).size
  val sections =
    when {
      sections.isEmpty() -> 0
      grid.singleTrack -> stackedSections(this).sumOf { it.itemCount }
      else -> 1
    }
  return header + orphans + sections
}

/**
 * A sections view's header card (HA's `hui-view-header`): at most
 * [SectionsGrid.HEADER_MAX_WIDTH_DP] wide, centred unless the header's `layout` is `start`.
 */
@Composable
private fun ViewHeaderCard(
  card: CardConfig,
  centered: Boolean,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (CardConfig) -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier.padding(top = 8.dp),
    contentAlignment = if (centered) Alignment.TopCenter else Alignment.TopStart,
  ) {
    key(card) {
      CardSlot(
        card = card,
        snapshot = snapshot,
        registry = registry,
        baseUrl = baseUrl,
        imageLoader = imageLoader,
        onLongPress = onLongPress,
        modifier = Modifier.widthIn(max = SectionsGrid.HEADER_MAX_WIDTH_DP.dp).fillMaxWidth(),
      )
    }
  }
}

/**
 * Heading for a section title. Shared between single-column and wide layouts. In single-column mode
 * the heading also acts as the tap target that toggles the section open and shows a chevron
 * reflecting the current state. A long press runs [onLongClick] (planning a placeholder card) when
 * one is given. It looks as a title heading card further down the section does, [icon] and size
 * alike, as both name what follows them.
 */
@Composable
internal fun SectionHeading(
  title: String,
  icon: String? = null,
  collapsible: Boolean = false,
  expanded: Boolean = true,
  onClick: () -> Unit = {},
  onLongClick: (() -> Unit)? = null,
  onLongClickLabel: String = "Plan a card",
  trailing: @Composable (() -> Unit)? = null,
) {
  val haptics = LocalHapticFeedback.current
  val rowModifier =
    Modifier.fillMaxWidth().padding(top = 4.dp).let {
      when {
        onLongClick != null ->
          it.combinedClickable(
            onClickLabel = if (collapsible) (if (expanded) "Collapse" else "Expand") else null,
            onLongClickLabel = onLongClickLabel,
            onLongClick = {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              onLongClick()
            },
            onClick = { if (collapsible) onClick() },
          )
        collapsible -> it.clickable(onClick = onClick)
        else -> it
      }
    }
  // The card style's heading face (Rugged Digital's G-SPOT lettering), so the dashboard's own
  // section headings read as one face with the heading cards under them.
  val headingFont = sectionHeadingFont()
  Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
    remember(icon) { HaIconMap.mdi(icon) }
      ?.let {
        Icon(
          imageVector = it,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.padding(end = 8.dp).size(20.dp),
        )
      }
    val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium)
    Text(
      text = title,
      style = headingFont?.let { style.copy(fontFamily = it) } ?: style,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1f),
    )
    if (collapsible) {
      Icon(
        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
        contentDescription = if (expanded) "Collapse $title" else "Expand $title",
        tint = MaterialTheme.colorScheme.onSurface,
      )
    }
    trailing?.invoke()
  }
}

/**
 * The face the active card style sets headings in, as a Compose family: its heading font
 * ([HaUberTheme.headingFont]) once the card font cache holds it, else its Google font, or null for
 * a style that has neither.
 */
@Composable
private fun sectionHeadingFont(): androidx.compose.ui.text.font.FontFamily? {
  val cardStyle = LocalCardStyle.current
  val name = cardStyle.headingFont ?: return cardStyle.googleFontFamily()
  val context = androidx.compose.ui.platform.LocalContext.current
  // The font cache's faces: a heading font that arrives with the design sync draws in.
  val faces by ee.schimke.ha.rc.HaFontLibrary.faces.collectAsStateWithLifecycle()
  return remember(name, faces) {
    ee.schimke.ha.rc.HaFonts.typeface(context, name)?.let {
      androidx.compose.ui.text.font.FontFamily(it)
    } ?: cardStyle.googleFontFamily()
  }
}

/**
 * Context plumbed from [DashboardList] down through every section renderer. Carries enough to
 * compute a stable pin key ([PinStore.sectionKey]) and to dispatch pin/unpin coroutines, plus
 * [onPlanCard], which a long press on a section heading runs to plan a placeholder card (while an
 * agent is connected).
 */
private data class SectionPinContext(
  val baseUrl: String,
  val dashboardUrlPath: String,
  val viewPath: String,
  val pinStore: PinStore,
  val onPinAction: (suspend () -> Unit) -> Unit,
  /** Plan a placeholder card in this view, or null when it isn't offered. */
  val onPlanCard: (() -> Unit)?,
  /** Start an agent session about one section of this view: its index and title. */
  val onAskAgent: ((sectionIndex: Int, title: String) -> Unit)? = null,
)

/**
 * [SectionHeading] plus a pin/unpin toggle. Stable key derives from the section's position in the
 * dashboard so the same section keeps the same key across cold launches; unpin → re-pin is a no-op
 * for downstream slot references.
 */
@Composable
private fun PinnableSectionHeading(
  title: String,
  pinContext: SectionPinContext,
  section: SectionLayout,
  icon: String? = null,
  collapsible: Boolean = false,
  expanded: Boolean = true,
  onClick: () -> Unit = {},
) {
  val key =
    remember(pinContext, section.index) {
      PinStore.sectionKey(
        baseUrl = pinContext.baseUrl,
        dashboardUrlPath = pinContext.dashboardUrlPath,
        viewPath = pinContext.viewPath,
        sectionIndex = section.index,
      )
    }
  val isPinned by
    pinContext.pinStore.isSectionPinned(key).collectAsStateWithLifecycle(initialValue = false)
  // A long press offers what a section can start: an agent session about it, or a planned card.
  var menu by remember { mutableStateOf(false) }
  val askAgent = pinContext.onAskAgent
  val planCard = pinContext.onPlanCard
  SectionHeading(
    title = title,
    icon = icon,
    collapsible = collapsible,
    expanded = expanded,
    onClick = onClick,
    onLongClick = if (askAgent == null) planCard else ({ menu = true }),
    onLongClickLabel = if (askAgent == null) "Plan a card" else "Section actions",
    trailing = {
      if (askAgent != null)
        androidx.compose.material3.DropdownMenu(
          expanded = menu,
          onDismissRequest = { menu = false },
        ) {
          androidx.compose.material3.DropdownMenuItem(
            text = { Text("Ask your agent") },
            onClick = {
              menu = false
              askAgent(section.index, title)
            },
          )
          if (planCard != null)
            androidx.compose.material3.DropdownMenuItem(
              text = { Text("Plan a card") },
              onClick = {
                menu = false
                planCard()
              },
            )
        }
      IconButton(
        onClick = {
          pinContext.onPinAction {
            if (isPinned) {
              pinContext.pinStore.unpinSection(key)
            } else {
              pinContext.pinStore.pinSection(
                MobilePinnedSection(
                  key = key,
                  baseUrl = pinContext.baseUrl,
                  dashboardUrlPath = pinContext.dashboardUrlPath,
                  viewPath = pinContext.viewPath,
                  sectionIndex = section.index,
                  title = title,
                  cards = section.authoredCards.map { it.toPinnedData() },
                ),
              )
            }
          }
        },
      ) {
        Icon(
          imageVector = if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
          contentDescription = if (isPinned) "Unpin section from Wear" else "Pin section to Wear",
          tint = MaterialTheme.colorScheme.onSurface,
        )
      }
    },
  )
}

/**
 * Capture a [CardConfig] into the pin store's neutral [PinnedCardData] shape. Title and primary
 * entity are pulled from the same JSON keys `MobileWearSyncManager.toSummary` uses so the wear-side
 * rendering is consistent with what the live publish path produces.
 */
internal fun CardConfig.toPinnedData(): PinnedCardData {
  val raw = this.raw
  val title =
    raw["title"]?.primitiveOrNull?.contentOrNull
      ?: raw["heading"]?.primitiveOrNull?.contentOrNull
      ?: raw["name"]?.primitiveOrNull?.contentOrNull
      ?: this.type
  val primary =
    raw["entity"]?.primitiveOrNull?.contentOrNull
      ?: raw["entities"]?.arrayOrNull?.firstOrNull()?.let {
        (it as? JsonPrimitive)?.contentOrNull
          ?: (it as? JsonObject)?.get("entity")?.primitiveOrNull?.contentOrNull
      }
      ?: ""
  return PinnedCardData(
    type = this.type,
    title = title,
    primaryEntity = primary,
    rawJson = pinJson.encodeToString(JsonObject.serializer(), raw),
  )
}

private val pinJson = Json { ignoreUnknownKeys = true }

/**
 * Experimental wide-mode layout: the sections in one Compose 1.11 [Grid] with the same column count
 * and spans [SectionsGrid] computed, left to the `Grid`'s own auto-placement. Per-cell content is
 * the same [SectionColumn] [LovelaceSectionsGrid] uses, so any difference is the layout policy
 * itself, not a different cell renderer.
 *
 * Implicit row tracks default to `GridTrackSize.Auto`, so each row sizes to its tallest section.
 */
@Composable
private fun SectionGrid(
  sections: List<SectionLayout>,
  grid: SectionsGridLayout,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  haTheme: HaTheme,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (card: CardConfig, section: List<CardConfig>) -> Unit,
  pinContext: SectionPinContext,
  modifier: Modifier = Modifier,
) {
  Grid(
    modifier = modifier,
    config = {
      repeat(grid.columnCount) { column(1.fr) }
      gap(row = grid.rowGapDp.dp, column = grid.columnGapDp.dp)
    },
  ) {
    sections.forEachIndexed { position, section ->
      val placement = grid.placements[position]
      SectionColumn(
        section = section,
        snapshot = snapshot,
        registry = registry,
        haTheme = haTheme,
        baseUrl = baseUrl,
        imageLoader = imageLoader,
        onLongPress = { card -> onLongPress(card, section.authoredCards) },
        pinContext = pinContext,
        modifier =
          Modifier.gridItem(rowSpan = placement.rowSpan, columnSpan = placement.columnSpan),
      )
    }
  }
}

@Composable
private fun SectionColumn(
  section: SectionLayout,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  haTheme: HaTheme,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (CardConfig) -> Unit,
  pinContext: SectionPinContext,
  modifier: Modifier = Modifier,
) {
  SectionGroupSurface(haTheme = haTheme, modifier = modifier) {
    section.title?.let {
      PinnableSectionHeading(
        title = it,
        pinContext = pinContext,
        section = section,
      )
    }
    SectionCards(
      cards = section.cards,
      snapshot = snapshot,
      registry = registry,
      baseUrl = baseUrl,
      imageLoader = imageLoader,
      onLongPress = onLongPress,
    )
  }
}

/**
 * One section's cards in HA's order, laid out by their own designs' sizes
 * ([LovelaceSectionCardFlow], shared with the preview harness; design principle 9): rows fill in
 * authored order while every card keeps its minimum width, and re-flow when the section's width
 * changes. Each card is measured at exactly its share of the row, so its converter picks the
 * matching width tier.
 */
@Composable
private fun SectionCards(
  cards: List<CardConfig>,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (CardConfig) -> Unit,
) {
  val items = remember(cards, snapshot, registry) { sectionFlowItems(cards, snapshot, registry) }
  LovelaceSectionCardFlow(items = items, modifier = Modifier.fillMaxWidth()) {
    cards.forEach { card ->
      // Key by the card config so each slot's hosted player is tied
      // to its card identity, not its position in the section — a
      // reused slot must not keep a previous card's player state.
      key(card) {
        // No `height(...)` — `CachedCardPreview`'s Compose
        // Multiplatform player lays the document out as Compose
        // nodes, so the slot wraps to the card's actual rendered
        // height instead of pinning per-card via `naturalHeightDp`.
        CardSlot(
          card = card,
          snapshot = snapshot,
          registry = registry,
          baseUrl = baseUrl,
          imageLoader = imageLoader,
          onLongPress = onLongPress,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }
}

/**
 * Emit packed rows for [cards] into the parent [LazyListScope]. Consecutive
 * [CardWidthClass.Compact] cards group into rows of [compactPerRow]; full-width cards stand alone.
 */
private fun LazyListScope.cardRows(
  keyPrefix: String,
  cards: List<CardConfig>,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  compactPerRow: Int,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (CardConfig) -> Unit,
  modifier: Modifier = Modifier,
) {
  val rows = packAndChunk(cards, compactPerRow) { c -> registry.cardWidthClass(c, snapshot) }
  rows.forEachIndexed { rowIndex, row ->
    item(key = "$keyPrefix-r$rowIndex", contentType = "card-row") {
      CardRow(row, snapshot, registry, baseUrl, imageLoader, onLongPress, modifier)
    }
  }
}

/**
 * One LazyColumn item — either a single full-width card or a row of 2..N compact cards sharing the
 * row equally. The Row sizes itself to the tallest child via Compose's intrinsic measurement; each
 * card's adaptive player wraps to its document's content size, so a row of mixed card types renders
 * as tall as the tallest card with no per-row pinning needed.
 */
@Composable
private fun CardRow(
  row: DashboardRow,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (CardConfig) -> Unit,
  modifier: Modifier = Modifier.fillMaxWidth(),
) {
  Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    row.cards.forEach { card ->
      // Key by the card config so a slot never inherits an
      // unrelated card's hosted player when repacking shifts cards
      // between rows (e.g. a width-class change re-chunks the row).
      // Without it the reused player would keep the prior
      // card's view — the same staleness seen on dashboard switch.
      key(card) {
        CardSlot(
          card = card,
          snapshot = snapshot,
          registry = registry,
          baseUrl = baseUrl,
          imageLoader = imageLoader,
          onLongPress = onLongPress,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

/** Read-only dashboard rendering for the designer, independent of native launcher support. */
@Composable
internal fun StudioCardPreview(session: HaSession, card: CardConfig, snapshot: HaSnapshot) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val registry = remember { defaultRegistry().withEnhancedShutter() }
  val imageLoader =
    LocalHaImageStack.current?.imageLoader
      ?: remember(context) { SingletonImageLoader.get(context.applicationContext) }
  CompositionLocalProvider(
    LocalHaActionDispatcher provides ee.schimke.ha.rc.NoOpHaActionDispatcher,
  ) {
    CardSlot(
      card,
      snapshot,
      registry,
      session.baseUrl,
      imageLoader,
      {},
      Modifier.fillMaxWidth().semantics { contentDescription = "Current card preview" },
    )
  }
}

/**
 * [StudioCardPreview] with what the dashboard puts around its cards: the user's per-card style
 * overrides and the preloaded server designs. Screens outside [DashboardViewScreen] that promise
 * the card "as the dashboard draws it" (history, the style sheet) use this so a card with a style
 * of its own doesn't fall back to the dashboard-wide style.
 */
@Composable
internal fun DashboardCardPreview(session: HaSession, card: CardConfig, snapshot: HaSnapshot) {
  val alone = remember(card) { Dashboard(views = listOf(View(cards = listOf(card)))) }
  val shown = rememberWithCardData(session, alone, snapshot)
  val overrides by
    LocalTerrazzoGraph.current.cardDesignOverrideStore.overrides.collectAsStateWithLifecycle()
  val designs = rememberPreloadedCardDesigns() ?: CardDesigns()
  CompositionLocalProvider(
    LocalCardDesigns provides designs,
    LocalCardDesignOverrides provides overrides,
  ) {
    StudioCardPreview(session, card, shown)
  }
}

/**
 * [snapshot] with what [dashboard]'s own cards draw besides states ([HaSession.loadCardData]): a
 * draft's weather card has a forecast the saved dashboard never asked for. It is read again when a
 * list on the dashboard changes, and every [CARD_DATA_REFRESH].
 */
@Composable
internal fun rememberWithCardData(
  session: HaSession,
  dashboard: Dashboard,
  snapshot: HaSnapshot,
): HaSnapshot {
  val states by rememberUpdatedState(snapshot.states)
  // Statistics are shown in their entities' units, so they wait for the states.
  val ready = snapshot.states.isNotEmpty()
  // A list's entity changes state with what is on it; the rest changes without one.
  val lists = remember(dashboard) { listRequests(dashboard).entityIds }
  val data by
    produceState(HaSnapshot(), session, dashboard, ready, lists.map { snapshot.states[it] }) {
      while (ready) {
        // Data that can't be read again stays as it was.
        value = value.withCardData(session.loadCardData(dashboard, states))
        delay(CARD_DATA_REFRESH)
      }
    }
  return remember(snapshot, data) { snapshot.withCardData(data) }
}

private val CARD_DATA_REFRESH = 5.minutes

/**
 * [dashboard] as [DashboardViewScreen] would show it, for a draft that isn't saved: the same
 * sections, rows, card styles and server designs. Sections fold, but no tap reaches the home.
 */
@Composable
internal fun DashboardPreview(
  session: HaSession,
  dashboard: Dashboard,
  snapshot: HaSnapshot,
  contentPadding: PaddingValues,
) {
  val shown = rememberWithCardData(session, dashboard, snapshot)
  CompositionLocalProvider(
    LocalHaActionDispatcher provides ee.schimke.ha.rc.NoOpHaActionDispatcher,
    ee.schimke.ha.rc.LocalHaInputEditing provides false,
    ee.schimke.ha.rc.LocalRelativeTimeTick provides ee.schimke.ha.rc.rememberRelativeTimeTick(),
  ) {
    DashboardList(
      dashboard = dashboard,
      placeholderSession = session,
      states = shown,
      baseUrl = session.baseUrl,
      dashboardUrlPath = "",
      onCardLongPress = { _, _, _ -> },
      onAskAgentAboutSection = null,
      canPlanCards = false,
      contentPadding = contentPadding,
      preview = true,
    )
  }
}

/**
 * A card the chat shows with working controls (`show_controls`,
 * docs/architecture/assist-rich-ui.md): drawn as the dashboard draws it, with the person's per-card
 * styles and the preloaded designs, and its taps run through [dispatcher], as the dashboard's own
 * are (locked controls refused alike).
 */
@Composable
internal fun ChatControlCard(
  session: HaSession,
  card: CardConfig,
  snapshot: HaSnapshot,
  dispatcher: ee.schimke.ha.rc.HaActionDispatcher,
  modifier: Modifier = Modifier,
) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val registry = remember { defaultRegistry().withEnhancedShutter() }
  val imageLoader =
    LocalHaImageStack.current?.imageLoader
      ?: remember(context) { SingletonImageLoader.get(context.applicationContext) }
  val overrides by
    LocalTerrazzoGraph.current.cardDesignOverrideStore.overrides.collectAsStateWithLifecycle()
  val designs = rememberPreloadedCardDesigns() ?: CardDesigns()
  CompositionLocalProvider(
    LocalCardDesigns provides designs,
    LocalCardDesignOverrides provides overrides,
    LocalHaActionDispatcher provides dispatcher,
  ) {
    CardSlot(card, snapshot, registry, session.baseUrl, imageLoader, {}, modifier.fillMaxWidth())
  }
}

/**
 * Opens a card's details, for the taps its drawing doesn't take ([rememberCardTap]). Null where a
 * card is only shown (a preview, its own history), and then those taps do nothing.
 */
internal val LocalCardDetails = staticCompositionLocalOf<((CardDetails) -> Unit)?> { null }

/**
 * One card. A custom card no converter draws shows the design of it this home made, once the person
 * approved it ([CustomCard]); a custom card inside a stack is drawn with its stack, so it doesn't.
 */
@Composable
private fun CardSlot(
  card: CardConfig,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (CardConfig) -> Unit,
  modifier: Modifier = Modifier,
) {
  val customCards = LocalCustomCards.current
  if (customCards == null || !isUnknownCustomCard(card, registry)) {
    ConvertedCardSlot(card, snapshot, registry, baseUrl, imageLoader, onLongPress, modifier)
    return
  }
  val context = androidx.compose.ui.platform.LocalContext.current
  val bitmapLoader =
    remember(context, baseUrl, imageLoader) {
      CoilBitmapLoader(context.applicationContext, imageLoader = imageLoader, baseUrl = baseUrl)
    }
  val plain: @Composable () -> Unit = {
    ConvertedCardSlot(
      card,
      snapshot,
      registry,
      baseUrl,
      imageLoader,
      onLongPress,
      Modifier.fillMaxWidth(),
    )
  }
  CustomCard(
    card,
    LocalIsDarkTheme.current,
    customCards,
    offers = LocalCustomCardOffers.current,
    modifier = modifier,
    draw = { design ->
      val tap = cardSlotTap(card, snapshot)
      Box(
        Modifier.fillMaxWidth()
          .semantics(mergeDescendants = true) { contentDescription = "dashboard-card:${card.type}" }
          .longPressBeforeChild { onLongPress(card) }
          .then(tap.modifier),
      ) {
        AdaptedCard(design, snapshot, bitmapLoader, plain)
        with(tap) { Ripple() }
      }
    },
    sample = { AdaptedCardSample(it, snapshot, bitmapLoader) },
    plain = plain,
  )
}

/** What a tap on [card] does where its drawing has nothing to press. */
@Composable
private fun cardSlotTap(card: CardConfig, snapshot: HaSnapshot): CardTapTarget {
  val showDetails = LocalCardDetails.current
  val dispatcher = LocalHaActionDispatcher.current
  return rememberCardTap(
    card,
    snapshot,
    onRun = if (showDetails == null) null else dispatcher::dispatch,
    onShow = showDetails,
  )
}

@Composable
private fun ConvertedCardSlot(
  card: CardConfig,
  snapshot: HaSnapshot,
  registry: ee.schimke.ha.rc.CardRegistry,
  baseUrl: String?,
  imageLoader: ImageLoader,
  onLongPress: (CardConfig) -> Unit,
  modifier: Modifier = Modifier,
) {
  val style = LocalThemeStyle.current
  val dark = LocalIsDarkTheme.current
  val captureEpoch = LocalCardCaptureEpoch.current
  val debugBorders = LocalRcDebugBorders.current
  // Debug flash-on-change: fingerprint the entity states this card
  // renders so the slot can flash when any of them move. Refs are
  // resolved once per card; the signature is only built when the
  // feature is on, so production pays a single set computation.
  val flashOnChange = LocalFlashOnDataChange.current
  val flashRefs = remember(card) { referencedEntities(card) }
  val flashSignature = if (flashOnChange) cardStateSignature(snapshot, flashRefs) else null
  // The document's paint colours are baked at capture; re-encode when
  // theme flips. Snapshot is deliberately NOT in the cache key —
  // entity values flow into the running player by named binding
  // (see LiveValues in rc-components). [captureEpoch] is the
  // exception: hosts that mutate state out-of-band (demo mode taps)
  // bump it to force a re-encode on the next composition.
  // The user's card style, unless they gave this card, or every card of its type, its own.
  val override = LocalCardDesignOverrides.current.forCard(card)
  val cardStyle = override?.cardStyle?.let(HaUberTheme::byId) ?: LocalCardStyle.current
  val haTheme = remember(style, dark, cardStyle) { cardStyle.cardPalette(style, dark) }
  // Markdown templates are evaluated in-process and baked into the
  // document (full markdown fidelity), so unlike entity state they DO
  // belong in the cache key: when the rendered text changes, the key
  // changes and the card re-encodes. Empty for non-template cards, so
  // their keys stay stable.
  val templateValues =
    remember(card, snapshot) {
      TemplateBindings.cardTemplates(card).associate {
        it.key to JinjaTemplate.render(it.template, snapshot)
      }
    }
  // Cards whose live content is baked rather than bound (forecast strips,
  // history sparklines, to-do/calendar/logbook lists, arc fills) advertise a
  // data signature; folding it into the cache key re-encodes the document when
  // that content moves. Null for binding-backed cards, whose key stays stable
  // while named-binding pushes carry the updates (see CachedCardPreview).
  // `liveBindings` is the inverse flag: a re-encode card skips the push so its
  // per-card-formatted bake isn't clobbered by a raw value.
  // A relative-time label ("3 h ago") is in the signature too; the tick re-reads it as the clock
  // moves. Zero (never changing) for cards that show no relative time.
  val tickEntities = remember(card) { ee.schimke.ha.rc.cardEntityIds(card) }
  val relativeTimeTick = ee.schimke.ha.rc.relativeTimeTickFor(tickEntities, snapshot)
  val dataSignature =
    remember(card, snapshot, relativeTimeTick) { registry.cardDataSignature(card, snapshot) }
  // Glyphs that follow an entity's state beyond on/off (a sun's day / night icon, an alarm panel's
  // armed / disarmed shield) are baked, so they re-encode the card when they change. Values still
  // arrive as bindings: this joins the key without turning `liveBindings` off.
  val iconSignature = remember(card, snapshot) { cardIconSignature(card, snapshot) }
  // A conditional showing or hiding changes what the card draws (and how a grid lays out its
  // cells), so it re-encodes the card too, with bindings still on.
  val visibilitySignature = remember(card, snapshot) { cardVisibilitySignature(card, snapshot) }
  val cacheKey =
    remember(
      card,
      style,
      dark,
      cardStyle,
      captureEpoch,
      templateValues,
      dataSignature,
      iconSignature,
      visibilitySignature,
    ) {
      CardSlotCacheKey(
        card,
        style,
        dark,
        cardStyle.id,
        captureEpoch,
        templateValues,
        dataSignature,
        iconSignature,
        visibilitySignature,
      )
    }
  val context = androidx.compose.ui.platform.LocalContext.current
  // Templatable cards render from the design server's design for this card's key once it is cached
  // (fetched by key if the manifest lacks it), and through their converter until then. The card's
  // generation properties key the template, so value-only snapshot changes keep the same document
  // and arrive as bindings.
  val cardDesigns = LocalCardDesigns.current
  // A conditional or entity-filter card renders as the card it currently shows.
  val designCard = CardDesignTemplates.designCard(card, snapshot, registry)
  val designShape =
    registry.converterFor(designCard.type)?.framedDesignProperties(designCard, snapshot)
  val template =
    remember(designCard, designShape, cardDesigns, style, dark, cardStyle, override) {
      harcTrace(HarcTraceSections.CARD_TEMPLATE) {
        cardTemplateFor(
          context,
          designCard,
          snapshot,
          cardDesigns,
          style,
          dark,
          registry,
          cardStyle,
          variant = override?.variant,
          designId = NamedDesigns.designId(card, override),
          selectedCard = NamedDesigns.selectedCard(card),
        )
      }
    }
  // A card with no template draws through its converter, or not at all: count which, once per card.
  val cardUsage = LocalTerrazzoGraph.current.cardUsage
  LaunchedEffect(designCard, template == null, cardStyle) {
    if (template == null) {
      cardUsage.record(
        designCard,
        cardType = designCard.type,
        variant = ee.schimke.ha.design.DesignKey.DEFAULT_VARIANT,
        style = cardStyle.id,
        source =
          if (registry.converterFor(designCard.type) == null)
            ee.schimke.ha.client.design.UsageSource.Unsupported
          else ee.schimke.ha.client.design.UsageSource.Converter,
      )
    }
  }
  val bitmapLoader =
    remember(context, baseUrl, imageLoader) {
      CoilBitmapLoader(context.applicationContext, imageLoader = imageLoader, baseUrl = baseUrl)
    }
  val namedDesign = NamedDesigns.designId(card, override)
  val capture =
    rememberCardCapture(
      card = card,
      snapshot = snapshot,
      source = if (template != null) CaptureSources.DESIGN else CaptureSources.CONVERTER,
      bindings = dataSignature == null || template != null,
      style = style.name,
      dark = dark,
      cardStyle = cardStyle.id,
      designId = namedDesign,
      designVariant = override?.variant ?: cardDesigns?.variant,
      fallback =
        namedDesign
          ?.takeIf { template == null }
          ?.let { NamedDesigns.misses.value[it] ?: "it has no entry for this card" },
      designs = { SessionCaptures.designs(namedDesign, cardDesigns) },
    )
  val tap = cardSlotTap(card, snapshot)
  Box(
    modifier =
      modifier
        .then(capture.modifier)
        // Stable semantics tag so uiautomator / Compose tests can
        // address card slots by content-description without
        // depending on the (potentially user-localised) card name.
        .semantics(mergeDescendants = true) { contentDescription = "dashboard-card:${card.type}" }
        // longPressBeforeChild — listens on the Initial pass so it
        // fires even though the player's pointer-input consumes
        // events on the Main pass for in-document click regions.
        .longPressBeforeChild { onLongPress(card) }
        // What the card's drawing has nothing to press for.
        .then(tap.modifier)
        .let {
          if (debugBorders) {
            it.border(1.dp, androidx.compose.ui.graphics.Color(0xFFD32F2F))
          } else it
        },
  ) {
    CachedCardPreview(
      cacheKey = cacheKey,
      profile = androidXExperimentalWrap,
      card = card,
      snapshot = snapshot,
      liveBindings = dataSignature == null,
      bitmapLoader = bitmapLoader,
      template = template,
      onDocument = capture.onDocument,
      rebuildReason = ::cardSlotRebuildReason,
      // A camera's new frame or rotated token loads in place: the capture names pictures by entity.
      stablePictures = true,
    ) {
      ProvideCardRegistry(registry) {
        ProvideCardStyle(cardStyle, haTheme, dark) {
          // A tap on a select opens its details, whose controls pick the option.
          CompositionLocalProvider(LocalHostPicksOptions provides true) {
            RenderChild(
              card,
              StablePictures.snapshot(card, snapshot),
              RemoteModifier.fillMaxWidth(),
            )
          }
        }
      }
    }
    with(tap) { Ripple() }
    if (flashSignature != null) {
      CardChangeFlash(flashSignature)
    }
    val cameras = remember(card) { cameraEntities(card) }
    if (cameras.isNotEmpty()) {
      val live by LiveCameras.live.collectAsStateWithLifecycle()
      val playing = playingCameras()
      if (cameras.any { it in live || it in playing }) {
        LiveCameraDot(Modifier.align(Alignment.TopEnd))
      }
      val liveView = remember(card) { liveViewCameras(card) }
      PlayIntoPictures(
        remember(cameras, liveView, live) { liveView + (cameras intersect live.keys) },
      )
      LiveVideoProblem(cameras, Modifier.align(Alignment.TopStart).padding(end = 24.dp))
    }
    // A card that names a design but drew its plain look, to diagnostics (when they're on).
    if (template == null) {
      val namedId = NamedDesigns.designId(card, override)
      if (namedId != null) {
        LaunchedEffect(namedId, card.type) { DesignDiagnostics.fallback(namedId, card.type) }
      }
    }
    // Settings → Developer → "Say why a card design isn't drawn" (or debug borders): a card whose
    // chosen design isn't drawn says why, rather than falling back to its converter silently.
    if ((LocalShowDesignMisses.current || debugBorders) && template == null) {
      val namedId = NamedDesigns.designId(card, override)
      val misses by NamedDesigns.misses.collectAsStateWithLifecycle()
      namedId
        ?.let { misses[it] }
        ?.let {
          androidx.compose.material3.Text(
            it,
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = androidx.compose.ui.graphics.Color(0xFFD32F2F),
            modifier =
              Modifier.align(Alignment.BottomStart)
                .background(androidx.compose.ui.graphics.Color(0xE6FFFFFF))
                .padding(4.dp),
          )
        }
    }
  }
}

/**
 * The mark of a card whose camera is live: a small dot in the corner, pulsing gently, so it reads
 * as "updating" without drawing the eye away from the picture.
 */
@Composable
private fun LiveCameraDot(modifier: Modifier = Modifier) {
  val pulse = rememberInfiniteTransition(label = "live-camera")
  val alpha by
    pulse.animateFloat(
      initialValue = 1f,
      targetValue = 0.35f,
      animationSpec = infiniteRepeatable(tween(durationMillis = 1_000), RepeatMode.Reverse),
      label = "live-camera-alpha",
    )
  Box(
    modifier
      .padding(10.dp)
      .size(8.dp)
      .graphicsLayer { this.alpha = alpha }
      .background(MaterialTheme.colorScheme.error, CircleShape)
      .semantics { contentDescription = "Live camera" },
  )
}

/**
 * Which part of a card slot's key moved, for `CardRebuilds`: the live-data parts by name (a
 * re-encode signature, a state glyph, a conditional, a Jinja template), else the user's own change
 * (config, theme, a demo tap's epoch).
 */
internal fun cardSlotRebuildReason(previous: Any, next: Any): String {
  val a = previous as? CardSlotCacheKey ?: return CardRebuilds.REASON_KEY
  val b = next as? CardSlotCacheKey ?: return CardRebuilds.REASON_KEY
  return when {
    a.dataSignature != b.dataSignature -> "data"
    a.iconSignature != b.iconSignature -> "icon"
    a.visibilitySignature != b.visibilitySignature -> "visibility"
    a.templateValues != b.templateValues -> "template"
    a.captureEpoch != b.captureEpoch -> "epoch"
    a.card != b.card -> "config"
    else -> "theme"
  }
}

internal data class CardSlotCacheKey(
  val card: CardConfig,
  val style: ThemeStyle,
  val dark: Boolean,
  val cardStyle: String,
  val captureEpoch: Long,
  val templateValues: Map<String, String?>,
  val dataSignature: String?,
  val iconSignature: String?,
  val visibilitySignature: String?,
)

/**
 * The dashboard's own background: an uber card style paints the whole dashboard in its own, so a
 * dark-only style (Nixie, Trinitron) never sits in light gutters. Unspecified for Classic, which
 * keeps the app's surface. The editor uses it too, so editing reads as the same screen.
 */
@Composable
internal fun dashboardBackground(): androidx.compose.ui.graphics.Color {
  val style = LocalThemeStyle.current
  val dark = LocalIsDarkTheme.current
  val cardStyle = LocalCardStyle.current
  return remember(style, dark, cardStyle) {
    if (cardStyle.id == HaUberTheme.Classic.id) androidx.compose.ui.graphics.Color.Unspecified
    else cardStyle.cardPalette(style, dark).dashboardBackground
  }
}
