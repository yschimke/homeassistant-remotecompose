package ee.schimke.terrazzo.car

import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import ee.schimke.terrazzo.chat.HomeChatStatus
import ee.schimke.terrazzo.chat.HomeChats
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The phone app on a car's display, through Android Auto. The car asks the one home chat, so the
 * conversation is there on the phone after the drive.
 */
class PhoneCarAgent(private val chats: HomeChats, private val home: CarHome) : CarAgent {
  override val status: Flow<CarAgentStatus> = channelFlow {
    chats.attach()
    // The chat's state is Compose's, whose changes reach snapshotFlow only once something
    // applies them: the phone's screens do, and in a car there may be none.
    val writes = Channel<Unit>(Channel.CONFLATED)
    val observer = Snapshot.registerGlobalWriteObserver { writes.trySend(Unit) }
    launch { for (write in writes) Snapshot.sendApplyNotifications() }
    try {
      snapshotFlow { chats.carStatus() }.collect { send(it) }
    } finally {
      observer.dispose()
      chats.detach()
    }
  }
    .distinctUntilChanged()

  override suspend fun ask(question: String): String? =
    if (CarAgentStatus.of(chats.agent) != CarAgentStatus.Ready) null
    else chats.say(question, seeing = home.showing())?.ifBlank { null }

  private fun HomeChats.carStatus(): CarAgentStatus =
    when (val now = status) {
      HomeChatStatus.Starting -> CarAgentStatus.Connecting
      is HomeChatStatus.Connecting ->
        if (now.failed) CarAgentStatus.Unavailable.Unreachable else CarAgentStatus.Connecting
      HomeChatStatus.Ready -> if (connected) CarAgentStatus.of(agent) else CarAgentStatus.Connecting
      HomeChatStatus.Demo -> CarAgentStatus.Unavailable.Demo
      HomeChatStatus.SignedOut -> CarAgentStatus.Unavailable(SIGN_IN)
      is HomeChatStatus.SetUp -> CarAgentStatus.Unavailable.NotSetUp
    }
}

private const val SIGN_IN =
  "When it's safe, open Terrazzo on your phone and connect it to your home."

/** Signing in is for the phone: Android Auto only says so. */
internal fun signInOnPhone(screen: Screen): Template =
  MessageTemplate.Builder("$SIGN_IN Your dashboards then show here.")
    .setHeader(
      Header.Builder().setStartHeaderAction(Action.APP_ICON).setTitle("Terrazzo").build(),
    )
    .build()
