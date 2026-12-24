package ee.schimke.terrazzo.dashboard

import android.app.Application
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.dashboard.DashboardScreen.AgentSessions
import ee.schimke.terrazzo.dashboard.DashboardScreen.CardHistory
import ee.schimke.terrazzo.dashboard.DashboardScreen.CardStudio
import ee.schimke.terrazzo.dashboard.DashboardScreen.Dashboard
import ee.schimke.terrazzo.dashboard.DashboardScreen.DraftLink
import ee.schimke.terrazzo.dashboard.DashboardScreen.Drafts
import ee.schimke.terrazzo.dashboard.DashboardScreen.Editor
import ee.schimke.terrazzo.shared.TerrazzoNavigation
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What opens over the dashboard, and that neither it nor the dashboard's place is lost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DashboardScreensTest {
  @get:Rule val compose = createComposeRule()

  private val card =
    CardConfig(
      "tile",
      buildJsonObject {
        put("type", "tile")
        put("entity", "light.hall")
      },
    )

  private lateinit var screens: DashboardBackStack
  private lateinit var list: LazyListState

  private fun show(): StateRestorationTester {
    val restoration = StateRestorationTester(compose)
    restoration.setContent {
      screens = rememberDashboardBackStack()
      TerrazzoNavigation(screens.screens, screens::back, DashboardScreen::contentKey) { screen ->
        if (screen == Dashboard) {
          list = rememberLazyListState()
          LazyColumn(state = list) { items(100) { Text("Card $it", Modifier.height(80.dp)) } }
        } else Text("Over: $screen")
      }
    }
    return restoration
  }

  @Test
  fun `back from a card's history returns to the same place on the dashboard`() {
    show()
    compose.runOnIdle { runBlocking { list.scrollToItem(40) } }

    compose.runOnIdle { screens.open(CardHistory(card)) }
    compose.onNodeWithText("Over: ${CardHistory(card)}").assertExists()
    compose.runOnIdle { screens.back() }

    compose.runOnIdle { assertEquals(40, list.firstVisibleItemIndex) }
  }

  @Test
  fun `every open screen, and the place under it, survives the activity being recreated`() {
    val restoration = show()
    val open =
      listOf(
        CardHistory(card),
        CardStudio(card),
        Editor,
        Drafts,
        AgentSessions(EditScope.section(1, 2, "Garage"), "home", "s1"),
        DraftLink("s2"),
      )
    compose.runOnIdle { runBlocking { list.scrollToItem(40) } }
    compose.runOnIdle { open.forEach(screens::open) }
    compose.waitForIdle()

    restoration.emulateSavedInstanceStateRestore()

    compose.runOnIdle { assertEquals(listOf(Dashboard) + open, screens.screens) }
    compose.runOnIdle { screens.backToDashboard() }
    compose.runOnIdle { assertEquals(40, list.firstVisibleItemIndex) }
  }

  @Test
  fun `closing a screen that is already leaving closes nothing under it`() {
    val stack = DashboardBackStack(listOf(Drafts, AgentSessions(sessionId = "s1")))
    stack.close(AgentSessions(sessionId = "s1"))
    stack.close(AgentSessions(sessionId = "s1"))
    assertEquals(listOf(Dashboard, Drafts), stack.screens)
  }

  @Test
  fun `a found draft takes the place of its link, so back from it is the dashboard`() {
    val stack = DashboardBackStack(listOf(Editor))
    stack.backToDashboard(DraftLink("s1"))
    stack.close(DraftLink("s1"), AgentSessions(sessionId = "s1"))
    assertEquals(listOf(Dashboard, AgentSessions(sessionId = "s1")), stack.screens)
    stack.back()
    stack.back()
    assertEquals(listOf<DashboardScreen>(Dashboard), stack.screens)
  }
}
