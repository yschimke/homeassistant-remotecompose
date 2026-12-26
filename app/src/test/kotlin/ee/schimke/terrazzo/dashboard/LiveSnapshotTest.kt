package ee.schimke.terrazzo.dashboard

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import kotlinx.coroutines.flow.MutableStateFlow

val LiveSnapshotTest by testSuite {
  robolectricTestSuite<LiveSnapshotTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class LiveSnapshotTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        /** The drafts inbox stays open while a door unlocks: its small previews must follow. */
        test("states follow the home after the first read") {
          val session = LiveSession()
          compose.setContent {
            val snapshot by
              rememberLiveSnapshot(session, null, initial = door("unknown")) {
                null to door("locked")
              }
            Text("door ${snapshot.states["lock.door"]?.state}")
          }
          compose.waitForIdle()
          compose.onNodeWithText("door locked").assertExists()

          session.liveStates.value = door("unlocked")

          compose.waitForIdle()
          compose.onNodeWithText("door unlocked").assertExists()
        }
      }
  })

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

private fun door(state: String) =
  HaSnapshot(states = mapOf("lock.door" to EntityState("lock.door", state)))
