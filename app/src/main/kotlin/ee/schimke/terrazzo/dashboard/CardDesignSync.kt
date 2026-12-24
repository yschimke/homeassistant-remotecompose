package ee.schimke.terrazzo.dashboard

import android.content.Context
import android.util.Log
import androidx.lifecycle.lifecycleScope
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import ee.schimke.ha.client.design.DesignRepository
import ee.schimke.ha.client.design.DesignServerConfig
import ee.schimke.ha.client.design.RefreshResult
import ee.schimke.ha.client.design.cachedDesignRepository
import ee.schimke.ha.client.design.createDesignRepository
import ee.schimke.ha.design.DesignQuery
import ee.schimke.ha.design.DesignTags
import ee.schimke.ha.design.Sha256
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.di.AssistedWorkerFactory
import ee.schimke.terrazzo.di.WorkerKey
import ee.schimke.terrazzo.terrazzoGraph
import ee.schimke.terrazzo.ui.toThemeStyle
import ee.schimke.terrazzo.ui.toUberTheme
import ee.schimke.terrazzo.widget.WidgetActionRunner
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Background sync for the card design server. Designs change rarely, so the manifest is refreshed
 * by a nightly job that only runs while the device is charging and on an unmetered network; a
 * one-off sync runs whenever the [CardDesignChoice] changes, which downloads only the designs the
 * new choice needs. The dashboard itself never fetches: it reads what these jobs left on disk.
 */
object CardDesignSync {

  private val _revision = MutableStateFlow(0)

  /** Bumped whenever a sync stores designs, so a dashboard reads the cache again. */
  val revision: StateFlow<Int> = _revision.asStateFlow()

  internal fun stored() {
    _revision.update { it + 1 }
  }

  /** The user's [CardDesignChoice], from their settings and their card design overrides. */
  fun choice(context: Context, prefs: PreferencesStore): Flow<CardDesignChoice> =
    combine(
        prefs.designServerUrl,
        prefs.themeChoice,
        prefs.designVariant,
        prefs.designAuthor,
      ) { url, theme, variant, author ->
        CardDesignChoice(
          url.trim(),
          theme.palette.toThemeStyle(),
          theme.cardStyle.toUberTheme(),
          variant,
          author,
        )
      }
      .combine(context.terrazzoGraph().cardDesignOverrideStore.overrides) { choice, overrides ->
        choice.copy(overrides = overrides)
      }
      .combine(prefs.designToken) { choice, token -> choice.copy(token = token) }
      .combine(prefs.accountDesignHome) { choice, home -> choice.copy(accountHome = home) }
      .combine(prefs.privateDesignServer) { choice, ha -> choice.withPrivateServer(ha) }
      // A pull request's preview the person opened from a link wins over both servers.
      .combine(prefs.designPreviewChannel) { choice, channel -> choice.withPreview(channel) }
      .combine(context.terrazzoGraph().skinStore.installed) { choice, skins ->
        choice.copy(skins = skins)
      }
      .combine(context.terrazzoGraph().cardDesignOverrideStore.shared) { choice, shared ->
        // A Home Assistant selection names a private design on that home's add-on, never an id
        // to look up on a separately configured public server.
        if (choice.homeAssistant.isNotBlank()) choice.copy(skins = choice.skins + shared.values)
        else choice
      }
      .combine(context.terrazzoGraph().cardStyleStore.installed) { choice, styles ->
        choice.copy(cardStyles = styles)
      }
      .combine(NamedDesigns.libraryIds(context)) { choice, library ->
        choice.copy(namedLibrary = library)
      }

  /** Serializes refreshes across worker instances (WorkManager runs workers in-process). */
  internal val refreshLock = Mutex()

  private const val PERIODIC_WORK = "terrazzo.cardDesigns.nightly"
  private const val NOW_WORK = "terrazzo.cardDesigns.now"

