package ee.schimke.ha.rc

import android.app.MemoryBudgetManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import ee.schimke.ha.rc.icons.mdi.MdiIcons
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Which [MemoryBudgetManager] budget a callback came from. Manifest `<memory-budget>` clauses under
 * `<application>` are the package budget (on 37.2 and Android 18 Beta 1 emulators,
 * `getPackageBudgetBytes` carries the manifest value and `getProcessBudgetBytes` stays unset),
 * while a runtime `setProcessBudgetBytes` or `am memory-limiter manual -p` lands on the process
 * budget. Each has its own listener, so [CardMemory] registers both.
 */
enum class BudgetScope {
  Package,
  Process;

  /** Analytics value: `package` or `process`. */
  val key: String
    get() = name.lowercase()
}

/**
 * One reported window of [MemoryBudgetManager] over-budget callbacks: the first hit in a burst
 * emits immediately (`count = 1`, `windowSeconds = 0`), and subsequent hits aggregate with
 * exponential backoff so sustained pressure reports counts and peak usage without flooding
 * analytics.
 */
data class OverBudgetReport(
  val scope: BudgetScope,
  val count: Int,
  val usageBytes: Long,
  val peakUsageBytes: Long,
  val budgetBytes: Long,
  val windowSeconds: Long,
) {
  val usageMb: Long
    get() = toMb(usageBytes)

  val peakUsageMb: Long
    get() = toMb(peakUsageBytes)

  val budgetMb: Long
    get() = toMb(budgetBytes)

  private fun toMb(bytes: Long): Long = if (bytes < 0L) -1L else bytes / (1024L * 1024L)
}

/**
 * Exponential-backoff aggregator for repeated over-budget callbacks (which Android may fire up to
 * once per second while over budget). Callers own threading (invoked on the dedicated budget
 * `HandlerThread`).
 */
internal class OverBudgetBackoff(
  private val scope: BudgetScope = BudgetScope.Process,
  private val initialBackoffMs: Long = DEFAULT_INITIAL_BACKOFF_MS,
  private val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
  private val resetAfterMs: Long = DEFAULT_RESET_AFTER_MS,
) {
  private var lastEmitMs: Long = UNSET
  private var lastHitMs: Long = UNSET
  private var currentBackoffMs: Long = initialBackoffMs
  private var pendingCount: Int = 0
  private var pendingPeakUsageBytes: Long = -1L
  private var lastUsageBytes: Long = -1L
  private var lastBudgetBytes: Long = -1L

  /**
   * Records a hit at [nowMs]. Returns reports to emit immediately (empty when accumulated into the
   * current backoff window, one for a normal emit, or two when a quiet period ended a prior window
   * that still had pending hits and started a fresh burst).
   */
  fun onHit(nowMs: Long, usageBytes: Long, budgetBytes: Long): List<OverBudgetReport> {
    if (lastEmitMs == UNSET || nowMs - lastHitMs >= resetAfterMs) {
      val reports = ArrayList<OverBudgetReport>(2)
      if (pendingCount > 0 && lastEmitMs != UNSET) {
        reports +=
          OverBudgetReport(
            scope = scope,
            count = pendingCount,
            usageBytes = lastUsageBytes,
            peakUsageBytes = pendingPeakUsageBytes,
            budgetBytes = lastBudgetBytes,
            windowSeconds = (nowMs - lastEmitMs).coerceAtLeast(0L) / 1000L,
          )
      }
      lastEmitMs = nowMs
      lastHitMs = nowMs
      currentBackoffMs = initialBackoffMs
      pendingCount = 0
      pendingPeakUsageBytes = -1L
      reports +=
        OverBudgetReport(
          scope = scope,
          count = 1,
          usageBytes = usageBytes,
          peakUsageBytes = usageBytes,
          budgetBytes = budgetBytes,
          windowSeconds = 0L,
        )
      return reports
    }

    val elapsedSinceEmit = (nowMs - lastEmitMs).coerceAtLeast(0L)
    if (elapsedSinceEmit < currentBackoffMs) {
      pendingCount++
      pendingPeakUsageBytes = maxOf(pendingPeakUsageBytes, usageBytes)
      lastUsageBytes = usageBytes
      lastBudgetBytes = budgetBytes
      lastHitMs = nowMs
      return emptyList()
    }

    val report =
      OverBudgetReport(
        scope = scope,
        count = pendingCount + 1,
        usageBytes = usageBytes,
        peakUsageBytes = maxOf(pendingPeakUsageBytes, usageBytes),
        budgetBytes = budgetBytes,
        windowSeconds = elapsedSinceEmit / 1000L,
      )
    lastEmitMs = nowMs
    lastHitMs = nowMs
    pendingCount = 0
    pendingPeakUsageBytes = -1L
    currentBackoffMs = (currentBackoffMs * 2L).coerceAtMost(maxBackoffMs)
    return listOf(report)
  }

  /**
   * Remaining milliseconds until the active backoff window expires, or `0` when no pending hits
   * need a scheduled flush.
   */
  fun flushDelayMs(nowMs: Long): Long {
    if (pendingCount == 0 || lastEmitMs == UNSET) return 0L
    return (currentBackoffMs - (nowMs - lastEmitMs)).coerceAtLeast(0L)
  }

  /**
   * Emits accumulated hits once the active backoff window elapses, or `null` when nothing is
   * pending. Safe to call even if a hit already flushed the window.
   */
  fun flush(nowMs: Long): OverBudgetReport? {
    if (pendingCount == 0 || lastEmitMs == UNSET) return null
    val elapsedSinceEmit = (nowMs - lastEmitMs).coerceAtLeast(0L)
    val report =
      OverBudgetReport(
        scope = scope,
        count = pendingCount,
        usageBytes = lastUsageBytes,
        peakUsageBytes = pendingPeakUsageBytes,
        budgetBytes = lastBudgetBytes,
        windowSeconds = elapsedSinceEmit / 1000L,
      )
    lastEmitMs = nowMs
    pendingCount = 0
    pendingPeakUsageBytes = -1L
    currentBackoffMs =
      if (nowMs - lastHitMs >= resetAfterMs) initialBackoffMs
      else (currentBackoffMs * 2L).coerceAtMost(maxBackoffMs)
    return report
  }

  companion object {
    const val DEFAULT_INITIAL_BACKOFF_MS: Long = 60_000L
    const val DEFAULT_MAX_BACKOFF_MS: Long = 30L * 60_000L
    const val DEFAULT_RESET_AFTER_MS: Long = 10L * 60_000L
    private const val UNSET: Long = Long.MIN_VALUE
  }
}

