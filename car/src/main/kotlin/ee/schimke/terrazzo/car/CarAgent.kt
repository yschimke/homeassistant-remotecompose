package ee.schimke.terrazzo.car

import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatLine
import ee.schimke.terrazzo.core.session.OpenDashboard
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.terrazzo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/** Whether the home can be asked something. */
sealed interface CarAgentStatus {
  data object Connecting : CarAgentStatus

  data object Ready : CarAgentStatus

  /** It can't be, and [reason] says why, with what to do about it. */
  data class Unavailable(val reason: String) : CarAgentStatus {
    companion object {
      val Demo = Unavailable("Demo mode has no assistant to ask. Sign in to your home to use it.")
      val Unreachable = Unavailable("Can't reach your home right now. Go back and try again.")
      val NotSetUp =
        Unavailable(
          "Your home has no assistant yet. When it's safe, set one up in Terrazzo on your phone.",
        )
      val Outdated =
        Unavailable(
          "Asking your home needs a newer Terrazzo integration. " +
            "When it's safe, update it in Home Assistant.",
        )
    }
  }

  companion object {
    /**
     * How [agent] stands once it is known. An integration from before the home chat ignores the
     * controls' lock: its agent could switch things while the car shows them locked, so it isn't
     * asked at all.
     */
    fun of(agent: DashboardAgent): CarAgentStatus =
      when {
        !agent.chatAvailable -> Unavailable.NotSetUp
        !agent.homeChat -> Unavailable.Outdated
        else -> Ready
      }
  }
}

/** The home's conversation agent, asked by voice from the car. */
interface CarAgent {
  /** How the agent stands, while collected: collecting is what keeps it connected. */
  val status: Flow<CarAgentStatus>

  /** The agent's words in answer to [question], or null when none came. */
  suspend fun ask(question: String): String?
}

/** [CarAgent] over [home]'s own connection, for a car that runs the app itself. */
class HomeCarAgent(private val home: CarHome) : CarAgent {
  private val agent = MutableStateFlow(DashboardAgent.Off)
  /** The home and the sign-in the conversation is under: another of either starts afresh. */
  private var talkingAs: Pair<String, Int>? = null
  private var conversation: String? = null
  private val said = mutableListOf<DashboardChatLine>()

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  override val status: Flow<CarAgentStatus> =
    home.session.flatMapLatest { session ->
      flow {
        emit(CarAgentStatus.Connecting)
        if (session == null) return@flow
        val terrazzo = session.terrazzo ?: return@flow emit(CarAgentStatus.Unavailable.Demo)
        emitAll(
          session.connectionStatus.flatMapLatest { connection ->
            flow {
              if (connection == SessionConnectionStatus.Failed) {
                emit(CarAgentStatus.Unavailable.Unreachable)
              } else if (connection != SessionConnectionStatus.Connected) {
                emit(CarAgentStatus.Connecting)
              } else {
                val found =
                  try {
                    terrazzo.dashboardAgent()
                  } catch (e: CancellationException) {
                    throw e
                  } catch (_: Exception) {
                    return@flow // The connection dropped; asked again on the next one.
                  }
                agent.value = found
                emit(CarAgentStatus.of(found))
              }
            }
          },
        )
      }
    }

  override suspend fun ask(question: String): String? {
    val session = home.session.value ?: return null
    val terrazzo = session.terrazzo ?: return null
    if (CarAgentStatus.of(agent.value) != CarAgentStatus.Ready) return null
    val asking = session.baseUrl to home.signIns
    if (asking != talkingAs) {
      talkingAs = asking
      conversation = null
      said.clear()
    }
    val reply =
      terrazzo.homeChat(
        question,
        conversation,
        sessionId = null,
        homeAware = true,
        spoken = true,
        // Home Assistant forgets a conversation after five minutes; a drive goes on.
        history = said.takeLast(MAX_HISTORY),
        controlsLocked = !home.unlocked.first(),
        over = OpenDashboard(home.state.value.dashboard?.urlPath, null, home.shownEntities()),
      )
    // An answer that comes after signing out belongs to nobody's conversation any more.
    if (asking != session.baseUrl to home.signIns) return null
    conversation = reply.conversationId
    if (!reply.error) {
      said += DashboardChatLine(fromPerson = true, text = question)
      said += DashboardChatLine(fromPerson = false, text = reply.speech)
    }
    return reply.speech.ifBlank { null }
  }

  private companion object {
    const val MAX_HISTORY = 20
  }
}