  /**
   * Match the scheduled work to [serverUrl]: blank cancels everything (the feature is off);
   * otherwise keep the nightly job scheduled and, when [syncNow], fetch once as soon as there is a
   * network so a newly entered URL doesn't wait a day to take effect.
   */
  fun apply(context: Context, serverUrl: String, syncNow: Boolean = false) {
    val workManager = WorkManager.getInstance(context)
    if (serverUrl.isBlank()) {
      workManager.cancelUniqueWork(PERIODIC_WORK)
      workManager.cancelUniqueWork(NOW_WORK)
      return
    }
    val nightly =
      PeriodicWorkRequestBuilder<CardDesignSyncWorker>(1, TimeUnit.DAYS)
        .setConstraints(
          Constraints.Builder()
            .setRequiresCharging(true)
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build(),
        )
        .build()
    workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, nightly)
    if (syncNow) {
      val now =
        OneTimeWorkRequestBuilder<CardDesignSyncWorker>()
          .setConstraints(
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
          )
          .build()
      workManager.enqueueUniqueWork(NOW_WORK, ExistingWorkPolicy.REPLACE, now)
    }
  }

  /** Cache directory for [serverUrl]: one per server, so switching URLs never mixes manifests. */
  fun storeDir(context: Context, serverUrl: String): File =
    File(
      context.filesDir,
      "terrazzo/designs/${Sha256.hex(serverUrl.trimEnd('/').encodeToByteArray())}",
    )

  /** Repository that refreshes the designs [choice] keeps. Only the sync worker uses this. */
  internal fun networkRepository(
    context: Context,
    choice: CardDesignChoice,
    queries: List<DesignQuery> = choice.queries,
  ): DesignRepository =
    createDesignRepository(
      config =
        DesignServerConfig(
          baseUrl = choice.serverUrl,
          allowUnsigned = true,
          choice = queries,
          token = tokenFor(context, choice),
          userAgent = CardUsage.userAgent,
        ),
      store = FileDesignStore(storeDir(context, choice.serverUrl)),
      clock = System::currentTimeMillis,
    )

  /**
   * Refreshes, in each of [CardDesignChoice.fallbacks]' caches in turn (the person's own design
   * server behind an add-on, then the account linked to Home Assistant), the installed skins the
   * design server doesn't have: those [NamedDesigns] installed from there, kept current
   * (revocations included) as the main sync keeps its own. Null when there is no fallback, or the
   * server has every skin.
   */
  internal suspend fun refreshAccountDesigns(
    context: Context,
    choice: CardDesignChoice,
    force: Boolean = false,
  ): RefreshResult? {
    val skins = choice.skins.filterNot(Skins::isLibrary).toSet()
    if (skins.isEmpty() || choice.fallbacks.isEmpty()) return null
    var missing = skins - cachedRepository(context, choice.serverUrl).resolveByDesign(skins).ids
    var outcome: RefreshResult? = null
    for (fallback in choice.fallbacks) {
      if (missing.isEmpty()) break
      val result =
        networkRepository(context, fallback, fallback.queriesFor(missing)).refresh(force = force)
      if (outcome == null || result == RefreshResult.Updated || result == RefreshResult.Filled)
        outcome = result
      missing = missing - cachedRepository(context, fallback.serverUrl).resolveByDesign(missing).ids
    }
    return outcome
  }

  /**
   * Refreshes the configured design server, fallback account designs, and card fonts under
   * [refreshLock], notifying [CardDesignGeneration] and [revision] when new designs arrive, then
   * redraws all launcher widgets. Runs in [androidx.lifecycle.ProcessLifecycleOwner]'s scope so
   * leaving Settings while a refresh is in flight cannot cancel completion before [stored] and
   * widget updates run. With [force], bypasses the manifest TTL and backoff so edits or server
   * upgrades are fetched at once.
   */
  suspend fun refreshNow(
    context: Context,
    preferencesStore: PreferencesStore,
    force: Boolean = true,
  ): RefreshResult {
    val appContext = context.applicationContext
    val job =
      androidx.lifecycle.ProcessLifecycleOwner.get().lifecycleScope.async(
        kotlinx.coroutines.Dispatchers.IO,
      ) {
        val choice = choice(appContext, preferencesStore).first()
        if (!choice.enabled) return@async RefreshResult.Disabled
        val result = refresh(appContext, choice, force = force)
        ee.schimke.terrazzo.widget.WidgetRefreshScheduler(appContext).refreshAllNow()
        result
      }
    return job.await()
  }

  private val _refusals = MutableStateFlow<Map<String, String>>(emptyMap())

  /**
   * Active live-publish refusals reported by the design server in the signed-in manifest, keyed by
   * `designId` (`user:<id>`) to the server's reason.
   */
  val refusals: StateFlow<Map<String, String>> = _refusals.asStateFlow()

  internal suspend fun refresh(
    appContext: Context,
    choice: CardDesignChoice,
    force: Boolean,
  ): RefreshResult {
    val (designs, account) =
      refreshLock.withLock {
        val designs = networkRepository(appContext, choice).refresh(force = force)
        val account = refreshAccountDesigns(appContext, choice, force = force)
        // The fonts the designs name, beside them and under the same lock, since they share a
        // store: only faces the cache lacks are fetched.
        CardFonts.refresh(appContext, choice)
        designs to account
      }
    val manifest = FileDesignStore(storeDir(appContext, choice.serverUrl)).readManifest()?.manifest
    val nextRefusals = buildMap {
      for (fallback in choice.fallbacks) {
        val fallbackManifest =
          FileDesignStore(storeDir(appContext, fallback.serverUrl)).readManifest()?.manifest
        putAll(fallbackManifest?.refusals.orEmpty())
      }
      putAll(manifest?.refusals.orEmpty())
    }
    val previousRefusals = _refusals.value
    _refusals.value = nextRefusals
    for ((designId, reason) in nextRefusals) {
      if (previousRefusals[designId] != reason) {
        NamedDesigns.logSink(designId, "live update refused ($reason)")
      }
    }
    DesignDiagnostics.sync(choice, designs, manifest?.designs?.size)
    if (designs == RefreshResult.Updated) CardDesignGeneration.manifestStored()
    val combined = combineRefreshResults(designs, account)
    if (combined == RefreshResult.Updated || combined == RefreshResult.Filled) {
      stored()
    }
    return combined
  }

  internal fun combineRefreshResults(
    designs: RefreshResult,
    account: RefreshResult?,
  ): RefreshResult =
    when {
      designs == RefreshResult.Updated || account == RefreshResult.Updated -> RefreshResult.Updated
      designs == RefreshResult.Filled || account == RefreshResult.Filled -> RefreshResult.Filled
      designs == RefreshResult.Failed || account == RefreshResult.Failed -> RefreshResult.Failed
      designs == RefreshResult.Rejected || account == RefreshResult.Rejected ->
        RefreshResult.Rejected
      else -> designs
    }

  /**
   * The bearer for [choice]'s server: its Home Assistant's access token, minted as needed, for that
   * Home Assistant's own design add-on; the device token for any other.
   */
  internal fun tokenFor(context: Context, choice: CardDesignChoice): suspend () -> String {
    // The add-on, or the linked account's proxy (CardDesignChoice.homeAccount): Home Assistant's
    // own token, never the design token.
    val ha = choice.homeAssistant.ifBlank { choice.viaHome }
    if (ha.isBlank()) return { choice.token }
    val graph = context.terrazzoGraph()
    return { WidgetActionRunner.accessToken(graph, ha) }
  }

  /**
   * Every tag value the cached manifest for [serverUrl] offers, with counts: what the settings
   * pickers list. Null before a sync has stored a manifest.
   */
  suspend fun tags(context: Context, serverUrl: String): DesignTags? =
    if (serverUrl.isBlank()) null
    else
      FileDesignStore(storeDir(context, serverUrl)).readManifest()?.manifest?.designs?.let {
        DesignTags.of(it)
      }

  /** Read-only repository over the on-disk cache for [serverUrl]: no HTTP client at all. */
  fun cachedRepository(context: Context, serverUrl: String): DesignRepository =
    cachedDesignRepository(
      store = FileDesignStore(storeDir(context, serverUrl)),
      clock = System::currentTimeMillis,
    )
}