/**
 * Gates the full release an over-budget callback triggers. Android may call back up to once a
 * second while the app stays over budget; once the caches are empty, releasing again only throws
 * away what the next frames rebuilt (Coil's decoded bitmaps, the document cache) and churns. A
 * release runs at most once per [minIntervalMs], across both [BudgetScope]s; the callbacks in
 * between are still reported. Callers own threading (the budget `HandlerThread`).
 */
internal class OverBudgetReleaseGate(private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS) {
  private var lastReleaseMs: Long = UNSET

  /** True when a release should run at [nowMs], recording it. */
  fun tryRelease(nowMs: Long): Boolean {
    if (lastReleaseMs != UNSET && nowMs - lastReleaseMs < minIntervalMs) return false
    lastReleaseMs = nowMs
    return true
  }

  companion object {
    const val DEFAULT_MIN_INTERVAL_MS: Long = 30_000L
    private const val UNSET: Long = Long.MIN_VALUE
  }
}

/**
 * Gives memory back when the system asks for it ([ComponentCallbacks2.onTrimMemory]) or when the
 * process crosses its memory budget ([MemoryBudgetManager] on Android 17 QPR2+). The card pipeline
 * keeps several process-wide caches purely for speed — encoded card documents, captured design and
 * launcher templates, built icon glyphs — and every one of them can be rebuilt on demand, so none
 * of them should outlive a request to trim.
 *
 * - While the UI is out of view ([ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN]) or the running
 *   process is under soft-limit pressure ([ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW]), the
 *   document cache shrinks to [HIDDEN_DOCUMENTS], about a screen's worth: coming back to the last
 *   board still skips its encodes.
 * - Once the process is in the background LRU list ([ComponentCallbacks2.TRIM_MEMORY_BACKGROUND]
 *   and above, [ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL],
 *   [ComponentCallbacks2.onLowMemory], or a [MemoryBudgetManager] over-budget signal) everything
 *   goes, along with the host's own caches ([install]'s `release`). A process that keeps less is
 *   less likely to be killed, and its next start is warm rather than cold.
 *
 * Live values are never cached here, so a card rebuilt after a trim still shows current data on its
 * first frame. Coil trims its own memory cache through its own callbacks, and hosts can also clear
 * it from [install]'s `release` callback.
 *
 * Whether [HIDDEN_DOCUMENTS] is enough shows in [onDocumentTrim]: each trim of the document cache
 * reports how full it was, and how many of the previous trim's dropped documents came back.
 */
object CardMemory {
  /** Card documents kept while the UI is hidden: about one phone screen of cards. */
  const val HIDDEN_DOCUMENTS: Int = 32

  private val installed = AtomicBoolean()

  /**
   * Told about each trim of [defaultCardDocumentCache] that dropped something or followed one that
   * did, with this trim's level and the previous trim's (-1 for none): for the host's analytics.
   * Called on the thread that trims (normally the main thread, or the memory-budget listener
   * thread).
   */
  @Volatile
  var onDocumentTrim: ((level: Int, previousLevel: Int, DocumentCacheTrim) -> Unit)? = null

