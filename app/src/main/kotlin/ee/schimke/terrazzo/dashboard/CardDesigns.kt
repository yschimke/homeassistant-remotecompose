package ee.schimke.terrazzo.dashboard

import android.content.Context
import android.os.Trace
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.ha.client.DESIGN_ACCOUNT_PATH
import ee.schimke.ha.client.design.DesignsById
import ee.schimke.ha.client.design.ResolvedDesigns
import ee.schimke.ha.client.design.UsageSource
import ee.schimke.ha.client.design.privateDesignServerUrl
import ee.schimke.ha.client.isDesignAccountServer
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.design.CardDesignOverrides
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignQuery
import ee.schimke.ha.design.DesignStore
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.design.DeviceMatch
import ee.schimke.ha.design.GeneratedDesigns
import ee.schimke.ha.design.StoredManifest
import ee.schimke.ha.design.cardDevice
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.CardTemplatePlayback
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.preloadForComposePlayer
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Which card designs this app wants from the design server: those for the user's palette and card
 * style, in either light or dark, of their preferred variant (and `default` to fall back on), by
 * their preferred author (and the built-in library's). The sync downloads what [queries] match out
 * of the whole manifest; the dashboard prefers designs in [prefer]'s order.
 */
data class CardDesignChoice(
  val serverUrl: String,
  val style: ThemeStyle,
  val cardStyle: HaUberTheme,
  val variant: String = DesignKey.DEFAULT_VARIANT,
  /** Preferred author, or blank for the built-in designs only. */
  val author: String = "",
  /** The user's per-card and per-card-type departures, whose designs are fetched too. */
  val overrides: CardDesignOverrides = CardDesignOverrides(),
  /**
   * The server's device token, so the manifest lists the user's private designs; blank for none.
   */
  val token: String = "",
  /** The skins installed on this device ([SkinStore]), library skins aside. */
  val skins: Set<String> = emptySet(),
  /**
   * Library designs dashboards name by `design_id:` ([NamedDesigns.libraryIds]): kept whole like a
   * library skin a card was switched to, so the named one draws rather than the preferred author's.
   */
  val namedLibrary: Set<String> = emptySet(),
  /**
   * The card styles installed on this device ([CardStyleStore]), the built-in ones aside: the sync
   * keeps their designs too, so switching to one draws at once, offline included.
   */
  val cardStyles: Set<String> = emptySet(),
  /**
   * The Home Assistant (base URL) whose own design add-on [serverUrl] is, reached through it with
   * its access token in place of [token]; blank for a design server elsewhere.
   */
  val homeAssistant: String = "",
  /**
   * With [homeAssistant]'s add-on as [serverUrl], the design server Settings names, which the
   * add-on stands in for: where a named design the add-on lacks comes from ([account]). Blank
   * otherwise.
   */
  val accountServerUrl: String = "",
  /**
   * The Home Assistant (base URL) this phone is connected to, when its Terrazzo integration holds a
   * linked card design account (`custom_components/terrazzo/design_account.py`); blank otherwise.
   * Signed out of card designs here, the account's private designs come through it ([homeAccount]).
   */
  val accountHome: String = "",
  /**
   * The Home Assistant whose access token goes with [serverUrl] when that is its account designs
   * proxy ([homeAccount]); blank otherwise. Unlike [homeAssistant], it says nothing about an
   * add-on.
   */
  val viaHome: String = "",
) {
  val enabled: Boolean
    get() = serverUrl.isNotBlank()

  /**
   * This choice with Home Assistant [haBaseUrl]'s design add-on as its server, when it has one (not
   * blank) and designs are on: its library mirrors ha.coo.ee's, with the person's own designs
   * beside it.
   */
  fun withPrivateServer(haBaseUrl: String): CardDesignChoice =
    if (haBaseUrl.isBlank() || !enabled) this
    else
      copy(
        serverUrl = privateDesignServerUrl(haBaseUrl) + "/designs/v1",
        homeAssistant = haBaseUrl,
        accountServerUrl = serverUrl,
      )

  /**
   * The person's own design server while this Home Assistant's add-on stands in for it, else null.
   * The add-on mirrors ha.coo.ee's library but not the designs published to a person's account
   * there, so a design a dashboard names (`user:…`) that the add-on lacks is installed from here
   * ([NamedDesigns]) and read from this server's own cache ([loadCardDesigns]). It carries the
   * person's design token ([token]), never Home Assistant's ([CardDesignSync.tokenFor]).
   */
  val account: CardDesignChoice?
    get() =
      if (homeAssistant.isBlank()) null
      else
        copy(
          serverUrl = accountServerUrl.ifBlank { PreferencesStore.DEFAULT_DESIGN_SERVER_URL },
          homeAssistant = "",
          accountServerUrl = "",
        )

  /**
   * The design account linked to [accountHome], read through that Home Assistant with its access
   * token, while this phone has no design token of its own and its design server (the account
   * server behind an add-on, else [serverUrl]) is ha.coo.ee, the only server Home Assistant links:
   * where a named private design comes from when the design server doesn't list it for a signed-out
   * phone ([NamedDesigns], [withAccountDesigns]). Null otherwise.
   */
  val homeAccount: CardDesignChoice?
    get() {
      if (accountHome.isBlank()) return null
      val personal = account ?: takeIf { homeAssistant.isBlank() } ?: return null
      if (!personal.enabled || personal.token.isNotBlank()) return null
      if (!isDesignAccountServer(personal.serverUrl)) return null
      return personal.copy(
        serverUrl = accountHome.trimEnd('/') + DESIGN_ACCOUNT_PATH,
        token = "",
        homeAssistant = "",
        accountServerUrl = "",
        accountHome = "",
        viaHome = accountHome,
      )
    }

  /**
   * Where a named design the design server doesn't have is looked for, in order: the person's own
   * design server behind an add-on ([account]), then the account linked to Home Assistant
   * ([homeAccount]).
   */
  val fallbacks: List<CardDesignChoice>
    get() = listOfNotNull(account, homeAccount)

  /**
   * This choice drawn from design library [channel] on ha.coo.ee ([DesignPreviewLinks]) when one is
   * set, in place of any other server, the Home Assistant add-on's included: a preview is a choice
   * the person made for now. Designs are on while it lasts, even if the server field is blank. No
   * credential goes with it: a channel serves no private designs, and the token saved for the usual
   * server must never be sent to ha.coo.ee ([CardDesignSync.tokenFor]).
   */
  fun withPreview(channel: String): CardDesignChoice =
    DesignPreviewLinks.serverUrl(channel)?.let {
      copy(
        serverUrl = it,
        homeAssistant = "",
        token = "",
        accountServerUrl = "",
        accountHome = "",
        viaHome = "",
      )
    } ?: this

  private val authors: List<String>
    get() = listOf(author.trim(), DesignEntry.BUILTIN_AUTHOR).filter { it.isNotEmpty() }.distinct()

  /** Every theme (`DesignKey.theme`) the dashboard draws in: its card styles', light and dark. */
  private val themes: List<String>
    get() {
      val styles = listOf(cardStyle) + (overrides.cardStyles + cardStyles).map(HaUberTheme::byId)
      return styles.flatMap(::themesOf).distinct()
    }

  /** The designs to download: every theme this palette and style draw in, by variant and author. */
  val queries: List<DesignQuery>
    get() {
      val variants = (listOf(variant) + overrides.variants + DesignKey.DEFAULT_VARIANT).distinct()
      // An installed skin comes whole for these themes: any variant or author.
      val whole = designIds.sorted()
      return themes.flatMap { theme ->
        variants.flatMap { v ->
          authors.map { DesignQuery(variant = v, author = it, theme = theme) }
        } + whole.map { DesignQuery(designId = it, theme = theme) }
      } + classicQueries(designIds)
    }

  /** Only [designIds], whole, in every theme the dashboard draws in: nothing of the library. */
  fun queriesFor(designIds: Set<String>): List<DesignQuery> =
    themes.flatMap { theme ->
      designIds.sorted().map { DesignQuery(designId = it, theme = theme) }
    } + classicQueries(designIds)

  /**
   * Those of [designIds] that people made, as the Classic card style draws them, when no card is in
   * that style: a person's design is published in it, and a card in a style the design lacks draws
   * that one ([DesignsById.find]). The library has every style.
   */
  private fun classicQueries(designIds: Set<String>): List<DesignQuery> =
    (themesOf(HaUberTheme.Classic) - themes.toSet()).flatMap { theme ->
      designIds.filterNot(Skins::isLibrary).sorted().map {
        DesignQuery(designId = it, theme = theme)
      }
    }

  /**
   * The skins kept whole beside [prefer]'s collapsed resolution: every installed skin, and the
   * library skins cards were switched to. A card switched to a skin that isn't installed draws as
   * if it weren't, and nothing of that skin is downloaded.
   */
  val designIds: Set<String>
    get() = skins + (overrides.designIds + namedLibrary).filter(Skins::isLibrary)

  /** The themes (`DesignKey.theme`) [cardStyle] draws in with this palette, light and dark. */
  fun themesOf(cardStyle: HaUberTheme): List<String> =
    listOf(false, true).map { CardDesignTemplates.bakedTheme(style, it, cardStyle) }.distinct()

  /** Between designs for one key, the preferred author's first. */
  val prefer: List<DesignQuery>
    get() = authors.map { DesignQuery(author = it) }
}

/**
 * Designs from the card design server, cached on disk by [CardDesignSync], keyed by [DesignKey],
 * and the variant to prefer. The cache starts with the designs the app ships for its built-in card
 * styles ([BuiltInCardDesigns]) until a server's library replaces them; a key the cache lacks is
 * fetched from the server by key ([CardDesignGeneration]), and its card draws through its converter
 * meanwhile. See [cardTemplateFor].
 */
data class CardDesigns(
  val byKey: Map<DesignKey, ByteArray> = emptyMap(),
  val variant: String = DesignKey.DEFAULT_VARIANT,
  /**
   * The server choice [byKey] was read for, once its cache has loaded; null with no server or
   * before the first read. Only then does a missing key mean the server lacks it.
   */
  val loadedFor: CardDesignChoice? = null,
  /**
   * Device-specific designs by key: a card whose entity's device matches one renders with it
   * instead of the generic design for the same key ([DeviceMatch.pick]).
   */
  val deviceByKey: Map<DesignKey, List<Pair<DeviceMatch, ByteArray>>> = emptyMap(),
  /**
   * The designs cards were switched to ([CardDesignOverride.designId]), whole: every cached entry
   * of each, whatever its author or variant.
   */
  val byDesign: DesignsById = DesignsById(),
) {
  /** The app palette these were read for ([DesignsById.find]). */
  val palette: String?
    get() = loadedFor?.style?.name
}

val LocalCardDesigns = staticCompositionLocalOf { CardDesigns() }

/**
 * The designs cached on disk for [choice]. It never touches the network: [CardDesignSync] fills the
 * cache from the server, and a cache with nothing in it yet (a new install, a server that has never
 * answered, or none configured) is first seeded with the designs the app ships for its built-in
 * card styles ([BuiltInCardDesigns]), so those draw whatever the server's state.
 */
suspend fun loadCardDesigns(context: Context, choice: CardDesignChoice): CardDesigns {
  val resolved =
    withContext(Dispatchers.IO) {
      val dir = CardDesignSync.storeDir(context, choice.serverUrl)
      BuiltInCardDesigns.seed(context, dir)
      val own =
        CardDesignSnapshot.read(dir, choice.prefer, choice.designIds)
          ?: run {
            val stamp = CardDesignSnapshot.manifestStamp(dir)
            CardDesignSync.cachedRepository(context, choice.serverUrl)
              .resolveAllWithDevices(prefer = choice.prefer, designIds = choice.designIds)
              .also { CardDesignSnapshot.write(dir, choice.prefer, choice.designIds, stamp, it) }
          }
      withAccountDesigns(context, choice, own)
    }
  return CardDesigns(
    resolved.byKey,
    choice.variant,
    choice,
    resolved.deviceByKey,
    resolved.byDesign,
  )
}

/**
 * [resolved] with the designs it lacks that [choice] keeps whole read from the caches of its
 * [CardDesignChoice.fallbacks]: the person's own design server while this Home Assistant's add-on
 * is the server, then the design account linked to Home Assistant for a signed-out phone, where
 * [NamedDesigns] installs a named design the server doesn't have. An earlier source's entry for a
 * design wins. Snapshotted as the main read is, since that cache's manifest can be as large.
 */
internal suspend fun withAccountDesigns(
  context: Context,
  choice: CardDesignChoice,
  resolved: ResolvedDesigns,
): ResolvedDesigns {
  var merged = resolved
  for (fallback in choice.fallbacks) {
    val missing = choice.designIds.filterNot(Skins::isLibrary).toSet() - merged.byDesign.ids
    if (missing.isEmpty()) break
    val dir = CardDesignSync.storeDir(context, fallback.serverUrl)
    if (!File(dir, "manifest.json").isFile) continue
    val found =
      CardDesignSnapshot.read(dir, emptyList(), missing)?.byDesign
        ?: run {
          val stamp = CardDesignSnapshot.manifestStamp(dir)
          val byDesign =
            CardDesignSync.cachedRepository(context, fallback.serverUrl).resolveByDesign(missing)
          CardDesignSnapshot.write(
            dir,
            emptyList(),
            missing,
            stamp,
            ResolvedDesigns(emptyMap(), emptyMap(), byDesign),
          )
          byDesign
        }
    if (found.ids.isEmpty()) continue
    merged = merged.copy(byDesign = DesignsById(found.entries + merged.byDesign.entries))
  }
  return merged
}

/**
 * The user's server designs, read from disk once per process and kept in memory, so a dashboard's
 * first frame already plays them. Reading them on the dashboard's own composition left every card
 * on its converter's capture for its first frames, then swapped to the server's design: a different
 * document, which can lay out differently (a grid's per-row count, its cells' sizes).
 *
 * [start] runs from the application's start, well before a dashboard composes; it reads again when
 * the choice changes or a sync stores new designs ([CardDesignSync.revision]).
 */
object CardDesignPreload {
  private val _designs = MutableStateFlow<CardDesigns?>(null)

  /** Trace section around each read, so a startup trace shows when the cards stop waiting. */
  private const val LOAD_SECTION = "harc:loadCardDesigns"
  private var loadCookie = 0

  /** The designs for the current choice; null until the first read from disk completes. */
  val designs: StateFlow<CardDesigns?> = _designs.asStateFlow()

  fun start(context: Context, prefs: PreferencesStore, scope: CoroutineScope) {
    scope.launch {
      CardDesignSync.choice(context, prefs)
        .distinctUntilChanged()
        .combine(CardDesignSync.revision) { choice, _ -> choice }
        .collectLatest { choice ->
          // Another choice's designs are the wrong ones (another variant, author or server):
          // drop them while this one reads. A sync for the same choice keeps them until then.
          if (_designs.value?.loadedFor != choice) _designs.value = null
          // Async: the read suspends, and may resume on another thread.
          val cookie = loadCookie++
          Trace.beginAsyncSection(LOAD_SECTION, cookie)
          try {
            // All of it on IO, so the store's own IO hops don't dispatch: run from the main
            // dispatcher, every design read was a round trip through the main looper, and a cold
            // start took about 2 s to finish.
            _designs.value = withContext(Dispatchers.IO) { loadCardDesigns(context, choice) }
          } finally {
            Trace.endAsyncSection(LOAD_SECTION, cookie)
          }
        }
    }
  }
}

/** How long a dashboard holds its cards for the first design read before using local designs. */
internal const val DESIGN_PRELOAD_WAIT_MS = 1_500L

/**
 * The preloaded designs ([CardDesignPreload]), or null while the first read is still running. It
 * waits at most [DESIGN_PRELOAD_WAIT_MS]: after that a slow or broken cache never holds the
 * dashboard back, and the cards draw through their converters until the read lands.
 *
 * Previews (inspection mode) never start the preload and don't advance the clock through the wait,
 * so they draw through their converters straight away instead of capturing the hold's spinner.
 */
@Composable
fun rememberPreloadedCardDesigns(): CardDesigns? {
  val preloaded by CardDesignPreload.designs.collectAsStateWithLifecycle()
  if (LocalInspectionMode.current) return preloaded ?: CardDesigns()
  var waitedOut by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    delay(DESIGN_PRELOAD_WAIT_MS)
    waitedOut = true
  }
  return preloaded ?: if (waitedOut) CardDesigns() else null
}

