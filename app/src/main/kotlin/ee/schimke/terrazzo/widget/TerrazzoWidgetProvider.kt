@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.terrazzo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.BroadcastReceiverKey
import ee.schimke.ha.client.design.UsageSource
import ee.schimke.ha.client.design.UsageSurfaces
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.LauncherDesigns
import ee.schimke.ha.rc.LauncherLook
import ee.schimke.ha.rc.captureLauncherWidgetDocument
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.cards.shutter.withEnhancedShutter
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.WidgetOpenApp
import ee.schimke.ha.rc.converterFor
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.ha.rc.encodeHaAction
import ee.schimke.ha.rc.liveViewCameras
import ee.schimke.ha.rc.platformWidgetDocument
import ee.schimke.ha.rc.systemThemedWidgetsProfile
import ee.schimke.ha.rc.widgetsProfile
import ee.schimke.terrazzo.BuildConfig
import ee.schimke.terrazzo.capture.SessionCaptures
import ee.schimke.terrazzo.core.capture.CaptureSources
import ee.schimke.terrazzo.core.capture.CardLook
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.prefs.LauncherColoursPref
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.devices.DeviceAppWidgets
import ee.schimke.terrazzo.terrazzoGraph
import ee.schimke.terrazzo.ui.toThemeStyle
import ee.schimke.terrazzo.ui.toUberTheme
import ee.schimke.terrazzo.video.CameraFrame
import ee.schimke.terrazzo.video.cameraOfPicture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Per-card home-screen widget. Extends [AppWidgetProvider] directly rather than RemoteCompose's
 * `RemoteComposeWidget` scaffolding so we can pin the capture to [widgetsProfile] — the launcher's
 * RemoteCompose runtime supports a stricter op set than the embedded AndroidX player, and
 * `RemoteComposeWidget` hard-codes `androidX` inside its `RCWidget` capture.
 *
 * Flow:
 * 1. Framework or our own broadcast triggers [onUpdate].
 * 2. For each pinned widget id, look up the [WidgetStore.Entry] and headlessly capture the card via
 *    [captureLauncherWidgetDocument] with `profile = widgetsProfile`. The composition is wrapped
 *    with [ProvideCardRegistry] + [ProvideSystemHaTheme] so API 37+ launchers resolve Android's
 *    system colors at playback; older hosts receive the matching concrete light/dark fallback.
 * 3. Wrap the bytes in `RemoteViews.DrawInstructions` and publish via
 *    `AppWidgetManager.updateAppWidget(widgetId, …)`.
 *
 * Widgets pinned while the app was in demo mode carry the demo baseUrl marker; render those against
 * the current [DemoData] snapshot so values are non-empty. Live-mode widgets use the empty default
 * until a future background worker writes a fresh snapshot.
 *
 * API floor: Android 16 / API 36 — its platform player supports layout documents in
 * `RemoteViews.DrawInstructions`. The app also runs on API 35; providers are disabled there because
 * the original player lacks layouts. The `@RequiresApi` is here to keep lint quiet.
 */
@ContributesIntoMap(
  AppScope::class,
  binding<android.content.BroadcastReceiver>(),
)
@BroadcastReceiverKey
open class TerrazzoWidgetProvider() : AppWidgetProvider() {
  private var injectedWidgetStore: ee.schimke.terrazzo.core.widget.WidgetStore? = null
  private var injectedOfflineCache: ee.schimke.terrazzo.core.cache.OfflineCache? = null
  private var injectedCardUsage: ee.schimke.terrazzo.dashboard.CardUsage? = null

  @Inject
  constructor(
    widgetStore: ee.schimke.terrazzo.core.widget.WidgetStore,
    offlineCache: ee.schimke.terrazzo.core.cache.OfflineCache,
    cardUsage: ee.schimke.terrazzo.dashboard.CardUsage,
  ) : this() {
    this.injectedWidgetStore = widgetStore
    this.injectedOfflineCache = offlineCache
    this.injectedCardUsage = cardUsage
  }