/** Refreshes the card design cache for the configured server, if one is configured. */
@AssistedInject
class CardDesignSyncWorker(
  @Assisted context: Context,
  @Assisted params: WorkerParameters,
  private val preferencesStore: PreferencesStore,
  private val cardUsage: CardUsage,
) : CoroutineWorker(context, params) {

  override suspend fun doWork(): Result {
    val choice = CardDesignSync.choice(applicationContext, preferencesStore).first()
    if (!choice.enabled) return Result.success()
    // `refresh` already respects the manifest TTL — within it, it only fetches designs the choice
    // needs and the cache lacks — and never throws for network trouble; a failed run just waits for
    // the next scheduled one.
    // The nightly and the on-change job can be due at the same moment; one refresh at a time per
    // process keeps them from writing the same cache files concurrently.
    val result = CardDesignSync.refresh(applicationContext, choice, force = false)
    // Yesterday's card usage goes up with the nightly refresh, only if the user shares it, and only
    // to the public library's server: a Home Assistant's own design add-on doesn't count usage.
    val sent =
      if (choice.homeAssistant.isNotBlank()) 0
      else runCatching { cardUsage.upload(choice.serverUrl) }.getOrDefault(0)
    Log.d(TAG, "card design sync: $result, usage days sent: $sent")
    return Result.success()
  }

  @AssistedFactory
  @ContributesIntoMap(
    AppScope::class,
    binding<AssistedWorkerFactory>(),
  )
  @WorkerKey(CardDesignSyncWorker::class)
  fun interface Factory : AssistedWorkerFactory {
    override fun create(context: Context, params: WorkerParameters): CardDesignSyncWorker
  }

  private companion object {
    const val TAG = "CardDesignSync"
  }
}
