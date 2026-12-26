package ee.schimke.ha.embed

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import kotlinx.coroutines.flow.StateFlow

/** A person's Home Assistant as one app sees it: only what [scope] allows. */
interface Home {
  val scope: HomeScope
  val state: StateFlow<HomeState>

  /**
   * Runs [call] in Home Assistant, if [scope] allows it.
   *
   * @throws HomeCallException when it doesn't, or Home Assistant refuses or can't be reached.
   */
  suspend fun call(call: HaAction.CallService)

  /** Where [url], as an entity gives it (`/api/camera_proxy/…`), is and how to ask for it. */
  suspend fun picture(url: String): HomePicture?

  /** Stays connected while it runs, and returns when the sign-in has ended. */
  suspend fun run()

  /**
   * Makes a dashboard in Home Assistant from [plan], which the app then shows in place of its own
   * template: the person changes it there, as they would any dashboard. Needs [HomeState.terrazzo]
   * and an administrator.
   *
   * @throws HomeCallException when Home Assistant refuses.
   */
  suspend fun customise(plan: HomePlan)
}

/** What [Home] knows now. */
data class HomeState(
  val connection: HomeConnection = HomeConnection.Connecting,
  /** The entities in scope. */
  val snapshot: HaSnapshot = HaSnapshot(),
  val deviceNames: Map<String, String> = emptyMap(),
  /** Whether [snapshot] has been read from the home at all, so an empty one means it has none. */
  val loaded: Boolean = false,
  /** What the Terrazzo integration adds, or null in a home without it. */
  val terrazzo: TerrazzoCustomisation? = null,
)

enum class HomeConnection {
  Connecting,
  Connected,
  /** Not reached; [HomeState.snapshot] is the last one read. The app keeps trying. */
  Offline,
  SignedOut,
}

/**
 * What a person changed about this app in their own Home Assistant, in one with the Terrazzo
 * integration (from its marketplace, HACS). Without it an app shows its own template.
 */
data class TerrazzoCustomisation(
  /** The cards of the home's dashboard for this app, in place of the template's, if it has one. */
  val cards: List<CardConfig>? = null,
  /** Designs chosen for single cards, by [ee.schimke.ha.design.cardFingerprint]. */
  val designs: Map<String, String> = emptyMap(),
)

/** One picture: [url] to fetch, with [bearer] when it is the home's own, or [bytes] as they are. */
class HomePicture(val url: String?, val bearer: String? = null, val bytes: ByteArray? = null)

class HomeCallException(message: String, cause: Throwable? = null) :
  IllegalStateException(message, cause)
