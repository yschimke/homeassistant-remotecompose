package ee.schimke.terrazzo

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.car.app.Screen
import androidx.car.app.model.Template
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.createGraphFactory
import ee.schimke.ha.rc.CardMemory
import ee.schimke.ha.rc.CardRebuilds
import ee.schimke.ha.rc.FileLocalDesignStore
import ee.schimke.ha.rc.components.LauncherIcons
import ee.schimke.ha.rc.components.enableRemoteImageUrls
import ee.schimke.ha.rc.enableRemoteComposeWrapContent
import ee.schimke.terrazzo.car.CarAgent
import ee.schimke.terrazzo.car.CarApp
import ee.schimke.terrazzo.car.CarHome
import ee.schimke.terrazzo.car.PhoneCarAgent
import ee.schimke.terrazzo.car.signInOnPhone
import ee.schimke.terrazzo.core.monitor.CardMonitor
import ee.schimke.terrazzo.crash.CrashedDocuments
import ee.schimke.terrazzo.dashboard.CardDesignPreload
import ee.schimke.terrazzo.dashboard.CardDesignSync
import ee.schimke.terrazzo.dashboard.CardFonts
import ee.schimke.terrazzo.devices.DeviceAppWidgets
import ee.schimke.terrazzo.devices.DeviceApps
import ee.schimke.terrazzo.di.AppGraph
import ee.schimke.terrazzo.image.HaImageStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * Holds the singleton [AppGraph] so every Android entry point — MainActivity, the widget provider,
 * the pin-confirmation receiver — gets the same bindings without having to re-create the graph.
 */
interface TerrazzoGraphProvider {
  val graph: AppGraph
}

