package ee.schimke.terrazzo.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.a2ui.A2uiSurface
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.auth.TokenVault
import ee.schimke.terrazzo.core.cache.OfflineCache
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.di.HaSessionFactory
import ee.schimke.terrazzo.core.logs.LogStore
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.OpenDashboard
import ee.schimke.terrazzo.core.session.ReconnectBackoff
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.SessionWriteMode
import ee.schimke.terrazzo.core.session.refusalWhileLocked
import ee.schimke.terrazzo.core.session.terrazzo
import ee.schimke.terrazzo.image.HaImageStack
import ee.schimke.terrazzo.shared.AgentSetupStep
import ee.schimke.terrazzo.shared.ChatScreen
import ee.schimke.terrazzo.shared.DashboardChatState
import ee.schimke.terrazzo.shared.agentSetupStep
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where the home chat stands with Home Assistant, for its windows to show. */
sealed interface HomeChatStatus {
  data object Starting : HomeChatStatus

  /** Nobody is signed in, or the stored sign-in no longer works: the app's own screen does that. */
  data object SignedOut : HomeChatStatus

  /** Demo mode has no Home Assistant, so no agent. */
  data object Demo : HomeChatStatus

  /** Connecting for the first time, before the agent is known. */
  data class Connecting(val failed: Boolean) : HomeChatStatus

  data class SetUp(val step: AgentSetupStep) : HomeChatStatus

  data object Ready : HomeChatStatus
}

/**
 * The home chat, one for the process: the launcher's half-height window and the bubble are both
 * views of it. An expanded bubble's activity is destroyed each time it collapses, so the thread,
 * the conversation and a reply on its way live here instead.
 *
 * It holds a connection of its own, open only while a window shows it ([attach]) or a reply is
 * awaited. Everything here runs on the main thread, as the Compose state it feeds does.
 */