  override fun onReceive(context: Context, intent: Intent) {
    if (
      Build.VERSION.SDK_INT < WidgetInstaller.MIN_HOST_API || intent.action !in asyncWidgetActions
    ) {
      super.onReceive(context, intent)
      return
    }
    val result = goAsync()
    widgetUpdateScope.launch {
      try {
        widgetUpdateMutex.withLock { super.onReceive(context, intent) }
      } catch (failure: Exception) {
        Log.e(TAG, "Widget broadcast failed: ${intent.action}", failure)
      } finally {
        result.finish()
      }
    }
  }

  override fun onUpdate(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetIds: IntArray,
  ) {
    super.onUpdate(context, appWidgetManager, appWidgetIds)
    if (Build.VERSION.SDK_INT < WidgetInstaller.MIN_HOST_API) return
    for (id in appWidgetIds) {
      renderAndPublish(context, appWidgetManager, id)
    }
  }

  /**
   * The launcher calls this when the user resizes the widget (the cell span changed). Re-capture
   * the card at the new slot size and republish: the `.rc` document bakes its canvas size at
   * capture time, so without a fresh capture the launcher keeps painting the old document — which,
   * replayed into the new (larger or smaller) cell, leaves the surface short of the slot edges or,
   * on a re-used player, blank. Re-rendering authors the document at the new size so the surface
   * fills the cell and the card's size-breakpoints reflow to it.
   */
  override fun onAppWidgetOptionsChanged(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetId: Int,
    newOptions: android.os.Bundle,
  ) {
    super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
    if (Build.VERSION.SDK_INT < WidgetInstaller.MIN_HOST_API) return
    renderAndPublish(context, appWidgetManager, appWidgetId)
  }

  /**
   * The launcher tells us these widget ids were removed from the home screen. Drop their persisted
   * rows so the install cap frees the slots back up — a stale row would otherwise keep burning one
   * of the five even though nothing renders for it anymore.
   */
  override fun onDeleted(context: Context, appWidgetIds: IntArray) {
    super.onDeleted(context, appWidgetIds)
    val store = context.terrazzoGraph().widgetStore
    runBlocking {
      for (id in appWidgetIds) {
        store.remove(id)
      }
    }
  }

  /**
   * The last Terrazzo widget left the home screen. Any row still in the store is an orphan whose
   * `onDeleted` was missed, so reconcile against the launcher (which now lists none) to free them.
   */
  override fun onDisabled(context: Context) {
    super.onDisabled(context)
    runBlocking { WidgetSync.reconcile(context) }
  }

