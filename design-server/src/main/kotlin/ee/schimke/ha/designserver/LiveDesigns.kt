package ee.schimke.ha.designserver

import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.DeviceMatch
import ee.schimke.ha.designs.UiBuilderDesignCompiler
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/**
 * Why a live UI Builder revision couldn't be published for a publication, exposed to its owner in
 * `/my`, `/api/my/publications`, and the signed-in manifest so failures aren't hidden in server
 * logs.
 */
@Serializable
data class LiveDesignRefusal(
  val revision: Long,
  val message: String,
  val atEpochMs: Long = 0,
)

/**
 * A person's published UI Builder designs, kept at UI Builder's latest revision with no publish
 * step: edit a design on ui.coo.ee and the phone draws the edit.
 *
 * When a signed-in person's manifest or design list is read ([refresh]), each design they published
 * from UI Builder whose published copy is older than UI Builder's latest revision — or was built
 * with an older [UiBuilderDesignCompiler.COMPILER_VERSION] — is exported and published again,
 * exactly as `POST /api/my/designs` would ([publish]): the same check that they own or edit it, the
 * same templates for each theme of its card style, the same validation, under the same key, variant
 * and device. The store is the cache, by revision and compiler version: an unchanged design costs
 * one revision lookup a [checkEveryMs], and a revision that can't publish is remembered and not
 * retried until the design changes again.
 *
 * A read waits up to [waitMs] for the export, so the edit is usually in the very answer that found
 * it; a slower one finishes in the background and the next read serves it.
 *
 * A pinned publication ([Publication.pinned]: published at an explicit revision, or restored to an
 * earlier one) is left where it is until its owner follows the latest again.
 */