@SingleIn(AppScope::class)
@Inject
class HomeChats(
  private val context: Context,
  private val offlineCache: OfflineCache,
  private val sessionFactory: HaSessionFactory,
  private val tokenVault: TokenVault,
  private val preferences: PreferencesStore,
  private val connectionPolicy: LanConnectionPolicy,
  private val imageStack: HaImageStack,
  private val store: HomeChatStore,
  private val writeMode: SessionWriteMode,
  logStore: LogStore,
) {
  private val scope =
    CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) +
      logStore.coroutineExceptionHandler

  var status: HomeChatStatus by mutableStateOf(HomeChatStatus.Starting)
    private set

  var session: HaSession? by mutableStateOf(null)
    private set

  var chat: DashboardChatState by mutableStateOf(newChat())
    private set

  var agent: DashboardAgent by mutableStateOf(DashboardAgent.Off)
    private set

  /** What an administrator can choose from; null for anyone else. */
  var options: List<AgentOption>? by mutableStateOf(null)
    private set

  /** The home's snapshot, for what [HaSession.liveStates] leaves out: units, areas and names. */
  var loaded: HaSnapshot? by mutableStateOf(null)
    private set

  /** Whether messages go through now. */
  var connected by mutableStateOf(false)
    private set

  /** The chosen agent is being set up in Home Assistant. */
  var choosing by mutableStateOf(false)
    private set

  var setupProblem by mutableStateOf<String?>(null)
    private set

  private var windows = 0
  private var follower: Job? = null
  private var parking: Job? = null

  /**
   * The dashboard the chat is shown over, asked as each message goes; null from the launcher icon
   * and the bubble, which have none behind them.
   */
  var over: (() -> OpenDashboard)? = null

  /**
   * A window shows the chat: connects, or keeps the connection. Pair with [detach]. [known] is the
   * agent as the app already read it, so the chat shows at once and connects behind it.
   */
  fun attach(known: DashboardAgent? = null) {
    windows++
    if (known?.chatAvailable == true && !signingOut && !agent.chatAvailable) {
      agent = known
      status = HomeChatStatus.Ready
    }
    parking?.cancel()
    ChatBubble.read(context)
    startFollowing()
  }

  /** A window has gone. The connection outlasts a move to the bubble, and a reply on its way. */
  fun detach() {
    windows--
    if (windows > 0) return
    parking?.cancel()
    parking = scope.launch {
      delay(HANDOVER)
      withTimeoutOrNull(REPLY_WAIT) { snapshotFlow { chat.busy }.first { !it } }
      follower?.cancel()
      follower = null
      connected = false
      session?.disconnect()
    }
  }

  /** Debug builds: chat on [injected], a session signed in by a test. */
  fun use(injected: HaSession) {
    follower?.cancel()
    follower = null
    session = injected
    startFollowing()
  }

  /** The app is still deleting the sign-in this would otherwise connect with. */
  private var signingOut = false

  /**
   * Signing out: forgets the conversation and removes the bubble, which shows what was said. The
   * chat stays signed out until [signedOut] says the stored sign-in is gone.
   */
  fun clear() {
    follower?.cancel()
    follower = null
    val old = session
    session = null
    connected = false
    agent = DashboardAgent.Off
    options = null
    loaded = null
    chat = newChat()
    signingOut = true
    status = HomeChatStatus.SignedOut
    ChatBubble.remove(context)
    scope.launch {
      withContext(Dispatchers.IO) { store.write(old?.baseUrl.orEmpty(), emptyList()) }
      old?.close()
    }
  }

  /** The old sign-in is deleted: a window opened or returned to from now on may use a new one. */
  fun signedOut() {
    signingOut = false
  }

  private fun startFollowing() {
    if (signingOut || windows == 0 || follower?.isActive == true) return
    follower = scope.launch { follow() }
  }

  /** Empties the one chat, here and for the agent, which starts the next turn afresh. */
  fun reset() {
    chat.startNew()
    ChatBubble.read(context)
  }

  /**
   * A window is back in front, from a setup page or from signing in: asks Home Assistant how the
   * agent stands, connecting first when the chat was signed out.
   */
  fun check() {
    startFollowing()
    if (connected && !choosing) scope.launch { readAgent() }
  }

  /**
   * Has Terrazzo's chats use [agentId], able to switch devices when [control]. Home Assistant
   * reloads the agent with its new tools, so it is asked until the agent is back.
   */
  fun choose(agentId: String, control: Boolean, onChosen: () -> Unit) {
    val terrazzo = session?.terrazzo ?: return
    if (choosing) return
    choosing = true
    setupProblem = null
    scope.launch {
      try {
        terrazzo.chooseAgent(agentId, control)
        repeat(AGENT_RELOAD_TRIES) {
          readAgent()
          if (agent.agentId == agentId && agent.chatAvailable) {
            onChosen()
            return@launch
          }
          delay(1.seconds)
        }
        setupProblem = "Home Assistant is taking a while to start this agent. Try again."
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        setupProblem = "Home Assistant couldn't set that agent up: ${e.message ?: "try again"}"
      } finally {
        choosing = false
      }
    }
  }

  /** Sends [said] as a spoken turn; the reply's words, or null when none came. */
  suspend fun say(said: String): String? {
    val asked = chat
    // Sent from here, so stopping the voice doesn't cancel a question already on its way.
    return scope
      .async {
        spoken = true
        try {
          val before = asked.lines.size
          asked.send(said, ChatScreen(), onDraft = {})
          asked.lines.drop(before).lastOrNull { !it.fromPerson }?.text
        } finally {
          spoken = false
        }
      }
      .await()
  }

  private var spoken = false

  private fun newChat(): DashboardChatState =
    DashboardChatState { text, _, _, conversationId, sessionId ->
      ask(text, conversationId, sessionId)
    }
    .also { it.scope = scope }

  private suspend fun ask(
    text: String,
    conversationId: String?,
    sessionId: String?,
  ): DashboardChatReply {
    val terrazzo = session?.terrazzo ?: throw IllegalStateException("not connected")
    val locked = !(writeMode.writeMode.value ?: preferences.permanentWriteMode.first())
    agent.refusalWhileLocked(locked, conversationId, sessionId)?.let {
      return it
    }
    val reply =
      terrazzo.homeChat(
        text,
        conversationId,
        sessionId,
        homeAware = agent.homeChat,
        spoken = spoken,
        // Home Assistant forgets a conversation after five minutes; this chat goes on.
        history = chat.lines.dropLast(1).filter { !it.error }.takeLast(MAX_HISTORY),
        a2uiCatalogs = listOf(A2uiSurface.HA_CATALOG_ID, A2uiSurface.BASIC_CATALOG_ID),
        controlsLocked = locked,
        over = over?.invoke(),
      )
    // The bubble is collapsed (or the window closed on it): it says there is a reply.
    if (windows == 0) ChatBubble.replied(context, agent.displayName, reply.speech)
    return reply
  }

  /** Signs in as the app is, connects, and keeps the connection and the agent current. */
  private suspend fun follow() {
    val session = session ?: signIn() ?: return
    this.session = session
    chat.restore(withContext(Dispatchers.IO) { store.read(session.baseUrl) })
    if (!agent.chatAvailable) status = HomeChatStatus.Connecting(failed = false)
    coroutineScope {
      launch { keepConnected(session) }
      launch {
        snapshotFlow { chat.lines.toList() }
          .drop(1)
          .collect { lines -> withContext(Dispatchers.IO) { store.write(session.baseUrl, lines) } }
      }
      launch {
        session.needsReauth.first { it }
        status = HomeChatStatus.SignedOut
      }
      launch {
        session.connectionStatus.collect { now ->
          connected = now == SessionConnectionStatus.Connected
          when {
            connected -> {
              imageStack.setAuth(session.baseUrl, session.accessToken)
              readAgent()
              loaded = runCatching { session.loadSnapshot() }.getOrNull() ?: loaded
            }
            now == SessionConnectionStatus.Failed && status is HomeChatStatus.Connecting ->
              status = HomeChatStatus.Connecting(failed = true)
          }
        }
      }
    }
  }

  private suspend fun signIn(): HaSession? {
    if (preferences.demoModeNow()) {
      status = HomeChatStatus.Demo
      return null
    }
    val baseUrl = offlineCache.lastInstance()
    if (baseUrl == null || tokenVault.get(baseUrl) == null) {
      status = HomeChatStatus.SignedOut
      return null
    }
    return sessionFactory.create(baseUrl, accessToken = null)
  }

  private suspend fun keepConnected(session: HaSession) {
    val backoff = ReconnectBackoff()
    while (true) {
      if (session.connectionStatus.value != SessionConnectionStatus.Connected)
        try {
          session.connect()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // Its status says so; tried again below.
        }
      if (session.connectionStatus.value == SessionConnectionStatus.Connected) backoff.reset()
      else {
        if (session.needsReauth.value) awaitCancellation()
        // The network coming back tries again at once.
        val network = connectionPolicy.networkChanges.value
        withTimeoutOrNull(backoff.next()) {
          connectionPolicy.networkChanges.first { it != network }
        }
        continue
      }
      session.connectionStatus.first { it != SessionConnectionStatus.Connected }
    }
  }

  private suspend fun readAgent() {
    val terrazzo = session?.terrazzo ?: return
    val integration: TerrazzoIntegration?
    try {
      integration = terrazzo.terrazzoIntegration()
      agent = terrazzo.dashboardAgent()
      options = if (integration is TerrazzoIntegration.Installed) terrazzo.agentOptions() else null
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      return // The connection dropped; asked again on the next one.
    }
    val step = agentSetupStep(integration, agent, options)
    status = if (step == null) HomeChatStatus.Ready else HomeChatStatus.SetUp(step)
  }

  private companion object {
    /** How long the connection waits for the next window: a sheet closing into the bubble. */
    val HANDOVER = 5.seconds
    /** As long as one turn may take. */
    val REPLY_WAIT = 3.minutes
    const val AGENT_RELOAD_TRIES = 20
    /** Lines said before that go with a message; the integration keeps no more. */
    const val MAX_HISTORY = 20
  }
}
