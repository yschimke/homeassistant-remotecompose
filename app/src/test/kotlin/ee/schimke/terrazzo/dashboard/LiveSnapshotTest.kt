package ee.schimke.terrazzo.dashboard

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LiveSnapshotTest {
  @get:Rule val compose = createComposeRule()

  private fun door(state: String) =
    HaSnapshot(states = mapOf("lock.door" to EntityState("lock.door", state)))

  /** The drafts inbox stays open while a door unlocks: its small previews must follow. */
  @Test
  fun statesFollowTheHomeAfterTheFirstRead() {
    val session = LiveSession()
    compose.setContent {
      val snapshot by
        rememberLiveSnapshot(session, null, initial = door("unknown")) { door("locked") }
      Text("door ${snapshot.states["lock.door"]?.state}")
    }
    compose.waitForIdle()
    compose.onNodeWithText("door locked").assertExists()

    session.liveStates.value = door("unlocked")

    compose.waitForIdle()
    compose.onNodeWithText("door unlocked").assertExists()
  }

  private class LiveSession : HaSession {
    override val baseUrl = "http://ha.test"
    override val connectionStatus = MutableStateFlow(SessionConnectionStatus.Connected)
    override val liveStates = MutableStateFlow<HaSnapshot?>(null)

    override suspend fun connect() = Unit

    override suspend fun listDashboards(): List<DashboardSummary> = emptyList()

    override suspend fun loadDashboard(urlPath: String?) = Dashboard() to HaSnapshot()

    override suspend fun loadSnapshot() = HaSnapshot()

    override suspend fun close() = Unit
  }
}
