package ee.schimke.terrazzo.tv.home

import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.a2ui.A2uiSurface
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.OpenDashboard
import ee.schimke.terrazzo.core.session.ReconnectBackoff
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.terrazzo
import ee.schimke.terrazzo.discovery.HaInstance
import ee.schimke.terrazzo.shared.AgentSetupStep
import ee.schimke.terrazzo.shared.ChatScreen
import ee.schimke.terrazzo.shared.DashboardChatState
import ee.schimke.terrazzo.shared.agentSetupStep
import ee.schimke.terrazzo.tv.TvGraph
import ee.schimke.terrazzo.tv.signin.Pairing
import ee.schimke.terrazzo.tv.signin.PairingProblem
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the TV shows as a whole. */
sealed interface TvStage {
  /** Reading what the TV was signed in to. */
  data object Starting : TvStage

  /** No home yet; [expired] when there was one and Home Assistant no longer takes its sign-in. */
  data class SignedOut(val expired: Boolean = false) : TvStage

  data class Home(val session: HaSession) : TvStage
}

/** Where the agent chat stands. */
sealed interface TvAgent {
  data object Asking : TvAgent

  /** Demo mode has no Home Assistant, so no agent. */
  data object Demo : TvAgent

  data class SetUp(val step: AgentSetupStep) : TvAgent

  data class Ready(val agent: DashboardAgent) : TvAgent
}

/**
 * How [found] stands on a TV. An integration too old for the home chat needs an update first: it
 * doesn't know the controls' lock, so its agent could switch things while the TV shows them locked.
 */
internal fun agentStands(
  integration: TerrazzoIntegration?,
  found: DashboardAgent,
  options: List<AgentOption>?,
): TvAgent {
  val step = agentSetupStep(integration, found, options)
  return when {
    step != null -> TvAgent.SetUp(step)
    !found.homeChat -> TvAgent.SetUp(AgentSetupStep.Integration(update = true))
    else -> TvAgent.Ready(found)
  }
}

/**
 * The home the TV shows, one for the process: which home, its connection, its dashboards and its
 * agent. The connection is open while the app is on screen ([start] to [stop]). Everything here
 * runs on the main thread, as the Compose state it feeds does.
 */
@Stable
class TvHome(private val graph: TvGraph) {
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  var stage: TvStage by mutableStateOf(TvStage.Starting)
    private set

  var dashboards: List<DashboardSummary> by mutableStateOf(emptyList())
    private set

  var connected by mutableStateOf(false)
    private set

  var agent: TvAgent by mutableStateOf(TvAgent.Asking)
    private set

  /**
   * Whether the TV's remote may switch devices. Off each time the app is opened: anyone in the room
   * can pick the remote up, and a TV has no screen lock to ask for.
   */
  var unlocked by mutableStateOf(false)

  var chat by mutableStateOf(newChat())
    private set

  /** The dashboard on screen, which the chat is about, asked as each message goes. */
  var over: (() -> OpenDashboard?)? = null

  /** The next message was spoken, so its reply is written to be heard. */
  var spoken = false

  /** Activities on screen. A new one starts before the one it covers stops. */
  private var showing = 0
  private var follower: Job? = null

  init {
    scope.launch { resume() }
  }

  /** The app came on screen. */
  fun start() {
    showing++
    follow()
  }

  /** The app left the screen: controls lock again, and the connection closes. */
  fun stop() {
    if (--showing > 0) return
    unlocked = false
    follower?.cancel()
    follower = null
    connected = false
    val session = session ?: return
    scope.launch { session.disconnect() }
  }

  val session: HaSession?
    get() = (stage as? TvStage.Home)?.session

  /** Opens [injected] instead of the stored home: a session signed in by a test. */
  fun use(injected: HaSession) = open(injected)

  fun showDemo() {
    scope.launch {
      graph.prefs.setDemoMode(true)
      open(graph.sessions.createDemo())
    }
  }

  /** Forgets this home, its sign-in and what the TV kept of it. */
  fun signOut(expired: Boolean = false) {
    val old = session
    graph.pictureSession = null
    follower?.cancel()
    follower = null
    connected = false
    unlocked = false
    dashboards = emptyList()
    agent = TvAgent.Asking
    chat = newChat()
    stage = TvStage.SignedOut(expired)
    scope.launch {
      graph.prefs.setDemoMode(false)
      graph.prefs.setLastDashboard(null)
      if (old == null) return@launch
      runCatching { old.close() }
      if (old is DemoHaSession) return@launch
      withContext(Dispatchers.IO) {
        graph.tokens.clear(old.baseUrl)
        graph.cache.clearLastInstance()
        graph.cache.clearInstance(old.baseUrl)
        graph.clearPictures()
      }
    }
  }

  /** Signing in from a phone, over the [homes] found on the network. */
  fun pairing(homes: () -> List<HaInstance>): Pairing =
    Pairing(homes, check = ::checkHome) { home, code, clientId ->
      val tokens = graph.auth.exchangeCode(home, code, clientId)
      val refresh = tokens.refreshToken ?: error("Home Assistant returned no refresh token")
      withContext(Dispatchers.IO) {
        // The client first: the token refreshes only with it.
        graph.tokens.putClientId(home, clientId)
        graph.tokens.put(home, refresh)
        graph.cache.setLastInstance(home)
      }
      graph.prefs.setDemoMode(false)
      withContext(Dispatchers.Main) { open(graph.sessions.create(home, tokens.accessToken)) }
    }

