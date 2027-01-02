package ee.schimke.terrazzo.dashboard

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.previews.Screen_CardDetails_Series
import ee.schimke.terrazzo.previews.Screen_DashboardView_Climate
import java.nio.ByteBuffer

/** A tap on a card with nothing of its own to press, on the phone's dashboard. */
val DashboardCardTapsTest by testSuite {
  robolectricTestSuite<DashboardCardTapsTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
        qualifiers = "w412dp-h915dp-mdpi"
      },
  )
}

internal class DashboardCardTapsTestContent :
  RobolectricTestSuiteContent({
    testFixture { CardTapsScreen() } asContextForEach
      {
        test("a chart opens its series together") {
          show { Screen_DashboardView_Climate() }
          compose.onNodeWithText("Open history in Home Assistant").assertDoesNotExist()
          val chart = hasContentDescription("dashboard-card:history-graph")
          compose
            .onNode(hasScrollToNodeAction() and !hasTestTag("section-tabs"))
            .performScrollToNode(chart)
          compose.onAllNodes(chart).onFirst().performClick()
          compose.waitForIdle()
          compose.onNode(hasText("7 d")).assertExists()
          compose.onNode(hasContentDescription("Chart of", substring = true)).assertExists()
        }

        test("the details chart every series and list each") {
          show { Screen_CardDetails_Series() }
          compose.onNodeWithContentDescription("Chart of Flow, Return").assertExists()
          compose.onNodeWithContentDescription("Chart of Hall humidity").assertExists()
          compose.onNodeWithContentDescription("States: Idle, Heating").assertExists()
          compose.onNodeWithText("Hall humidity").performScrollTo().assertExists()
        }
      }
  })

private class CardTapsScreen : JUnit4RulesContext() {
  val compose = rule(createComposeRule())

  fun show(screen: @Composable () -> Unit) {
    compose.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) { MaterialTheme { screen() } }
    }
    compose.waitForIdle()
  }

  init {
    // See DashboardSectionsTest: the first thread to hand Robolectric a buffer must be this one.
    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(4))
  }
}
