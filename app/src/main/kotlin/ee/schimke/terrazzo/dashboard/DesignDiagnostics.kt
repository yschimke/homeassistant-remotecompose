package ee.schimke.terrazzo.dashboard

import android.util.Log
import ee.schimke.ha.client.design.RefreshResult
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Card design diagnostics, sent to the app's analytics backend (`CrashReporter.logEvent`, Firebase
 * Analytics where it is compiled in) so a design that doesn't draw on someone's phone can be
 * investigated from the server side: which design server the app reads, whether its sync worked,
 * why a design a dashboard names wasn't installed, and which cards fell back to their plain look.
 *
 * Only while the person has it on (Settings → Privacy → "Send card design diagnostics"); until they
 * choose, debug builds send and release builds don't. Events carry design ids, card types and the
 * kind of server, never entity ids, names, states, Home Assistant addresses or tokens.
 */
object DesignDiagnostics {
  private const val TAG = "DesignDiagnostics"

  /** Where events go; null sends nothing. Set by [install] while diagnostics are on. */
  @Volatile internal var sink: ((String, Map<String, Any>) -> Unit)? = null

  /** The server the app reads designs from now ([serverKind]), for events that don't know it. */
  @Volatile internal var server: String = "unknown"

  @Volatile internal var signedIn: Boolean = false

  /** Fallbacks already sent this process: each (design, card type, server) once. */
  private val fallbacksSent = ConcurrentHashMap.newKeySet<String>()

  /**
   * Starts following [enabled] (the person's choice, null meaning undecided, when [debugBuild]
   * decides), the [choice] of design server and [NamedDesigns.misses], sending to [send] while on.
   */
  fun install(
    scope: CoroutineScope,
    enabled: Flow<Boolean?>,
    debugBuild: Boolean,
    choice: Flow<CardDesignChoice>,
    send: (String, Map<String, Any>) -> Unit,
  ) {
    // The latest choice summary, so turning diagnostics on can send the state as it stands: the
    // misses and the choice were seen while off, and a miss isn't retried until something changes.
    var currentChoice: Map<String, Any>? = null
    scope.launch {
      enabled
        .map { it ?: debugBuild }
        .distinctUntilChanged()
        .collect { on ->
          sink = if (on) send else null
          logcat { Log.i(TAG, "card design diagnostics ${if (on) "on" else "off"}") }
          if (on) {
            currentChoice?.let { log("design_choice", it) }
            namedDesignChanges(emptyMap(), NamedDesigns.misses.value).forEach { (name, params) ->
              log(name, params)
            }
          }
        }
    }
    scope.launch {
      choice.map(::choiceSummary).distinctUntilChanged().collect { summary ->
        server = summary.getValue("server") as String
        signedIn = summary["signed_in"] == 1L
        currentChoice = summary
        log("design_choice", summary)
      }
    }
    scope.launch {
      var previous = emptyMap<String, String>()
      NamedDesigns.misses.collect { misses ->
        namedDesignChanges(previous, misses).forEach { (name, params) -> log(name, params) }
        previous = misses
      }
    }
  }

  /** A sync of [choice]'s designs ended in [result], its cached manifest listing [designs]. */
  fun sync(choice: CardDesignChoice, result: RefreshResult, designs: Int?) {
    log(
      "design_sync",
      buildMap {
        put("server", serverKind(choice))
        put("result", result.name.lowercase())
        designs?.let { put("designs", it.toLong()) }
        put("signed_in", if (choice.token.isNotBlank()) 1L else 0L)
      },
    )
  }

  /**
   * A card on a dashboard names design [designId] but drew its [cardType]'s plain look: once per
   * process for each design, card type and server.
   */
  fun fallback(designId: String, cardType: String) {
    if (sink == null) return
    val server = server
    if (!fallbacksSent.add("$designId|$cardType|$server")) return
    log(
      "design_fallback",
      mapOf(
        "design_id" to designId,
        "design_kind" to designKind(designId),
        "card_type" to cardType,
        "server" to server,
        "signed_in" to if (signedIn) 1L else 0L,
      ),
    )
  }

  internal fun log(name: String, params: Map<String, Any>) {
    val send = sink ?: return
    logcat { Log.i(TAG, "$name $params") }
    runCatching { send(name, params) }
      .onFailure { logcat { Log.w(TAG, "logging $name failed", it) } }
  }

  /** Logcat, which a plain JVM (a unit test) lacks: never let it stop the diagnostics. */
  private inline fun logcat(write: () -> Unit) {
    runCatching(write)
  }

  /** What a [CardDesignChoice] says about where designs come from: no addresses, no tokens. */
  internal fun choiceSummary(choice: CardDesignChoice): Map<String, Any> =
    mapOf(
      "server" to serverKind(choice),
      "signed_in" to if (choice.token.isNotBlank()) 1L else 0L,
      "skins" to choice.skins.size.toLong(),
      "named_library" to choice.namedLibrary.size.toLong(),
      "styles" to choice.cardStyles.size.toLong(),
    )

  /**
   * The kind of server [choice] reads: `off` (no design server), `preview` (a pull request's
   * channel), `addon` (this Home Assistant's Card Designs add-on), `ha_coo_ee` (the hosted one) or
   * `custom` (any other, never named).
   */
  internal fun serverKind(choice: CardDesignChoice): String =
    when {
      !choice.enabled -> "off"
      "/channels/" in choice.serverUrl -> "preview"
      choice.homeAssistant.isNotBlank() -> "addon"
      runCatching { URI(choice.serverUrl).host }.getOrNull() == "ha.coo.ee" -> "ha_coo_ee"
      else -> "custom"
    }

  /** A design id's kind: the part before its first colon (`user`, `pack`, `library`). */
  internal fun designKind(designId: String): String =
    designId.substringBefore(':', missingDelimiterValue = "other")

  /**
   * A coded [NamedDesigns.missReason]: why a named design wasn't installed, in a word the analytics
   * console can group by.
   */
  internal fun missCode(reason: String): String =
    when {
      "card designs are off" in reason -> "designs_off"
      "Card Designs add-on" in reason -> "not_in_addon"
      "signed out" in reason -> "signed_out"
      "for this account" in reason -> "not_for_account"
      else -> "other"
    }

  /** The events between [NamedDesigns.misses] [before] and [after]. */
  internal fun namedDesignChanges(
    before: Map<String, String>,
    after: Map<String, String>,
  ): List<Pair<String, Map<String, Any>>> = buildList {
    for ((id, reason) in after) {
      if (before[id] == reason) continue
      add(
        "design_named_miss" to
          mapOf(
            "design_id" to id,
            "design_kind" to designKind(id),
            "miss" to missCode(reason),
            "reason" to reason,
            "server" to server,
            "signed_in" to if (signedIn) 1L else 0L,
          ),
      )
    }
    for (id in before.keys - after.keys) {
      add(
        "design_named_ok" to
          mapOf("design_id" to id, "design_kind" to designKind(id), "server" to server),
      )
    }
  }
}
