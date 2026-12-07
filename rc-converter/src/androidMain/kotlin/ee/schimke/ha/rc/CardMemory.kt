package ee.schimke.ha.rc

import android.app.MemoryBudgetManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.HandlerThread
import androidx.annotation.RequiresApi
import ee.schimke.ha.rc.icons.mdi.MdiIcons
import java.util.concurrent.atomic.AtomicBoolean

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
    manager.registerProcessOverBudgetListener(thread.looper) { _ ->
      if (trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)) release()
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
