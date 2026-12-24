package ee.schimke.terrazzo.chat

import android.app.Application
import ee.schimke.ha.client.dashboard.DashboardChatLine
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** The one chat survives the app being closed, for its own home, until it is reset. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], application = Application::class)
class HomeChatStoreTest {
  private fun store() = HomeChatStore(RuntimeEnvironment.getApplication())

  private val said =
    listOf(
      DashboardChatLine(fromPerson = true, text = "Is it warm?"),
      DashboardChatLine(fromPerson = false, text = "21 degrees."),
    )

  @Test
  fun whatWasSaidIsBackWithoutItsFailures() {
    val failure = DashboardChatLine(fromPerson = false, text = "No connection", error = true)
    store().write("http://ha", said + failure)
    assertEquals(said, store().read("http://ha"))
    assertEquals(emptyList(), store().read("http://another"))
  }

  @Test
  fun aResetRemovesIt() {
    store().write("http://ha", said)
    store().write("http://ha", emptyList())
    assertEquals(emptyList(), store().read("http://ha"))
  }
}
