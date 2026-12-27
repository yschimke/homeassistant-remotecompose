package ee.schimke.terrazzo

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.ActivityKey
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory
import ee.schimke.terrazzo.capture.SessionCaptureMark
import ee.schimke.terrazzo.core.cache.OfflineCache
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.di.HaSessionFactory
import ee.schimke.terrazzo.core.di.TerrazzoGraph
import ee.schimke.terrazzo.core.logs.connectionReport
import ee.schimke.terrazzo.core.prefs.DarkModePref
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.core.prefs.ThemeChoice
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.dashboard.CardDesignPreload
import ee.schimke.terrazzo.dashboard.DESIGN_PRELOAD_WAIT_MS
import ee.schimke.terrazzo.dashboard.DesignPreviewLinks
import ee.schimke.terrazzo.dashboard.DesignPreviewPrompt
import ee.schimke.terrazzo.dashboard.DraftLinkRequests
import ee.schimke.terrazzo.image.HaImageStack
import ee.schimke.terrazzo.shared.LocalDeveloperMode
import ee.schimke.terrazzo.shared.promptForPlayStoreUpgrade
import ee.schimke.terrazzo.ui.AndroidImeHost
import ee.schimke.terrazzo.ui.LocalIsDarkTheme
import ee.schimke.terrazzo.ui.TerrazzoTheme
import ee.schimke.terrazzo.ui.updateSystemBars
import ee.schimke.terrazzo.widget.WidgetOpenRequests
import ee.schimke.terrazzo.widget.WidgetRefreshScheduler
import java.io.FileDescriptor
import java.io.PrintWriter
import kotlinx.coroutines.runBlocking