class TerrazzoApplication :
  Application(),
  TerrazzoGraphProvider,
  dev.zacsweers.metrox.android.MetroApplication,
  androidx.work.Configuration.Provider,
  CarApp {

  override val graph: AppGraph by lazy {
    createGraphFactory<ee.schimke.terrazzo.di.RealAppGraph.Factory>().create(applicationContext)
  }

  override val carHome: CarHome
    get() = graph.carHome

  override val carAgent: CarAgent by lazy { PhoneCarAgent(graph.homeChats, graph.carHome) }

  override fun signedOut(screen: Screen): Template = signInOnPhone(screen)

  override val appComponentProviders: dev.zacsweers.metrox.android.MetroAppComponentProviders
    get() = graph

  override val workManagerConfiguration: androidx.work.Configuration
    get() = androidx.work.Configuration.Builder().setWorkerFactory(graph.workerFactory).build()

  override fun onCreate() {
    super.onCreate()
    // Agent links and session capabilities: private to this app, never backed up or synced.
    ee.schimke.terrazzo.shared.AgentGrantFiles.use(java.io.File(noBackupFilesDir, "agent-grants"))
    // Install crash logging first so anything that throws during the
    // rest of startup is still captured (the in-app LogStore sink is
    // always wired; Crashlytics rides along when a key is configured).
    installCrashLogging()
    // Flip the RemoteCompose player into wrap-content sizing —
    // see enableRemoteComposeWrapContent's KDoc. Combined with the
    // wrap-friendly profile (androidXExperimentalWrap) this lets
    // dashboard slots wrap to each card's intrinsic content height
    // instead of pinning per-card via naturalHeightDp.
    enableRemoteComposeWrapContent()
    // alpha14 gates URL/file image ops behind Limits.ENABLE_IMAGE_URLS
    // (off by default → BitmapData.read throws at parse time). The app
    // renders entity pictures / media thumbnails everywhere, so opt in.
    enableRemoteImageUrls()
    // Hand the card caches back when the system trims memory; Coil trims its own. Each document
    // cache trim goes to analytics, to show whether the documents kept while hidden are enough.
    CardMemory.onDocumentTrim = { level, previousLevel, trim ->
      graph.crashReporter.logEvent(
        "card_cache_trim",
        mapOf(
          "level" to level.toLong(),
          "size_before" to trim.sizeBefore.toLong(),
          "kept" to trim.kept.toLong(),
          "keep_limit" to CardMemory.HIDDEN_DOCUMENTS.toLong(),
          "prev_level" to previousLevel.toLong(),
          "prev_dropped" to trim.previousDropped.toLong(),
          "prev_rerequested" to trim.previousReRequested.toLong(),
        ),
      )
    }
    CardMemory.onOverBudget = { report ->
      graph.crashReporter.logEvent(
        "memory_over_budget",
        mapOf(
          "scope" to report.scope.key,
          "count" to report.count.toLong(),
          "usage_mb" to report.usageMb,
          "peak_usage_mb" to report.peakUsageMb,
          "budget_mb" to report.budgetMb,
          "window_s" to report.windowSeconds,
        ),
      )
    }
    CardMemory.install(this, release = { graph.haImageStack.clearMemoryCache() })
    // Each named design's install outcome to the in-app logs view (Settings → Developer).
    ee.schimke.terrazzo.dashboard.NamedDesigns.logSink = graph.logStore::recordDesign
    // Card design diagnostics to analytics, while the person has them on (on by default in debug
    // builds): why a design a dashboard names isn't drawn.
    ee.schimke.terrazzo.dashboard.DesignDiagnostics.install(
      scope = ProcessLifecycleOwner.get().lifecycleScope + graph.logStore.coroutineExceptionHandler,
      enabled = graph.preferencesStore.designDiagnostics,
      debugBuild = BuildConfig.DEBUG,
      choice =
        ee.schimke.terrazzo.dashboard.CardDesignSync.choice(
          applicationContext,
          graph.preferencesStore,
        ),
      send = graph.crashReporter::logEvent,
    )
    (ProcessLifecycleOwner.get().lifecycleScope + Dispatchers.IO).launch {
      ee.schimke.terrazzo.crash.ProcessExitDiagnostics.reportRecentMemoryExits(
        applicationContext,
        graph.crashReporter,
      )
    }
    // Cards that rebuilt their document on live data while on screen, to analytics each time the
    // app
    // leaves the foreground: the cost of values that didn't arrive as bindings.
    reportCardRebuildsOnStop()
    followCardStyleWithLauncherIcon()
    if (graph.cardMonitor.isEnabled) {
      registerNotificationChannels()
    }
    // Bind the wear sync to the application's lifecycle scope so it
    // outlives Activities (a paired watch should keep receiving
    // demo / pinned-card updates even when the phone UI is in the
    // background). PreferencesStore + WidgetStore are read from the
    // graph; the manager owns its own lazy DataClient/MessageClient.
    // Adopt the LogStore's CoroutineExceptionHandler on the wear-sync
    // scope: a stray failure in background sync gets logged instead of
    // propagating to the thread's default handler and taking the whole
    // UI process down. The `+ handler` keeps the lifecycle Job (and its
    // cancellation) intact.
    graph.wearSyncManager.start(
      scope = ProcessLifecycleOwner.get().lifecycleScope + graph.logStore.coroutineExceptionHandler,
      prefs = graph.preferencesStore,
      pinStore = graph.pinStore,
      inputEditing =
        combine(graph.preferencesStore.permanentWriteMode, graph.sessionWriteMode.writeMode) {
            permanent,
            session ->
            session ?: permanent
          }
          .stateIn(
            ProcessLifecycleOwner.get().lifecycleScope,
            kotlinx.coroutines.flow.SharingStarted.Eagerly,
            false,
          ),
    )
    // Card designs come from the design server (CardDesignSync, CardDesignGeneration), seeded with
    // the built-in card styles' designs the app ships (BuiltInCardDesigns); the app captures none
    // of
    // its own. The local store earlier builds kept captures in goes, with what it held.
    (ProcessLifecycleOwner.get().lifecycleScope + Dispatchers.IO).launch {
      FileLocalDesignStore.of(applicationContext).clear()
    }
    // Card styles beyond the built-in two are installed one by one (CardStyles). An install from
    // before that keeps the styles it already draws with: the dashboard's and the cards' own.
    (ProcessLifecycleOwner.get().lifecycleScope + Dispatchers.IO).launch {
      val overrides = graph.cardDesignOverrideStore.overrides.value
      graph.cardStyleStore.seed(
        overrides.cardStyles + graph.preferencesStore.cardStyle.first().id,
      )
    }
    // Anonymous card usage: counts nothing unless the user turned sharing on.
    graph.cardUsage.start(
      ProcessLifecycleOwner.get().lifecycleScope + graph.logStore.coroutineExceptionHandler,
    )
    // Read the cached server designs now, so the first dashboard frame already plays them.
    CardDesignPreload.start(
      applicationContext,
      graph.preferencesStore,
      ProcessLifecycleOwner.get().lifecycleScope + graph.logStore.coroutineExceptionHandler,
    )
    // Keep the card design sync scheduled for the server (cancelled when its URL is blank), and
    // sync
    // once whenever the design choice changes — on start too, which costs nothing while the cache
    // already holds every design the choice needs. Unique work, so re-applying is cheap.
    var designServerUrl: String? = null
    (ProcessLifecycleOwner.get().lifecycleScope + graph.logStore.coroutineExceptionHandler).launch {
      CardDesignSync.choice(applicationContext, graph.preferencesStore)
        .distinctUntilChanged()
        .collect { choice ->
          designServerUrl = choice.serverUrl
          // The fonts cards name, from the cache for this server, before the sync's refresh.
          CardFonts.load(applicationContext, choice.serverUrl)
          CardDesignSync.apply(applicationContext, choice.serverUrl, syncNow = true)
        }
    }
    // And each time the app comes back to the foreground, so a design edited meanwhile (a UI
    // Builder edit the design server publishes live, LiveDesigns) shows without a restart. Within
    // the manifest's TTL (minutes for a signed-in account's designs) the refresh only fills in what
    // the cache lacks; past it, an unchanged manifest is a 304.
    ProcessLifecycleOwner.get()
      .lifecycle
      .addObserver(
        object : androidx.lifecycle.DefaultLifecycleObserver {
          override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
            designServerUrl
              ?.takeIf { it.isNotBlank() }
              ?.let { CardDesignSync.apply(applicationContext, it, syncNow = true) }
          }
        },
      )
  }

  /**
   * Swaps the launcher icon to the card design's own ([LauncherIcons]) each time the app moves to
   * the background — not while it's on screen, where the launcher would refresh the entry under a
   * running task — and on start, to catch a change the last session didn't get to apply.
   */
  private fun followCardStyleWithLauncherIcon() {
    val scope = ProcessLifecycleOwner.get().lifecycleScope + Dispatchers.IO
    val apply = {
      scope.launch {
        LauncherIcons.apply(
          applicationContext,
          graph.preferencesStore.cardStyle.first().id,
          "ee.schimke.terrazzo",
        )
        // Android forgets these when the app is restored to a new phone; the choice isn't.
        DeviceApps.syncLaunchers(applicationContext, graph.preferencesStore)
        // Placed before signing in: they show the home once there is one.
        DeviceAppWidgets.refreshUnset(applicationContext)
      }
    }
    apply()
    ProcessLifecycleOwner.get()
      .lifecycle
      .addObserver(
        object : androidx.lifecycle.DefaultLifecycleObserver {
          override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
            apply()
          }
        },
      )
  }

  /**
   * On each move to the background, sends the [CardRebuilds] since the last one as `card_rebuild`
   * events, the [MAX_REBUILD_EVENTS] most frequent, each with how long the app was in the
   * foreground so counts compare as rates. A card that rebuilds for a reason other than live data
   * (the user's own config or theme change) is counted too, under that reason.
   */
  private fun reportCardRebuildsOnStop() {
    ProcessLifecycleOwner.get()
      .lifecycle
      .addObserver(
        object : androidx.lifecycle.DefaultLifecycleObserver {
          private var startedAtMs = 0L

          override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
            startedAtMs = android.os.SystemClock.elapsedRealtime()
          }

          override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
            val foregroundSeconds = (android.os.SystemClock.elapsedRealtime() - startedAtMs) / 1000
            CardRebuilds.drain().take(MAX_REBUILD_EVENTS).forEach { count ->
              graph.crashReporter.logEvent(
                "card_rebuild",
                mapOf(
                  "card_type" to count.cardType,
                  "reason" to count.reason,
                  "cost" to count.cost.name.lowercase(),
                  "count" to count.count,
                  "fg_seconds" to foregroundSeconds,
                ),
              )
            }
          }
        },
      )
  }

  /**
   * Route uncaught exceptions to the in-app [LogStore] (persisted synchronously so the trace
   * survives the imminent process kill) and, when configured, to Crashlytics — then chain to
   * whatever handler was already installed so the platform's default crash behaviour (dialog /
   * process death) is preserved. Coroutine failures that escape a root scope without their own
   * handler also land here, since they propagate to the thread's default handler.
   */
  private fun installCrashLogging() {
    // install() registers Crashlytics' own uncaught handler (when a
    // key is configured), so we capture `previous` *after* it — our
    // handler records to the LogStore then chains through, letting
    // Crashlytics report the fatal crash natively. We deliberately
    // don't also call crashReporter.recordCrash here: that path is
    // for non-fatal reports and would double-count an uncaught crash.
    graph.crashReporter.install(applicationContext)
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      CrashedDocuments.recordCrash(applicationContext)
      runCatching { graph.logStore.recordCrash(throwable, thread, fatal = true) }
      previous?.uncaughtException(thread, throwable)
    }
    // Forward caught/non-fatal crashes (e.g. coroutine failures routed
    // through the LogStore's CoroutineExceptionHandler) to the backend
    // as non-fatals. Fatal crashes aren't routed here — they're already
    // reported by the backend's own uncaught handler via the chain above.
    graph.logStore.nonFatalSink = graph.crashReporter::recordCrash
    // A document a player gave up on is reported as a non-fatal; one that crashed the last run is
    // disabled from the start.
    CrashedDocuments.install(applicationContext, graph.crashReporter::recordCrash)
  }

  private companion object {
    /** `card_rebuild` events per trip to the background: the most frequent buckets only. */
    const val MAX_REBUILD_EVENTS = 10
  }

  private fun registerNotificationChannels() {
    val nm = getSystemService(NotificationManager::class.java) ?: return
    val channel =
      NotificationChannel(
          CardMonitor.CHANNEL_ID,
          "Card monitoring",
          NotificationManager.IMPORTANCE_LOW,
        )
        .apply {
          description = "Shown while a card is being monitored in a bounded window."
          setShowBadge(false)
        }
    nm.createNotificationChannel(channel)
  }
}

/**
 * Convenience accessor for non-Compose entry points (BroadcastReceiver, AppWidgetProvider) where we
 * only have a [Context].
 */
fun Context.terrazzoGraph(): AppGraph = (applicationContext as TerrazzoGraphProvider).graph

/**
 * CompositionLocal surfaced so Compose screens can pull bindings without walking the Application
 * cast. Wired up in [MainActivity].
 */
val LocalTerrazzoGraph =
  staticCompositionLocalOf<AppGraph> {
    error("AppGraph not provided; wrap your content in LocalTerrazzoGraph.provides(...)")
  }

/**
 * Process-singleton image stack (one [coil3.ImageLoader] + [coil3.disk.DiskCache] for the entire
 * app). Provided alongside [LocalTerrazzoGraph] in [MainActivity] for real surfaces; previews and
 * unit tests leave it `null`, in which case dashboard screens fall back to the player's per-call
 * `BitmapLoader` path with no live picture-entity refresh.
 */
val LocalHaImageStack = staticCompositionLocalOf<HaImageStack?> { null }