/** The user's per-card and per-card-type design overrides, kept on the device. */
val LocalCardDesignOverrides = staticCompositionLocalOf { CardDesignOverrides() }

/**
 * The design [card] renders with: the design the card was switched to ([designId]) when it has an
 * entry for the card's key (one made for the card's device first, else its generic one); otherwise
 * the server's design for its key in the preferred variant ([variant] when the card overrides it,
 * else the choice's), then in the `default` variant. A chosen design that is missing, revoked or
 * not fetched yet falls through to that same order. Null when the card has no template shape (an
 * unsupported type or config, or an entity not loaded yet), or when the server's design for its key
 * isn't cached yet (it is then fetched by key: [CardDesignGeneration]); those cards capture through
 * their converter. A selected custom card that uses a different card's key as its library anchor
 * never falls back to that anchor's generic design: it renders through its own converter until its
 * selection loads.
 *
 * A dashboard card counts towards template usage ([CardUsage]); [recordUsage] false is for samples
 * that aren't the user's cards (the card style picker).
 */
fun cardTemplateFor(
  context: Context,
  card: CardConfig,
  snapshot: HaSnapshot,
  designs: CardDesigns,
  style: ThemeStyle,
  dark: Boolean,
  registry: CardRegistry,
  cardStyle: HaUberTheme = HaUberTheme.Classic,
  variant: String? = null,
  recordUsage: Boolean = true,
  designId: String? = null,
  selectedCard: CardConfig = card,
): CardTemplatePlayback? {
  val originalKey =
    CardDesignTemplates.keyFor(card, snapshot, style, dark, registry, cardStyle = cardStyle)
  val key =
    (if (designId == null) originalKey
    else
      CardDesignTemplates.selectedDesignKeyFor(
        selectedCard,
        snapshot,
        style,
        dark,
        cardStyle = cardStyle,
      )) ?: return null
  val projected = designId != null && key != originalKey
  val (server, usedKey) =
    if (projected) {
      designs.byDesign
        .find(
          requireNotNull(designId),
          key.copy(variant = variant ?: designs.variant),
          cardDevice(card, snapshot),
          palette = designs.palette,
        )
        ?.let { (foundKey, bytes) -> bytes to foundKey } ?: (null to key)
    } else
      serverDesignFor(
        key,
        designs,
        variant = variant ?: designs.variant,
        device = cardDevice(card, snapshot),
        designId = designId,
      )
  designs.loadedFor?.let { CardDesignSources.record(it, key, fromServer = server != null) }
  if (recordUsage) {
    (context.applicationContext as? ee.schimke.terrazzo.TerrazzoGraphProvider)
      ?.graph
      ?.cardUsage
      ?.record(
        card,
        cardType = key.cardType,
        variant = usedKey.variant,
        style = key.cardStyle,
        source = if (server != null) UsageSource.Remote else UsageSource.Local,
      )
  }
  // Designs come only from the server. A key its cached designs lack is fetched by key, and the
  // card draws through its converter until it lands (or with no server, or none for the key).
  val bytes =
    server
      ?: run {
        if (!projected) designs.loadedFor?.let { CardDesignGeneration.request(context, it, key) }
        return null
      }
  // Designs read the player's display (Host density); fold this phone's in once.
  val metrics = context.resources.displayMetrics
  val folded =
    CardDesignTemplates.forDisplay(
      bytes,
      metrics.density,
      context.resources.configuration.fontScale,
    )
  return CardDesignTemplates.playback(card, folded, registry)
}