@ContributesIntoMap(AppScope::class, binding<Activity>())
@ActivityKey
class MainActivity(
  private val viewModelFactory: MetroViewModelFactory,
  private val preferencesStore: PreferencesStore,
  private val offlineCache: OfflineCache,
  private val sessionFactory: HaSessionFactory,
  private val widgetStore: WidgetStore,
  private val haImageStack: HaImageStack,
) : ComponentActivity() {
  override val defaultViewModelProviderFactory: ViewModelProvider.Factory
    get() = viewModelFactory

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    promptForPlayStoreUpgrade()
    if (BuildConfig.TEST_HOOKS) StartupHangWatchdog.arm()
    val graph = terrazzoGraph()

    // Debug-only test hatch: when the launching Intent carries
    // `terrazzo.test.demo_mode=true` we flip the persisted
    // demo-mode flag synchronously before the first composition,
    // so the auth flow short-circuits to a demo session and a
    // uiautomator test or `:app-benchmark` can land directly on
    // the dashboard. Gated on BuildConfig.TEST_HOOKS (debug and
    // the baseline profile / benchmark variants) so production
    // builds don't expose the bypass even if the extra is present.
    //
    // Also clears the offline-cache instance pointer and the
    // last-viewed-dashboard pref so the test starts on HA's
    // default demo dashboard every time, not auto-resumed onto
    // a previous run's cached dashboard. [EXTRA_TEST_EXPAND_SECTIONS]
    // opens every section, the app's default; without it only the
    // first opens (collapsed mode on), so the benchmarks' two
    // boards stay as they were and one run's choice never leaks
    // into the next.
    if (BuildConfig.TEST_HOOKS && intent?.getBooleanExtra(EXTRA_TEST_DEMO_MODE, false) == true) {
      val expandSections = intent.getBooleanExtra(EXTRA_TEST_EXPAND_SECTIONS, false)
      runBlocking {
        preferencesStore.setDemoMode(true)
        preferencesStore.clearLastViewedDashboard()
        preferencesStore.setCollapsedMode(!expandSections)
      }
      offlineCache.clearLastInstance()
    }

    // Read the auto-launch dashboard pref synchronously so the
    // first composition can land directly on the right dashboard
    // (no picker flash). DataStore reads from a tiny preferences
    // file; the runBlocking cost is < 5 ms in practice — same
    // pattern as the test hatch above.
    val initialDashboard = runBlocking { preferencesStore.lastViewedDashboardNow() }
    // A launcher widget's more-info or navigate tap (a warm start arrives in onNewIntent). Only on
    // a
    // fresh start: a recreated activity keeps its launch intent, already opened.
    if (savedInstanceState == null) {
      WidgetOpenRequests.offer(intent, ::widgetEntry)
      // A card design preview link (https://ha.coo.ee/designs/try/...): asked about once drawn.
      DesignPreviewLinks.offer(intent)
      // An agent's link to a dashboard draft (https://ha.coo.ee/drafts/...).
      DraftLinkRequests.offer(intent)
    }

    // The session lives in a ViewModel so rotation and other
    // configuration changes keep the live connection. `start` only
    // acts the first time: offline-first cold start builds a
    // cache-only session from the last instance pointer, so the first
    // composition paints immediately from cached dashboards and
    // snapshots — no spinner, no network roundtrip — then [resumeSession]
    // upgrades it to a live session once the access token is minted.
    val widgetScheduler = WidgetRefreshScheduler(applicationContext)
    val sessionHolder = ViewModelProvider.create(this, viewModelFactory)[SessionHolder::class]
    // Demo mode needs no network, so its session is ready for the first composition too; seeding
    // null there painted the sign-in screen until the resume below swapped the demo session in.
    // Debug builds only: a session from an injected token, with no browser sign-in (see
    // [EXTRA_TEST_ACCESS_TOKEN]). It has no refresh token, so the cold-start resume, which would
    // find none and mark it unreachable, is skipped.
    val injected = if (BuildConfig.TEST_HOOKS) injectedTestSession(graph, intent) else null
    sessionHolder.start(
      initial = {
        injected
          ?: if (runBlocking { preferencesStore.demoModeNow() }) sessionFactory.createDemo()
          else offlineCache.lastInstance()?.let(sessionFactory::createCachedOnly)
      },
      resume = { initial ->
        if (injected == null) resumeSession(graph, widgetScheduler, sessionHolder, initial)
      },
    )

    holdFirstDrawForCardDesigns()

    setContent {
      CompositionLocalProvider(
        LocalTerrazzoGraph provides graph,
        LocalHaImageStack provides haImageStack,
      ) {
        val themeChoice by
          preferencesStore.themeChoice.collectAsStateWithLifecycle(
            initialValue = ThemeChoice.Default,
          )
        val darkPref by
          preferencesStore.darkMode.collectAsStateWithLifecycle(
            initialValue = DarkModePref.Follow,
          )
        // Developer mode (Settings → tap the version seven times) shows shared screens' power-user
        // parts, such as a card's settings as JSON.
        val developerMode by
          preferencesStore.developerMode.collectAsStateWithLifecycle(initialValue = false)
        TerrazzoTheme(themeChoice, darkPref) {
          val darkTheme = LocalIsDarkTheme.current
          SideEffect { updateSystemBars(darkTheme) }
          CompositionLocalProvider(LocalDeveloperMode provides developerMode) {
            AndroidImeHost {
              TerrazzoApp(initialDashboard = initialDashboard, sessionHolder = sessionHolder)
              DesignPreviewPrompt(preferencesStore)
              SessionCaptureMark()
            }
          }
        }
      }
    }
  }

  /** What `adb bugreport` (or `dumpsys activity <package>`) prints for the app. */
  override fun dump(
    prefix: String,
    fd: FileDescriptor?,
    writer: PrintWriter,
    args: Array<out String>?,
  ) {
    super.dump(prefix, fd, writer, args)
    writer.println("${prefix}Terrazzo connection log:")
    connectionReport(terrazzoGraph().logStore.flow.value).orEmpty().lines().forEach {
      writer.println("$prefix  $it")
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    WidgetOpenRequests.offer(intent, ::widgetEntry)
    DesignPreviewLinks.offer(intent)
    DraftLinkRequests.offer(intent)
  }

  /**
   * The tapped widget's row, for the card it was made from. Read synchronously, as the last-viewed
   * dashboard is: a tiny preferences file, and the dashboard opens on the card in its first frame.
   */
  private fun widgetEntry(widgetId: Int): WidgetStore.Entry? = runBlocking {
    widgetStore.get(widgetId)
  }

  /**
   * Keeps the system splash up until the cached card designs are in memory ([CardDesignPreload]),
   * so the first frame drawn is the dashboard with its cards rather than the dashboard's hold
   * spinner. Capped at [DESIGN_PRELOAD_WAIT_MS], after which the dashboard's own hold takes over.
   */
  private fun holdFirstDrawForCardDesigns() {
    val content = findViewById<View>(android.R.id.content)
    val since = SystemClock.uptimeMillis()
    content.viewTreeObserver.addOnPreDrawListener(
      object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
          val ready =
            CardDesignPreload.designs.value != null ||
              SystemClock.uptimeMillis() - since >= DESIGN_PRELOAD_WAIT_MS
          if (ready) content.viewTreeObserver.removeOnPreDrawListener(this)
          return ready
        }
      },
    )
  }

  companion object {
    const val EXTRA_TEST_DEMO_MODE: String = "terrazzo.test.demo_mode"

    /** With [EXTRA_TEST_DEMO_MODE]: every dashboard section open, not just the first. */
    const val EXTRA_TEST_EXPAND_SECTIONS: String = "terrazzo.test.expand_sections"

    /**
     * Debug builds only: with [EXTRA_TEST_BASE_URL], signs in to that Home Assistant with this
     * access token (a long-lived token from the user's HA profile) instead of the browser sign-in,
     * which a test, an emulator without a browser or the compose-preview simulator can't complete.
     * Nothing is stored: the next plain launch starts signed out (or on its previous session).
     */
    const val EXTRA_TEST_ACCESS_TOKEN: String = "terrazzo.test.access_token"

    /** With [EXTRA_TEST_ACCESS_TOKEN]: the Home Assistant to sign in to. */
    const val EXTRA_TEST_BASE_URL: String = "terrazzo.test.base_url"
  }
}

