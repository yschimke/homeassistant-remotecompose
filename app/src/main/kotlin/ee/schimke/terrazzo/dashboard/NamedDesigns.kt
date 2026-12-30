package ee.schimke.terrazzo.dashboard

import android.content.Context
import android.util.Log
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.REMOTE_COMPOSE_CARD_TYPE
import ee.schimke.ha.model.remoteComposeDesignId
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Designs a dashboard names itself: a Remote Compose card's `design_id:`
 * (`custom:remote-compose-card`, as an agent's submitted dashboard writes it). The phone draws such
 * a card from that design, as it draws one the person switched to on this device
 * ([CardDesignOverride.designId], which still wins).
 *
 * A design only plays once the design sync keeps it, so a named design that isn't installed is
 * installed as a skin ([Skins.install]): the sync's own refresh, with the person's design token, so
 * a private `user:` design published to their design server account (`POST /api/my/designs`) is
 * listed and fetched. While this Home Assistant's Card Designs add-on is the design server, one it
 * lacks (it mirrors ha.coo.ee's library, not the designs published to a person's account there) is
 * installed from the person's own design server instead ([CardDesignChoice.account]), with their
 * design token, into that server's cache, which the dashboard reads too ([withAccountDesigns]).
 * Signed out of card designs on the phone, one the design server doesn't list for anyone signed out
 * is installed from the design account linked to this Home Assistant
 * ([CardDesignChoice.homeAccount]), through its `/api/terrazzo/account-designs` with Home
 * Assistant's own token, into that proxy's cache, which the dashboard reads as well. Installed, it
 * stays in [SkinStore], so every later start reads it from the cache before the first frame. One
 * that can't be installed draws its card's built-in converter, and [misses] says why, for the
 * card's debug label and the log.
 */
object NamedDesigns {
  private const val TAG = "NamedDesigns"

  /** The design [card] draws from: the person's own choice for it, else the one the card names. */
  fun designId(card: CardConfig, override: CardDesignOverride?): String? =
    override?.designId ?: remoteComposeDesignId(card)

  /**
   * The card a chosen design is matched for ([CardDesignTemplates.selectedDesignKeyFor]): a Remote
   * Compose card's inner card, whose entity the design binds.
   */
  fun selectedCard(card: CardConfig): CardConfig = remoteComposeInnerCard(card) ?: card

  /**
   * Every design id [cards] name, Remote Compose cards inside stacks, grids and conditionals too.
   */
  fun namedIn(cards: List<CardConfig>): Set<String> = buildSet {
    fun visit(element: JsonElement) {
      when (element) {
        is JsonObject -> {
          val type = (element["type"] as? JsonPrimitive)?.contentOrNull
          if (type == REMOTE_COMPOSE_CARD_TYPE)
            remoteComposeDesignId(CardConfig(type, element))?.let(::add)
          element.values.forEach(::visit)
        }
        is JsonArray -> element.forEach(::visit)
        else -> Unit
      }
    }
    cards.forEach { visit(it.raw) }
  }

  private const val LIBRARY_PREFS = "terrazzo.namedDesigns"
  private const val LIBRARY_KEY = "library"
  private val _library = MutableStateFlow<Set<String>?>(null)

  /**
   * The library designs (`library:<type>`) dashboards have named on this device, which
   * [CardDesignChoice.designIds] keeps whole for by-design resolution like a card switched to one.
   * Kept across starts, so a later start's first read already has them; it only grows.
   */
  fun libraryIds(context: Context): StateFlow<Set<String>> {
    if (_library.value == null) {
      val stored =
        context.applicationContext
          .getSharedPreferences(LIBRARY_PREFS, Context.MODE_PRIVATE)
          .getStringSet(LIBRARY_KEY, emptySet())
          .orEmpty()
      _library.compareAndSet(null, stored.toSet())
    }
    @Suppress("UNCHECKED_CAST")
    return _library as StateFlow<Set<String>>
  }

  /** Adds the library designs among [named] to [libraryIds], writing only when it grows. */
  internal fun keepLibrary(context: Context, named: Set<String>) {
    val library = named.filter(Skins::isLibrary)
    if (library.isEmpty()) return
    val current = libraryIds(context).value
    if (current.containsAll(library)) return
    val next = current + library
    _library.value = next
    context.applicationContext
      .getSharedPreferences(LIBRARY_PREFS, Context.MODE_PRIVATE)
      .edit()
      .putStringSet(LIBRARY_KEY, next)
      .apply()
  }

  private val _misses = MutableStateFlow<Map<String, String>>(emptyMap())

  /** Why each named design that couldn't be installed isn't drawn, by design id. */
  val misses: StateFlow<Map<String, String>> = _misses.asStateFlow()

  /**
   * Attempts this process made, by design id and the design configuration they were made under
   * (designs on or off, server, account): changing any of them tries again.
   */
  private val attempted = mutableSetOf<Pair<String, String>>()

  /**
   * Installs each of [named] that isn't [installed] yet, once per process for each design
   * configuration (so signing in, switching account or design server, or turning designs on tries
   * again). Library designs come with every sync. [installed] is read before each install, so a
   * caller keyed on [named] alone isn't restarted (and its other installs cancelled) when one
   * install lands.
   */
  suspend fun installMissing(
    context: Context,
    prefs: PreferencesStore,
    named: Set<String>,
    installed: () -> Set<String>,
  ) {
    // A library design comes with every sync, so nothing installs, but the sync and the cache read
    // only keep a library design whole when it is asked for by id: keep the ones dashboards name.
    keepLibrary(context, named)
    if (named.none { !Skins.isInstalled(it, installed()) }) return
    val choice = CardDesignSync.choice(context, prefs).first()
    val fallbacks = choice.fallbacks
    installMissing(
      named,
      installed,
      designsOn = choice.enabled,
      signedIn = choice.token.isNotBlank(),
      attemptScope = attemptScope(choice),
      fromAccount =
        fallbacks
          .takeIf { it.isNotEmpty() }
          ?.let { sources ->
            { id -> installFromFirst(sources, id) { Skins.install(context, it, id, alone = true) } }
          },
      viaAddOn = choice.account != null,
      viaHome = choice.homeAccount != null,
    ) {
      Skins.install(context, choice, it)
    }
  }

  /**
   * Installs [id] from the first of [sources] that has it, asking each in turn; the last answer
   * when none does (an unreachable one wins over a plain miss, so the reason says to try again).
   */
  internal suspend fun <S> installFromFirst(
    sources: List<S>,
    id: String,
    install: suspend (S) -> Skins.Installed,
  ): Skins.Installed {
    var result = Skins.Installed.Failed
    for (source in sources) {
      val answer = install(source)
      if (answer == Skins.Installed.Yes) return answer
      if (answer == Skins.Installed.Unreachable || result != Skins.Installed.Unreachable)
        result = answer
    }
    return result
  }

  /**
   * Installs each of [named] that can't be read from this phone's cache, trying again one that
   * failed before. [installMissing] goes by the list of installed designs, which still names a
   * design whose files are gone (the server stopped listing it for this account, say).
   *
   * A library design isn't installed: [sync] fetches the ones the cache lacks.
   */
  suspend fun installAgain(
    context: Context,
    prefs: PreferencesStore,
    named: Set<String>,
    sync: suspend (CardDesignChoice) -> Unit = {
      withContext(Dispatchers.IO) {
        CardDesignSync.refresh(context.applicationContext, it, force = false)
      }
    },
  ) {
    val choice = CardDesignSync.choice(context, prefs).first()
    val readable = if (choice.enabled) loadCardDesigns(context, choice).byDesign.ids else emptySet()
    val missing = named - readable
    if (missing.isEmpty()) return
    synchronized(attempted) { attempted.removeAll { (id, _) -> id in missing } }
    installMissing(context, prefs, missing) { readable }
    if (choice.enabled && missing.any(Skins::isLibrary)) {
      // Read again: [installMissing] has just kept these ids, which is what makes the sync ask for
      // them.
      sync(CardDesignSync.choice(context, prefs).first())
    }
  }

  /**
   * [installMissing] with its [install] step given. An install that is cancelled (the dashboard
   * left mid-download) isn't counted as an attempt, so the next visit tries again; any other
   * failure is, and says why in [misses].
   *
   * [fromAccount] installs what [install] couldn't from the [CardDesignChoice.fallbacks]: the
   * person's own design server while this Home Assistant's add-on is the server ([viaAddOn]), and
   * the design account linked to Home Assistant for a phone signed out of card designs ([viaHome]).
   */
  internal suspend fun installMissing(
    named: Set<String>,
    installed: () -> Set<String>,
    designsOn: Boolean,
    signedIn: Boolean,
    attemptScope: String = "$designsOn|$signedIn",
    fromAccount: (suspend (String) -> Skins.Installed)? = null,
    viaAddOn: Boolean = fromAccount != null,
    viaHome: Boolean = false,
    install: suspend (String) -> Skins.Installed,
  ) {
    for (id in named) {
      if (Skins.isInstalled(id, installed())) continue
      val attempt = id to attemptScope
      val first = synchronized(attempted) { attempted.add(attempt) }
      if (!first) continue
      val result =
        if (!designsOn) null
        else
          try {
            install(id).let { if (it == Skins.Installed.Yes) it else fromAccount?.invoke(id) ?: it }
          } catch (e: CancellationException) {
            synchronized(attempted) { attempted.remove(attempt) }
            throw e
          } catch (e: Exception) {
            Log.w(TAG, "installing $id failed", e)
            Skins.Installed.Failed
          }
      record(
        id,
        missReason(id, designsOn, signedIn, result, viaAddOn = viaAddOn, viaHome = viaHome),
      )
    }
  }

  /**
   * The configuration an install attempt was made under: whether designs are on, the server, the
   * Home Assistant whose add-on it is and the design server it stands in for, and the account (a
   * digest of the design token, never the token itself).
   */
  internal fun attemptScope(choice: CardDesignChoice): String =
    listOf(
        choice.enabled.toString(),
        choice.serverUrl.trimEnd('/'),
        choice.homeAssistant,
        choice.account?.serverUrl?.trimEnd('/').orEmpty(),
        choice.homeAccount?.serverUrl?.trimEnd('/').orEmpty(),
        if (choice.token.isBlank()) "" else Sha256.hex(choice.token.encodeToByteArray()),
      )
      .joinToString("|")

  /** Forgets this process's attempts and the misses they recorded: for tests. */
  internal fun resetAttempts() {
    synchronized(attempted) { attempted.clear() }
    _misses.value = emptyMap()
  }

  /**
   * Why named design [id] isn't drawn after its install ended in [result], or null when it is.
   * [viaAddOn]: this Home Assistant's add-on was asked first, then the person's own design server,
   * whose answer [result] and [signedIn] are. [viaHome]: the design account linked to Home
   * Assistant was asked too, for a phone signed out of card designs.
   */
  internal fun missReason(
    id: String,
    designsOn: Boolean,
    signedIn: Boolean,
    result: Skins.Installed?,
    viaAddOn: Boolean = false,
    viaHome: Boolean = false,
  ): String? {
    if (result == Skins.Installed.Yes) return null
    if (!designsOn) return "$id isn't drawn: card designs are off (no design server in Settings)"
    val subject =
      if (viaAddOn) "$id isn't in this Home Assistant's Card Designs add-on, and" else id
    return when {
      result == Skins.Installed.Unreachable ->
        "$subject couldn't be fetched: the card design server didn't answer (tried again when " +
          "the app next starts)"
      !signedIn && viaHome ->
        "$subject isn't shared, nor on the design account linked to this Home Assistant: sign " +
          "in to the card design server in Settings to draw a private design of your own"
      !signedIn ->
        "$subject isn't on the design server for anyone signed out: sign in to the card design " +
          "server in Settings to draw a private design"
      else ->
        "$subject isn't on the design server for this account (private to another account, or " +
          "not shared with it)"
    }
  }

  /**
   * Where each install outcome goes besides logcat: the app's in-app logs view, set once at start
   * (`TerrazzoApplication`).
   */
  @Volatile var logSink: (id: String, reason: String?) -> Unit = { _, _ -> }

  internal fun record(id: String, reason: String?) {
    _misses.update { if (reason == null) it - id else it + (id to reason) }
    if (reason == null) Log.i(TAG, "installed $id") else Log.w(TAG, reason)
    logSink(id, reason)
  }
}