/**
 * The server design for [key] among [designs], with the key it was found under (so usage reports
 * the variant whose bytes were used), or null bytes and [key] when the server has none. In order:
 * the design the card was switched to ([designId]) when it has an entry for the key, a design made
 * for the card's [device], then the generic one; each in [variant] first, then `default`.
 */
internal fun serverDesignFor(
  key: DesignKey,
  designs: CardDesigns,
  variant: String,
  device: DeviceInfo?,
  designId: String? = null,
): Pair<ByteArray?, DesignKey> {
  val preferred = key.copy(variant = variant)
  val keys = listOf(preferred, key)
  return designId
    ?.let { designs.byDesign.find(it, preferred, device, designs.palette) }
    ?.let { (k, b) -> b to k }
    ?: keys.firstNotNullOfOrNull { k ->
      device?.let { DeviceMatch.pick(designs.deviceByKey[k].orEmpty(), it) }?.let { it to k }
    }
    ?: keys.firstNotNullOfOrNull { k -> designs.byKey[k]?.let { it to k } }
    ?: (null to key)
}

/**
 * Resolves [cards]' templates ahead of time, in order and off the main thread, exactly as each
 * card's slot will ([cardTemplateFor]): the server design's fold for this display, and the decode
 * for the player. A card then composes against warm caches instead of paying for both on the frame
 * it first scrolls on screen, which is what dropped frames on a cold start. A card the warm-up
 * hasn't reached yet resolves as before; one it is busy with waits for it rather than doing the
 * work twice ([CardDesignTemplates.forDisplay]).
 *
 * Cancellation stops between cards. A card that can't be resolved is skipped: its slot reports it.
 */
