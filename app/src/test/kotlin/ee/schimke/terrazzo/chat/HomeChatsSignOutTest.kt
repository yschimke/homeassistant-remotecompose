package ee.schimke.terrazzo.chat

import android.os.Looper
import ee.schimke.terrazzo.TerrazzoApplication
import ee.schimke.terrazzo.terrazzoGraph
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** Signing out while a chat window is open: it reads no stored sign-in until that is deleted. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], application = TerrazzoApplication::class)
class HomeChatsSignOutTest {
  @Test
  fun waitsForTheOldSignInToBeDeleted() {
    val graph = RuntimeEnvironment.getApplication().terrazzoGraph()
    val chats = graph.homeChats
    // Demo mode stands in for a sign-in: the chat says so as soon as it reads one.
    runBlocking { graph.preferencesStore.setDemoMode(true) }
    chats.attach()
    waitFor(chats, HomeChatStatus.Demo)

    chats.clear()
    chats.check()
    settle()
    assertEquals(HomeChatStatus.SignedOut, chats.status)

    chats.signedOut()
    chats.check()
    waitFor(chats, HomeChatStatus.Demo)
    chats.detach()
  }

  private fun waitFor(chats: HomeChats, status: HomeChatStatus) {
    repeat(100) {
      if (chats.status == status) return
      settle(20)
    }
    assertEquals(status, chats.status)
  }

  private fun settle(millis: Long = 500) {
    Thread.sleep(millis)
    shadowOf(Looper.getMainLooper()).idle()
  }
}