  /**
   * A backup was restored and the launcher gave the restored widgets new ids. Carry each row over
   * to its new id, then drop anything the launcher still doesn't list; [onUpdate] follows and
   * renders them.
   */
  override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
    super.onRestored(context, oldWidgetIds, newWidgetIds)
    runBlocking {
      context.terrazzoGraph().widgetStore.remap(oldWidgetIds, newWidgetIds)
      WidgetSync.reconcile(context)
    }
  }

  @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
  private fun renderAndPublish(
    context: Context,
    appWidgetManager: AppWidgetManager,
    widgetId: Int,
  ) {
    val entry = runBlocking {
      val stored = context.terrazzoGraph().widgetStore.get(widgetId)
      DeviceAppWidgets.current(context, widgetId, stored)
    }
    if (entry == null) {
      // Pin in flight, or the entry was evicted. The framework
      // will call onUpdate again once the install receiver writes
      // the row.
      return
    }
    // Live instances read the snapshot the app's live session keeps on disk (every entity, not
    // just one dashboard's), refreshed while a session is bound.
    val snapshot =
      if (DemoData.isDemo(entry.baseUrl))
        // Only test builds have a demo home; a widget left from when the app offered one is blank.
        if (BuildConfig.TEST_HOOKS) DemoData.snapshot() else EMPTY_SNAPSHOT
      else
        entry.baseUrl
          .takeIf { it.isNotEmpty() }
          ?.let { context.terrazzoGraph().offlineCache.latestSnapshot(it) } ?: EMPTY_SNAPSHOT

    val targetSizeDp =
      WidgetSizing.forWidgetCapture(
        appWidgetManager = appWidgetManager,
        widgetId = widgetId,
      )
    val remoteViews =
      renderPreview(
        context,
        entry.baseUrl,
        entry.card,
        snapshot,
        targetSizeDp,
        widgetId,
        // An installed widget on live data is one of the user's cards; the demo's aren't.
        onRendered =
          if (DemoData.isDemo(entry.baseUrl) || entry.baseUrl.isEmpty()) null
          else
            { source, style, cardType ->
              context
                .terrazzoGraph()
                .cardUsage
                .record(
                  entry.card,
                  cardType = cardType,
                  variant = DesignKey.DEFAULT_VARIANT,
                  style = style,
                  source = source,
                  surface = UsageSurfaces.WIDGET,
                )
            },
        onDesign = { result ->
          // Kept, so the app can say its design isn't showing (WidgetDesignNotice).
          val problem = (result as? WidgetNamedDesigns.Result.Fallback)
          if (problem == null || problem.kind != null)
            runBlocking {
              context.terrazzoGraph().widgetStore.setDesignProblem(widgetId, problem?.problem)
            }
        },
      ) ?: return
    appWidgetManager.updateAppWidget(widgetId, remoteViews)
    followIfMoving(context, entry, snapshot)
  }

  internal fun followIfMoving(
    context: Context,
    entry: ee.schimke.terrazzo.core.widget.WidgetStore.Entry,
    snapshot: HaSnapshot,
  ) {
    if (
      !DemoData.isDemo(entry.baseUrl) &&
        WidgetActionRunner.connectedAppSession(entry.baseUrl) == null &&
        ee.schimke.terrazzo.core.logs.referencedEntities(entry.card).any {
          WidgetEdges.isMoving(snapshot.states[it])
        }
    ) {
      WidgetStateWorker.ensureFollowing(context.applicationContext, entry.baseUrl)
    }
  }

  /**
   * How [card]'s widget is drawn: in its own card style when the user picked one for it (a card
   * design override), else their card style; on the launcher's colours unless they chose the card
   * style's own ([LauncherColoursPref]).
   */
  private fun launcherLook(context: Context, card: ee.schimke.ha.model.CardConfig): LauncherLook =
    runBlocking {
      val graph = context.terrazzoGraph()
      val prefs = graph.preferencesStore
      val override = graph.cardDesignOverrideStore.overrides.value.forCard(card)?.cardStyle
      LauncherLook(
        cardStyle = override?.let(HaUberTheme::byId) ?: prefs.cardStyle.first().toUberTheme(),
        appPalette =
          if (prefs.launcherColours.first() == LauncherColoursPref.App)
            prefs.themeStyle.first().toThemeStyle()
          else null,
      )
    }

  /**
   * The install preview and the installed widget share the exact same capture and theme.
   * [onRendered] hears how the card was drawn (its launcher design, else its converter), in which
   * card style, and the card type whose design drew it (a wrapper such as `conditional` draws its
   * shown card's), for template usage; install previews pass none. Launcher designs have no style
   * variant — their key's variant is the cell size, which usage never records. [styleCard] is the
   * card whose style override applies: [card] itself, except in the widget editor, where an unsaved
   * label edit mustn't detach the widget from its own style. [onDesign] hears what became of the
   * design the card names.
   */
  internal fun renderPreview(
    context: Context,
    baseUrl: String,
    card: ee.schimke.ha.model.CardConfig,
    snapshot: HaSnapshot,
    targetSizeDp: WidgetSizeDp,
    widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
    onRendered: ((source: UsageSource, cardStyle: String, cardType: String) -> Unit)? = null,
    styleCard: ee.schimke.ha.model.CardConfig = card,
    onDesign: (WidgetNamedDesigns.Result) -> Unit = {},
  ): RemoteViews? {
    // Frames sampled from the cameras it shows live, which the launcher can't play.
    val frames =
      liveViewCameras(card)
        .mapNotNull { id ->
          context.terrazzoGraph().haImageStack.cameraFrames.get(baseUrl, id)?.let { id to it }
        }
        .toMap()
    return render(
      context,
      baseUrl,
      WidgetCameraFrames.asWidget(
        context,
        card,
        snapshot,
        frames.mapValues { it.value.takenAtMs },
        widgetId,
      ),
      snapshot,
      targetSizeDp,
      widgetId,
      onRendered,
      styleCard,
      frames,
      onDesign,
    )
  }

  private fun render(
    context: Context,
    baseUrl: String,
    card: ee.schimke.ha.model.CardConfig,
    snapshot: HaSnapshot,
    targetSizeDp: WidgetSizeDp,
    widgetId: Int,
    onRendered: ((source: UsageSource, cardStyle: String, cardType: String) -> Unit)?,
    styleCard: ee.schimke.ha.model.CardConfig,
    frames: Map<String, CameraFrame>,
    onDesign: (WidgetNamedDesigns.Result) -> Unit,
  ): RemoteViews? {
    val registry = defaultRegistry().withEnhancedShutter()
    val widthPx = WidgetSizing.dpToPx(context, targetSizeDp.widthDp)
    val heightPx = WidgetSizing.dpToPx(context, targetSizeDp.heightDp)
    val densityDpi = context.resources.configuration.densityDpi
    val captureProfile =
      if (Build.VERSION.SDK_INT >= SYSTEM_THEME_MIN_HOST_API) {
        systemThemedWidgetsProfile
      } else {
        widgetsProfile
      }

    val dark =
      context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES

    val look = launcherLook(context, styleCard)
    // The card fonts drawn from bitmap fonts where WidgetCardFontsPref says: on the phone, for any
    // widget, or by the design server, which is sent only a values-free design template (a direct
    // capture holds the card's own contents, which stay on the phone: docs/privacy.md).
    val fontFilter = LauncherWidgetFonts.filterFor(context)

    // Share fetches (including failures) between the template and direct paths. Keep image bytes
    // comfortably below Binder's transaction limit even for cards containing several pictures.
    val images = mutableMapOf<String, ByteArray?>()
    var remainingImageBytes = 512 * 1024
    val fetchImage: (String) -> ByteArray? = { url ->
      if (url in images) images[url]
      else {
        val maxBytes = minOf(256 * 1024, remainingImageBytes)
        val frame = cameraOfPicture(WidgetImages.target(baseUrl, url))?.let(frames::get)
        val png =
          if (frame != null) WidgetImages.encode(frame.bitmap, WIDGET_IMAGE_MAX_PX, maxBytes)
          else
            runBlocking {
              WidgetImages.png(
                context,
                baseUrl,
                url,
                WIDGET_IMAGE_MAX_PX,
                maxBytes = maxBytes,
                fresh = true,
              )
            }
        png?.also { remainingImageBytes -= it.size }.also { images[url] = it }
      }
    }

    // A card that names a design draws it, as its dashboard does; one that can't (not installed,
    // or not drawable by the launcher) says why in the log and draws as below.
    var installed: ee.schimke.terrazzo.dashboard.CardDesigns? = null
    val named =
      WidgetNamedDesigns.render(
        context = context,
        card = card,
        styleCard = styleCard,
        snapshot = snapshot,
        widthDp = targetSizeDp.widthDp,
        heightDp = targetSizeDp.heightDp,
        dark = dark,
        cardStyle = look.cardStyle,
        captureProfile = captureProfile,
        systemTheme = captureProfile === systemThemedWidgetsProfile,
        registry = registry,
        fetchImage = fetchImage,
        onLookup = { installed = it },
      )
    onDesign(named)
    val capture =
      SessionCaptures.active.value
        ?.takeIf { widgetId != AppWidgetManager.INVALID_APPWIDGET_ID }
        ?.let { recorder ->
          WidgetCapture(
            recorder = recorder,
            widgetId = widgetId,
            card = styleCard,
            snapshot = snapshot,
            look =
              CardLook(
                widthDp = targetSizeDp.widthDp,
                heightDp = targetSizeDp.heightDp,
                densityDpi = densityDpi,
                fontScale = context.resources.configuration.fontScale,
                dark = dark,
                style = look.appPalette?.name.orEmpty(),
                cardStyle = look.cardStyle.id,
                designWidthDp = WidgetNamedDesigns.dashboardCardWidthDp(context),
              ),
            android16Wire = android16Wire(captureProfile),
            named = named,
            installed = installed,
            designVariant = WidgetNamedDesigns.variantFor(context, styleCard, installed),
          )
        }
    if (named is WidgetNamedDesigns.Result.Drawn) {
      capture?.drawn(named.baked.bytes, CaptureSources.DESIGN, named.baked.actions)
      val views =
        designViews(
          context,
          widgetId,
          named.baked.bytes,
          named.baked.actions,
          snapshot,
          android16Wire(captureProfile),
        )
      onRendered?.invoke(
        UsageSource.Remote,
        look.cardStyle.id,
        CardDesignTemplates.designCard(card, snapshot, registry).type,
      )
      return views
    }

    // Design first: the card's launcher template with its values baked in. Cards with no design,
    // or one that can't be baked, capture directly.
    val baked = runCatching {
      LauncherDesigns.render(
        context = context,
        card = card,
        snapshot = snapshot,
        widthDp = targetSizeDp.widthDp,
        heightDp = targetSizeDp.heightDp,
        densityDpi = densityDpi,
        dark = dark,
        systemTheme = captureProfile === systemThemedWidgetsProfile,
        registry = registry,
        fetchImage = fetchImage,
        look = look,
        fontFilter = fontFilter,
      )
    }
      .onFailure { Log.w(TAG, "launcher design failed for id=$widgetId", it) }
      .getOrNull()
    val remoteViews =
      if (baked != null) {
        capture?.drawn(baked.bytes, CaptureSources.LAUNCHER_DESIGN, baked.actions)
        designViews(
          context,
          widgetId,
          baked.bytes,
          baked.actions,
          snapshot,
          android16Wire(captureProfile),
        )
      } else {
        captureDirect(
          context,
          widgetId,
          card,
          snapshot,
          registry,
          widthPx,
          heightPx,
          densityDpi,
          captureProfile,
          dark,
          look,
          fontFilter,
          fetchImage,
          capture,
        ) ?: return null
      }
    onRendered?.invoke(
      when {
        baked != null -> UsageSource.Local
        registry.converterFor(card.type) == null -> UsageSource.Unsupported
        else -> UsageSource.Converter
      },
      look.cardStyle.id,
      if (baked != null) CardDesignTemplates.designCard(card, snapshot, registry).type
      else card.type,
    )
    return remoteViews
  }

  /**
   * A baked design's `RemoteViews`: each numeric action runs the card-local action resolved for it
   * (the document's own payload names design slots, never real entities). A high-risk one (a lock,
   * a garage door) opens [WidgetConfirmActivity], which runs it while the app's controls are
   * unlocked and asks while they are locked; the rest go to [WidgetActionReceiver].
   */
  private fun designViews(
    context: Context,
    widgetId: Int,
    bytes: ByteArray,
    actions: Map<Int, HaAction>,
    snapshot: HaSnapshot,
    android16Wire: Boolean,
  ): RemoteViews =
    RemoteViews(
        RemoteViews.DrawInstructions.Builder(listOf(platformWidgetDocument(bytes, android16Wire)))
          .build(),
      )
      .also { views ->
        actions
          .filterKeys { widgetId != AppWidgetManager.INVALID_APPWIDGET_ID }
          .forEach { (actionId, action) ->
            views.setOnClickPendingIntent(
              actionId,
              appPendingIntent(context, widgetId, actionId, action, snapshot)
                ?: widgetActionPendingIntent(
                  context,
                  widgetId,
                  actionId,
                  encodeHaAction(action),
                  resolved = true,
                ),
            )
          }
      }

  @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
  private fun captureDirect(
    context: Context,
    widgetId: Int,
    card: ee.schimke.ha.model.CardConfig,
    snapshot: HaSnapshot,
    registry: ee.schimke.ha.rc.CardRegistry,
    widthPx: Int,
    heightPx: Int,
    densityDpi: Int,
    captureProfile: ee.schimke.ha.rc.CaptureProfile,
    dark: Boolean,
    look: LauncherLook,
    fontFilter: ee.schimke.ha.rc.LauncherFontFilter?,
    fetchImage: (String) -> ByteArray?,
    capture: WidgetCapture?,
  ): RemoteViews? {
    val captured = runCatching {
      captureLauncherWidgetDocument(
        context,
        card,
        snapshot,
        registry,
        widthPx,
        heightPx,
        densityDpi,
        captureProfile,
        dark,
        look,
        fontFilter,
        fetchImage = fetchImage,
      )
    }
      .getOrElse {
        // The widgets profile rejects ops outside the launcher's vocabulary —
        // log and skip rather than crashing the host process.
        Log.w(TAG, "widgets-profile capture failed for id=$widgetId type=${card.type}", it)
        return null
      }
    capture?.drawn(
      captured.bytes,
      CaptureSources.CONVERTER,
      captured.actions
        .mapNotNull { (id, payload) -> decodeHaAction(payload)?.let { id to it } }
        .toMap(),
    )
    val remoteViews =
      RemoteViews(
        RemoteViews.DrawInstructions.Builder(
            listOf(platformWidgetDocument(captured.bytes, android16Wire(captureProfile))),
          )
          .build(),
      )
    captured.actions
      .filterKeys { widgetId != AppWidgetManager.INVALID_APPWIDGET_ID }
      .forEach { (actionId, payload) ->
        // The RC document emits HostActionMetadata(actionId, payload). Android's launcher-widget
        // bridge adds that payload to the PendingIntent's fill-in Intent as
        // "remotecompose_metadata". Keep a static copy too: it lets the receiver log whether the
        // platform forwarded metadata and remains a fallback on platform builds that omit it.
        // A locked card's control always goes to the receiver, which needs its metadata (the
        // static payload would run it while locked) and holds a high-risk one to lock mode. One
        // with a `confirmation:` goes to the activity that asks it instead, locked or not: the
        // question guards the tap as the lock would.
        val action = decodeHaAction(payload)
        val locked = actionId in captured.lockedActions && action?.confirmation == null
        remoteViews.setOnClickPendingIntent(
          actionId,
          (if (locked) null else appPendingIntent(context, widgetId, actionId, action, snapshot))
            ?: widgetActionPendingIntent(
              context,
              widgetId,
              actionId,
              payload,
              requiresMetadata = locked,
            ),
        )
      }
    return remoteViews
  }

  /**
   * An activity [PendingIntent] for a tap that needs the app (or a browser) in front: the surface's
   * open-app tap ([ee.schimke.ha.rc.components.WidgetOpenApp]), and the card's more-info and
   * navigate taps, open the app; a URL tap opens it. Null for an action the receiver handles. A
   * receiver can't start an activity from the background, so these must be activity intents of
   * their own.
   */
  private fun appPendingIntent(
    context: Context,
    widgetId: Int,
    actionId: Int,
    action: HaAction?,
    snapshot: HaSnapshot,
  ): PendingIntent? {
    if (action == WidgetCameraFrames.REFRESH_TAP) {
      return refreshPendingIntent(context, widgetId, actionId)
    }
    val intent =
      when {
        // A device app's widget opens the app it belongs to.
        action == WidgetOpenApp ->
          DeviceAppWidgets.appOf(context, widgetId)?.let { Intent(context, it.activity.java) }
            ?: WidgetOpenRequests.launchIntent(context, action, widgetId)
            ?: return null
        action is HaAction.Url -> Intent(Intent.ACTION_VIEW, Uri.parse(action.url))
        // The app opens on the entity's details or the dashboard path, as the card's tap would; the
        // surface's open-app tap and more-info also open on the widget's card in its dashboard.
        action is HaAction.MoreInfo || action is HaAction.Navigate ->
          WidgetOpenRequests.launchIntent(context, action, widgetId) ?: return null
        // A lock or a garage door reads the phone's lock mode when tapped, and asks while it is
        // locked: an activity, since a receiver can't put a question in front. So does a tap with
        // its own `confirmation:`, which always asks.
        action != null &&
          WidgetConfirmActivity.confirms(action) &&
          (action.confirmation != null || HighRiskActions.isHighRisk(action, snapshot)) ->
          WidgetConfirmActivity.intent(context, widgetId, action)
        else -> return null
      }.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Identity only (see widgetActionPendingIntent); a launch intent keeps its own extras.
        identifier = "terrazzo://widget-open/$widgetId/$actionId"
      }
    return PendingIntent.getActivity(
      context,
      actionId,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  /** A tap on a live camera's picture: a new frame, as the widget can't play its video. */
  private fun refreshPendingIntent(context: Context, widgetId: Int, actionId: Int): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      actionId,
      Intent(context, WidgetActionReceiver::class.java).apply {
        action = WidgetActionReceiver.ACTION_REFRESH_CAMERA
        // Identity only (see widgetActionPendingIntent).
        data = Uri.parse("terrazzo://widget-refresh/$widgetId/$actionId")
        putExtra(WidgetActionReceiver.EXTRA_WIDGET_ID, widgetId)
      },
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  private fun widgetActionPendingIntent(
    context: Context,
    widgetId: Int,
    actionId: Int,
    payload: String,
    resolved: Boolean = false,
    requiresMetadata: Boolean = false,
  ): PendingIntent {
    val intent =
      Intent(context, WidgetActionReceiver::class.java).apply {
        action = WidgetActionReceiver.ACTION_WIDGET_ACTION
        // Intent extras don't participate in PendingIntent identity. A unique data URI prevents
        // one action's FLAG_UPDATE_CURRENT payload from replacing a sibling action on the card.
        data = Uri.parse("terrazzo://widget-action/$widgetId/$actionId")
        putExtra(WidgetActionReceiver.EXTRA_WIDGET_ID, widgetId)
        putExtra(WidgetActionReceiver.EXTRA_ACTION_ID, actionId)
        putExtra(WidgetActionReceiver.EXTRA_ACTION_PAYLOAD, payload)
        if (resolved) putExtra(WidgetActionReceiver.EXTRA_RESOLVED_ACTION, payload)
        if (requiresMetadata) putExtra(WidgetActionReceiver.EXTRA_REQUIRES_METADATA, true)
      }
    return PendingIntent.getBroadcast(
      context,
      actionId,
      intent,
      // RemoteViews supplies RemoteCompose metadata through a fill-in Intent. Android ignores
      // fill-in fields for immutable PendingIntents, so this explicit, non-exported receiver token
      // must be mutable for the metadata experiment.
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )
  }

  internal companion object {
    private val widgetUpdateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val widgetUpdateMutex = Mutex()
    private val asyncWidgetActions =
      setOf(
        AppWidgetManager.ACTION_APPWIDGET_UPDATE,
        AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED,
        AppWidgetManager.ACTION_APPWIDGET_DELETED,
        AppWidgetManager.ACTION_APPWIDGET_DISABLED,
        AppWidgetManager.ACTION_APPWIDGET_RESTORED,
      )

    // ColorTheme (wire op 196) is not understood by Android 16's platform
    // Remote Compose player. API 37 adds the host-side implementation.
    const val SYSTEM_THEME_MIN_HOST_API = 37

    /**
     * Whether a launcher document captured with [profile] ships at Android 16's wire version:
     * everything but [systemThemedWidgetsProfile], whose ColorTheme an API 37 host can only read at
     * the 1.1 header (see [platformWidgetDocument]).
     */
    internal fun android16Wire(profile: ee.schimke.ha.rc.CaptureProfile): Boolean =
      profile !== systemThemedWidgetsProfile

    val EMPTY_SNAPSHOT = HaSnapshot()
    const val TAG = "TerrazzoWidgetProvider"

    /** Matches the picture slot templates capture (`PictureImageStrategy.DefaultAppUrl`). */
    const val WIDGET_IMAGE_MAX_PX = 512
  }
}