suspend fun warmCardTemplates(
  context: Context,
  cards: List<CardConfig>,
  snapshot: HaSnapshot,
  designs: CardDesigns,
  overrides: CardDesignOverrides,
  style: ThemeStyle,
  dark: Boolean,
  registry: CardRegistry,
  cardStyle: HaUberTheme,
) =
  withContext(Dispatchers.Default) {
    for (card in cards) {
      ensureActive()
      runCatching {
        val override = overrides.forCard(card)
        cardTemplateFor(
            context,
            CardDesignTemplates.designCard(card, snapshot, registry),
            snapshot,
            designs,
            style,
            dark,
            registry,
            override?.cardStyle?.let(HaUberTheme::byId) ?: cardStyle,
            variant = override?.variant,
            recordUsage = false,
            designId = NamedDesigns.designId(card, override),
            selectedCard = NamedDesigns.selectedCard(card),
          )
          ?.let { preloadForComposePlayer(it.bytes) }
      }
        .onFailure {
          android.util.Log.w("CardTemplateWarmup", "warm-up failed for ${card.type}", it)
        }
    }
  }

/**
 * Where this process's cards got their designs: the server, or the app's own library because the
 * server had none for the key. Kept on the device only; Settings shows it, so the gaps the server
 * should fill are visible.
 */