  /**
   * Told about rate-limited [MemoryBudgetManager] over-budget windows (with exponential backoff and
   * per-window hit counts, kept apart per [BudgetScope]): for the host's analytics. Called on the
   * memory-budget listener thread after caches have been trimmed (or, within
   * [OverBudgetReleaseGate]'s interval of the last release, left alone).
   */
  @Volatile var onOverBudget: ((OverBudgetReport) -> Unit)? = null

  @Volatile private var previousLevel = -1

  /**
   * Registers [CardMemory]'s callbacks on [context]'s application, once per process. [release]
   * frees the host's own rebuildable caches when everything goes.
   */
  fun install(context: Context, release: () -> Unit = {}) {
    if (!installed.compareAndSet(false, true)) return
    val app = context.applicationContext
    app.registerComponentCallbacks(
      object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
          if (trim(level)) release()
        }

        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() {
          releaseAll()
          release()
        }
      },
    )
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
        Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.CINNAMON_BUN_2
    ) {
      runCatching { installMemoryBudgetListener(app, release) }
    }
  }

  @RequiresApi(Build.VERSION_CODES_FULL.CINNAMON_BUN_2)
  private fun installMemoryBudgetListener(context: Context, release: () -> Unit) {
    val manager = context.getSystemService(MemoryBudgetManager::class.java) ?: return
    val thread = HandlerThread("CardMemoryBudget").apply { start() }
    val handler = Handler(thread.looper)
    val gate = OverBudgetReleaseGate()
    val onBreach = {
      if (gate.tryRelease(SystemClock.elapsedRealtime())) {
        if (trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)) release()
      }
    }
    // Manifest budgets: the package's.
    listenForBudget(
      handler,
      OverBudgetBackoff(BudgetScope.Package),
      register = manager::registerPackageOverBudgetListener,
      usageBytes = { manager.packageCurrentUsageBytes },
      onBreach = onBreach,
    )
    // Runtime and `am memory-limiter manual -p` budgets: this process's.
    listenForBudget(
      handler,
      OverBudgetBackoff(BudgetScope.Process),
      register = manager::registerProcessOverBudgetListener,
      usageBytes = { manager.processCurrentUsageBytes },
      onBreach = onBreach,
    )
  }

  @RequiresApi(Build.VERSION_CODES_FULL.CINNAMON_BUN_2)
  private fun listenForBudget(
    handler: Handler,
    backoff: OverBudgetBackoff,
    register: (Looper, MemoryBudgetManager.OnOverBudgetListener) -> Unit,
    usageBytes: () -> Long,
    onBreach: () -> Unit,
  ) {
    var flushScheduled = false
    val flushRunnable = Runnable {
      flushScheduled = false
      backoff.flush(SystemClock.elapsedRealtime())?.let { report ->
        runCatching { onOverBudget?.invoke(report) }
      }
    }
    // Register on the listener's own thread, inside runCatching: registering from another thread
    // can hand the work to that looper, where a failure (no per-app memory cgroup, say) would
    // escape
    // this call and take down the budget thread instead of leaving the app without the listener.
    handler.post {
      runCatching {
        register(handler.looper) { budgetBytes ->
          onBreach()
          val usage = runCatching(usageBytes).getOrDefault(-1L)
          val nowMs = SystemClock.elapsedRealtime()
          val reports = backoff.onHit(nowMs, usage, budgetBytes)
          if (reports.isNotEmpty()) {
            if (flushScheduled) {
              handler.removeCallbacks(flushRunnable)
              flushScheduled = false
            }
            reports.forEach { report -> runCatching { onOverBudget?.invoke(report) } }
          } else if (!flushScheduled) {
            val delayMs = backoff.flushDelayMs(nowMs)
            if (delayMs > 0L) {
              flushScheduled = true
              handler.postDelayed(flushRunnable, delayMs)
            }
          }
        }
      }
    }
  }

  /** Trims for [level]; true when it released everything, so the host should too. */
  fun trim(level: Int): Boolean =
    when {
      level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
        trimDocuments(level, keep = 0)
        releaseAll()
        true
      }
      level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
        trimDocuments(level, keep = HIDDEN_DOCUMENTS)
        false
      }
      else -> false
    }

  private fun trimDocuments(level: Int, keep: Int) {
    val cache = defaultCardDocumentCache
    if (cache !is InMemoryCardDocumentCache) {
      cache.trimToSize(keep)
      return
    }
    val trim = cache.trim(keep)
    // The report's previous half is always the last trim's, even one that dropped nothing.
    val previous = previousLevel
    previousLevel = level
    if (trim.dropped > 0 || trim.previousDropped > 0) {
      runCatching { onDocumentTrim?.invoke(level, previous, trim) }
    }
  }

  /** Drops every rebuildable card cache. */
  fun releaseAll() {
    defaultCardDocumentCache.clear()
    CardDesignLibrary.releaseMemory()
    LauncherDesigns.releaseMemory()
    MdiIcons.releaseMemory()
  }
}