  /** Whether Home Assistant answers at [home], from this TV. */
  private suspend fun checkHome(home: String) {
    (graph.policy.check(home) as? LanConnectionPolicy.Verdict.Deny)?.let {
      throw PairingProblem(it.reason)
    }
    val client = HttpClient(graph.engine) { install(HttpTimeout) { requestTimeoutMillis = 8_000 } }
    val answer =
      try {
        client.use { it.get("$home/manifest.json").bodyAsText() }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.i(TAG, "No answer while checking a home", e)
        throw PairingProblem("The TV can't reach $home. Check the address and try again.")
      }
    if ("Home Assistant" !in answer)
      throw PairingProblem("There is no Home Assistant at $home. Check the address and try again.")
  }

  private suspend fun resume() {
    if (graph.prefs.demoModeNow()) return open(graph.sessions.createDemo())
    val home =
      withContext(Dispatchers.IO) {
        graph.cache.lastInstance()?.takeIf { graph.tokens.get(it) != null }
      }
    if (stage != TvStage.Starting) return
    if (home == null) stage = TvStage.SignedOut() else open(graph.sessions.create(home, null))
  }

  private fun open(session: HaSession) {
    val old = this.session
    graph.pictureSession = session
    follower?.cancel()
    follower = null
    if (old != null && old !== session) scope.launch { runCatching { old.close() } }
    agent = if (session is DemoHaSession) TvAgent.Demo else TvAgent.Asking
    chat = newChat()
    dashboards = session.dashboardsNow() ?: graph.cache.dashboards(session.baseUrl) ?: emptyList()
    stage = TvStage.Home(session)
    follow()
  }

  private fun follow() {
    val session = session ?: return
    if (showing == 0 || follower?.isActive == true) return
    follower = scope.launch {
      coroutineScope {
        launch { keepConnected(session) }
        launch {
          session.needsReauth.first { it }
          // From outside this job, which signing out cancels.
          scope.launch { signOut(expired = true) }
        }
        launch {
          session.connectionStatus.collect { now ->
            connected = now == SessionConnectionStatus.Connected
            if (connected) {
              readDashboards(session)
              readAgent(session)
            }
          }
        }
      }
    }
  }

  private suspend fun keepConnected(session: HaSession) {
    val backoff = ReconnectBackoff()
    while (true) {
      if (session.connectionStatus.value != SessionConnectionStatus.Connected)
        try {
          session.connect()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.i(TAG, "Not connected; trying again", e)
        }
      if (session.connectionStatus.value == SessionConnectionStatus.Connected) backoff.reset()
      else {
        if (session.needsReauth.value) awaitCancellation()
        // The network coming back tries again at once.
        val network = graph.policy.networkChanges.value
        withTimeoutOrNull(backoff.next()) { graph.policy.networkChanges.first { it != network } }
        continue
      }
      session.connectionStatus.first { it != SessionConnectionStatus.Connected }
    }
  }

  private suspend fun readDashboards(session: HaSession) {
    try {
      dashboards = session.listDashboards()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.i(TAG, "Couldn't list the dashboards", e)
    }
  }

  /** Asks Home Assistant how its agent stands: after someone set one up elsewhere. */
  fun checkAgent() {
    val session = session ?: return
    scope.launch { readAgent(session) }
  }

  private suspend fun readAgent(session: HaSession) {
    if (session is DemoHaSession) return
    val terrazzo = session.terrazzo ?: return
    try {
      val integration = terrazzo.terrazzoIntegration()
      val found = terrazzo.dashboardAgent()
      val options =
        if (integration is TerrazzoIntegration.Installed) terrazzo.agentOptions() else null
      agent = agentStands(integration, found, options)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.i(TAG, "Couldn't read the agent", e) // Asked again on the next connection.
    }
  }

  private fun newChat(): DashboardChatState =
    DashboardChatState { text, _, _, conversationId, sessionId ->
      ask(text, conversationId, sessionId)
    }
    .also { it.scope = scope }

  /** Sends [text]; the reply's words, or null when none came. */
  suspend fun say(text: String, aloud: Boolean): String? {
    val asked = chat
    val before = asked.lines.size
    spoken = aloud
    try {
      asked.send(text, ChatScreen(), onDraft = {})
    } finally {
      spoken = false
    }
    return asked.lines.drop(before).lastOrNull { !it.fromPerson }?.text
  }

  private suspend fun ask(
    text: String,
    conversationId: String?,
    sessionId: String?,
  ): DashboardChatReply {
    val terrazzo = session?.terrazzo ?: error("not connected")
    // An integration without the home chat drops controlsLocked, so it is never asked.
    check((agent as? TvAgent.Ready)?.agent?.homeChat == true) { "the agent can't be asked yet" }
    return terrazzo.homeChat(
      text,
      conversationId,
      sessionId,
      homeAware = true,
      spoken = spoken,
      // Home Assistant forgets a conversation after five minutes; this chat goes on.
      history = chat.lines.dropLast(1).filter { !it.error }.takeLast(MAX_HISTORY),
      a2uiCatalogs = listOf(A2uiSurface.HA_CATALOG_ID, A2uiSurface.BASIC_CATALOG_ID),
      controlsLocked = !unlocked,
      over = over?.invoke(),
    )
  }

  private companion object {
    const val TAG = "TvHome"
    /** Lines said before that go with a message; the integration keeps no more. */
    const val MAX_HISTORY = 20
  }
}