object CardDesignSources {
  private var choice: CardDesignChoice? = null
  private val fromServer = HashMap<DesignKey, Boolean>()

  /**
   * Records where [key]'s design came from under [choice], the server choice whose cache was
   * loaded. A different choice starts the record afresh: its server, variant or author may differ.
   */
  @Synchronized
  fun record(choice: CardDesignChoice, key: DesignKey, fromServer: Boolean) {
    if (choice != this.choice) {
      this.choice = choice
      this.fromServer.clear()
    }
    this.fromServer[key] = fromServer
  }

  /** How many distinct designs came from each source, and the keys the server lacked. */
  data class Summary(val server: Int, val local: List<DesignKey>)

  /** The record for [choice], empty when the last one recorded was for another. */
  @Synchronized
  fun summary(choice: CardDesignChoice? = this.choice): Summary {
    if (choice == null || choice != this.choice) return Summary(0, emptyList())
    val all = fromServer.entries.toList()
    return Summary(
      server = all.count { it.value },
      local = all.filter { !it.value }.map { it.key }.sortedBy { "${it.cardType} ${it.shape}" },
    )
  }
}

/**
 * On-disk [DesignStore]: `manifest.json` plus content-addressed `blobs/<sha256>.rc`. Not per HA
 * instance (designs hold no user data), so sign-out leaves it alone. Writes go to a temp file and
 * are renamed into place.
 */