class LiveDesigns(
  private val holder: LibraryHolder,
  private val store: UserDesignStore,
  private val uiBuilder: UiBuilderIntegration,
  private val scope: CoroutineScope,
  private val clock: () -> Long = System::currentTimeMillis,
  private val checkEveryMs: Long = CHECK_EVERY_MS,
  private val waitMs: Long = WAIT_MS,
  private val compilerVersion: Int = UiBuilderDesignCompiler.COMPILER_VERSION,
) {
  private val checkedAt = ConcurrentHashMap<String, Long>()
  private val running = ConcurrentHashMap<String, Deferred<Unit>>()

  /** A revision of one person's publication that was refused for the design itself. */
  private data class Refusal(
    val login: String,
    val source: Source,
    val revision: Long,
    val compilerVersion: Int,
  )

  /** One publication's latest refusal key (one per owner + card style key + device). */
  private data class PublicationSlot(
    val login: String,
    val key: DesignKey,
    val device: DeviceMatch?,
  )

  private data class ActiveRefusal(
    val sourceDesignId: String,
    val refusal: LiveDesignRefusal,
  )

  /** Why each [Refusal] was refused. */
  private val refused = ConcurrentHashMap<Refusal, LiveDesignRefusal>()

  /** Latest refusal per publication, cleared when a newer publish or restore succeeds. */
  private val activeRefusals = ConcurrentHashMap<PublicationSlot, ActiveRefusal>()

  /** One update at a time: each may export and compile, and compiles run one at a time anyway. */
  private val updates = Mutex()

  /** The latest live-publish refusal for [login]'s publication ([key] in any theme), or null. */
  fun refusalFor(login: String, key: DesignKey, device: DeviceMatch?): LiveDesignRefusal? =
    activeRefusals[PublicationSlot(login.lowercase(), UserDesignStore.slotKey(key), device)]
      ?.refusal

  /** Every active live-publish refusal for [login], keyed by `user:<designId>` for the manifest. */
  fun refusalsFor(login: String): Map<String, String> {
    val lower = login.lowercase()
    return activeRefusals.entries
      .asSequence()
      .filter { it.key.login == lower }
      .associate { (_, active) ->
        DesignEntry.userDesignId(active.sourceDesignId) to
          "r${active.refusal.revision}: ${active.refusal.message}"
      }
  }

  /** Clear any remembered live-publish refusal after a manual publish or restore succeeds. */
  fun clearRefusal(login: String, key: DesignKey, device: DeviceMatch?) {
    activeRefusals.remove(
      PublicationSlot(login.lowercase(), UserDesignStore.slotKey(key), device),
    )
  }

  /**
   * Brings [login]'s published UI Builder designs up to date, at most once a [checkEveryMs] unless
   * [force] (a publication that just went back to following the latest).
   */
  suspend fun refresh(login: String, force: Boolean = false) {
    val key = login.lowercase()
    val now = clock()
    val job =
      running.compute(key) { _, current ->
        when {
          current != null && current.isActive -> current
          !force && now - (checkedAt[key] ?: Long.MIN_VALUE / 2) < checkEveryMs -> null
          else -> {
            checkedAt[key] = now
            scope.async { updates.withLock { update(login) } }
          }
        }
      } ?: return
    withTimeoutOrNull(waitMs) { runCatching { job.await() } }
  }

  /** One published card design: the UI Builder design, its key bar the theme, and its device. */
  private data class Source(val designId: String, val key: DesignKey, val device: DeviceMatch?)

  private suspend fun update(login: String) {
    val groups =
      store
        .designs(login)
        .filter { it.sourceDesignId != null && it.wearOf == null }
        .filter { it.entry.key.surface != DesignSurface.WearWidget }
        // Pinned to its revision, or restored to an earlier one: not the latest's to replace.
        .filterNot { store.pinned(login, it.entry.key, it.entry.device) }
        .groupBy {
          Source(
            it.sourceDesignId!!,
            UserDesignStore.slotKey(it.entry.key),
            it.entry.device,
          )
        }
    if (groups.isEmpty()) return
    val client = uiBuilder.client
    val listed = client.listedRevisions().getOrNull()
    val latest = mutableMapOf<String, Long?>()
    for ((source, designs) in groups) {
      val id = source.designId
      val slot = PublicationSlot(login.lowercase(), source.key, source.device)
      val revision =
        latest.getOrPut(id) {
          if (listed != null) listed[id] else client.revisionOf(id).getOrNull()
        } ?: continue
      val stored = designs.mapNotNull { it.revision }.maxOrNull()
      // Match `stored`'s max semantics: a theme removed from the library or failing per-theme
      // validation is left untouched by `publish()`, so taking the min would loop forever.
      val storedCompiler =
        designs.filter { it.revision == stored }.maxOfOrNull { it.compilerVersion } ?: 0
      if (stored != null && stored >= revision && storedCompiler >= compilerVersion) {
        activeRefusals.remove(slot)
        continue
      }
      val refusal = Refusal(login.lowercase(), source, revision, compilerVersion)
      refused[refusal]?.let { cached ->
        // Rehydrate visibility when a publication resumes following latest without a new edit.
        activeRefusals[slot] = ActiveRefusal(id, cached)
        continue
      }
      val request =
        PublishRequest(
          designId = id,
          key = designs.first().entry.key,
          variant = source.key.variant,
          revision = revision,
          device = source.device,
        )
      val result =
        try {
          publish(holder.current(), store, uiBuilder, login, request, pin = false) {
            // Still following this design once exported: not pinned or republished meanwhile.
            // By a stored design's own key: [Source.key] is already in its card style.
            it.follows(login, request.key, source.device, id)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          // An outage, not the design: tried again at the next check.
          System.err.println("live design $id@$revision for $login failed: ${e.message}")
          continue
        }
      when (result) {
        is Published.Done -> {
          activeRefusals.remove(slot)
          println("live design $id published at revision $revision for $login")
        }
        is Published.Refused -> {
          val info = LiveDesignRefusal(revision, result.message, clock())
          // A design that can't publish waits for its next edit. Anything else (UI Builder down,
          // an export or ownership lookup that failed) is tried again at the next check.
          if (result.final) {
            if (refused.size >= MAX_REFUSED) refused.clear()
            refused[refusal] = info
          }
          // A publication restored or pinned while this export ran answers Conflict; don't
          // reinstate a refusal on a publication that no longer follows this source.
          if (
            result.status != io.ktor.http.HttpStatusCode.Conflict &&
              store.follows(login, request.key, source.device, id)
          ) {
            activeRefusals[slot] = ActiveRefusal(id, info)
          }
          System.err.println("live design $id@$revision for $login refused: ${result.message}")
        }
      }
    }
  }

  companion object {
    /** How often one person's designs are checked against UI Builder. */
    const val CHECK_EVERY_MS: Long = 60_000

    /** How long a read waits for an export before answering with what is stored. */
    const val WAIT_MS: Long = 20_000

    /**
     * How long a signed-in manifest with live designs says it is good for, so an app polls it often
     * enough to pick up an edit (a 304 when nothing changed).
     */
    const val MANIFEST_TTL_SECONDS: Long = 5 * 60

    private const val MAX_REFUSED = 1_000
  }
}
