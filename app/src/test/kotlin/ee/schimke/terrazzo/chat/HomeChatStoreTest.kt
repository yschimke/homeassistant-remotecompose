package ee.schimke.terrazzo.chat

import android.app.Application
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.client.dashboard.DashboardChatLine
import kotlin.test.assertEquals
import org.robolectric.RuntimeEnvironment

/** The one chat survives the app being closed, for its own home, until it is reset. */
val HomeChatStoreTest by testSuite {
  robolectricTestSuite<HomeChatStoreTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class HomeChatStoreTestContent :
  RobolectricTestSuiteContent({
    test("what was said is back without its failures") {
      val failure = DashboardChatLine(fromPerson = false, text = "No connection", error = true)
      store().write("http://ha", said + failure)
      assertEquals(said, store().read("http://ha"))
      assertEquals(emptyList(), store().read("http://another"))
    }

    test("a reset removes it") {
      store().write("http://ha", said)
      store().write("http://ha", emptyList())
      assertEquals(emptyList(), store().read("http://ha"))
    }
  })

private fun store() = HomeChatStore(RuntimeEnvironment.getApplication())

private val said by lazy {
  listOf(
    DashboardChatLine(fromPerson = true, text = "Is it warm?"),
    DashboardChatLine(fromPerson = false, text = "21 degrees."),
  )
}