class FileDesignStore(private val dir: File) : DesignStore {
  private val json = Json { ignoreUnknownKeys = true }

  override suspend fun readManifest(): StoredManifest? =
    withContext(Dispatchers.IO) {
      val file = File(dir, "manifest.json")
      if (!file.isFile) return@withContext null
      runCatching { json.decodeFromString(StoredManifest.serializer(), file.readText()) }
        .getOrNull()
    }

  override suspend fun writeManifest(manifest: StoredManifest) =
    withContext(Dispatchers.IO) {
      write(
        File(dir, "manifest.json"),
        json.encodeToString(StoredManifest.serializer(), manifest).encodeToByteArray(),
      )
    }

  override suspend fun readBlob(sha256: String): ByteArray? =
    withContext(Dispatchers.IO) { blob(sha256).takeIf { it.isFile }?.readBytes() }

  override suspend fun writeBlob(sha256: String, bytes: ByteArray) =
    withContext(Dispatchers.IO) { write(blob(sha256), bytes) }

  override suspend fun readGenerated(): GeneratedDesigns? =
    withContext(Dispatchers.IO) {
      val file = File(dir, GENERATED)
      if (!file.isFile) return@withContext null
      runCatching { json.decodeFromString(GeneratedDesigns.serializer(), file.readText()) }
        .getOrNull()
    }

  override suspend fun writeGenerated(designs: GeneratedDesigns) =
    withContext(Dispatchers.IO) {
      write(
        File(dir, GENERATED),
        json.encodeToString(GeneratedDesigns.serializer(), designs).encodeToByteArray(),
      )
    }

  private companion object {
    /** The designs fetched by key beside the manifest ([CardDesignGeneration]). */
    const val GENERATED = "generated.json"
  }

  private fun blob(sha256: String): File {
    require(sha256.all { it in '0'..'9' || it in 'a'..'f' }) { "not a sha256: $sha256" }
    return File(dir, "blobs/$sha256.rc")
  }

  private fun write(target: File, bytes: ByteArray) {
    val dir = requireNotNull(target.parentFile).apply { mkdirs() }
    // A unique temp file per write, so two writers can never clobber each other's partial file.
    val tmp = File.createTempFile("${target.name}.", ".tmp", dir)
    try {
      tmp.writeBytes(bytes)
      java.nio.file.Files.move(
        tmp.toPath(),
        target.toPath(),
        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
      )
    } finally {
      tmp.delete()
    }
  }
}