/**
 * The session [EXTRA_TEST_ACCESS_TOKEN] / [EXTRA_TEST_BASE_URL] ask for, or null. A long-lived
 * token lasts years and can't be refreshed, so it is given a matching lifetime: the session never
 * tries to mint a new one.
 */
internal fun injectedTestSession(graph: TerrazzoGraph, intent: Intent?): HaSession? {
  val token = intent?.getStringExtra(MainActivity.EXTRA_TEST_ACCESS_TOKEN)?.trim()
  val baseUrl = intent?.getStringExtra(MainActivity.EXTRA_TEST_BASE_URL)?.trim()?.trimEnd('/')
  if (token.isNullOrEmpty() || baseUrl.isNullOrEmpty()) return null
  runBlocking { graph.preferencesStore.setDemoMode(false) }
  return graph.sessionFactory.create(baseUrl, token, lifetime = INJECTED_TOKEN_LIFETIME)
}

/** How long an injected long-lived token is treated as valid: Home Assistant's 10-year default. */
private val INJECTED_TOKEN_LIFETIME = kotlin.time.Duration.parse("3650d")

/**
 * Cold-start auto-resume, run once per [SessionHolder]. Top-level rather than an Activity member so
 * the coroutine, which outlives a rotation, doesn't hold on to the first Activity.
 *
 * A test build's demo-mode flag survives process restarts; it also re-arms the widget refresh chain
 * in case the worker queue was flushed. Otherwise a cache-only [initial] session (from a prior
 * login) is swapped for a live one that mints its access token from the vault's refresh token when
 * it connects.
 */
private suspend fun resumeSession(
  graph: TerrazzoGraph,
  widgetScheduler: WidgetRefreshScheduler,
  holder: SessionHolder,
  initial: HaSession?,
) {
  if (graph.preferencesStore.demoModeNow()) {
    // Already seeded with a demo session: keep it, since a new one would restart the dashboard.
    if (initial !is DemoHaSession) {
      holder.session = graph.sessionFactory.createDemo()
      initial?.close()
    }
    widgetScheduler.scheduleDemo()
  } else if (initial != null) {
    val baseUrl = initial.baseUrl
    if (graph.tokenVault.get(baseUrl) == null) {
      // The cache knows the instance but there's no token to reach it with: a restore from backup
      // or a device transfer (the token vault isn't backed up), or a token that couldn't be
      // decrypted. Waiting can't fix that, so go to sign-in with this instance pre-filled. Not a
      // sign-out: the restored cache is the user's own, and signing in again shows it at once.
      if (holder.session === initial) {
        holder.reauthBaseUrl = baseUrl
        holder.session = null
        initial.close()
      }
      return
    }
    // Live at once, without waiting for a token: the session mints one from the stored refresh
    // token when it connects, so an offline start reconnects (TerrazzoApp's retry loop) as soon as
    // the network is back rather than staying on the cache for the life of the process. A refresh
    // token Home Assistant refuses flips the session's needsReauth, which signs out.
    if (holder.session === initial) {
      holder.session = graph.sessionFactory.create(baseUrl, accessToken = null)
      initial.close()
    }
  }
}
