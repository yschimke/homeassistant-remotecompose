package ee.schimke.terrazzo.dashboard

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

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

        /** A draft's to-do card is outside the saved dashboard, so its preview reads the list. */
        test("a previewed list is read again when it changes") {
          val session = LiveSession()
          session.item = "Milk"
          var home by mutableStateOf(shopping("1"))
          compose.setContent {
            val shown = rememberWithCardData(session, SHOPPING, home)
            Text("list ${shown.listItems["todo.shopping"]}")
          }
          compose.waitForIdle()
          compose.onNodeWithText("list [\"Milk\"]").assertExists()

          session.item = "Bread"
          home = shopping("2")

          compose.waitForIdle()
          compose.onNodeWithText("list [\"Bread\"]").assertExists()
        }
      }
  })

private class LiveSession : HaSession {
  override val baseUrl = "http://ha.test"
  override val connectionStatus = MutableStateFlow(SessionConnectionStatus.Connected)
  override val liveStates = MutableStateFlow<HaSnapshot?>(null)

  /** The one thing on the shopping list. */
  var item = ""

  override suspend fun connect() = Unit

  override suspend fun loadCardData(dashboard: Dashboard, states: Map<String, EntityState>) =
    HaSnapshot(listItems = mapOf("todo.shopping" to JsonArray(listOf(JsonPrimitive(item)))))

  override suspend fun listDashboards(): List<DashboardSummary> = emptyList()

  override suspend fun loadDashboard(urlPath: String?) = Dashboard() to HaSnapshot()

  override suspend fun loadSnapshot() = HaSnapshot()

  override suspend fun close() = Unit
}

private fun door(state: String) =
  HaSnapshot(states = mapOf("lock.door" to EntityState("lock.door", state)))

private fun shopping(count: String) =
  HaSnapshot(states = mapOf("todo.shopping" to EntityState("todo.shopping", count)))

private val SHOPPING =
  Json.decodeFromString<Dashboard>(
    """{"views":[{"cards":[{"type":"todo-list","entity":"todo.shopping"}]}]}""",
  )
