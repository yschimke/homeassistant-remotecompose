package ee.schimke.terrazzo.core.session

import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ControlsLockGuardTest {
  private val older = DashboardAgent(enabled = true, chat = true, homeChat = false)

  @Test
  fun anOlderIntegrationIsNotAskedWhileLocked() {
    val reply = assertNotNull(older.refusalWhileLocked(true, "conversation", "session"))
    assertTrue(reply.error)
    assertEquals("conversation", reply.conversationId)
    assertEquals("session", reply.sessionId)
  }

  @Test
  fun anUnlockedAppAsksAnyIntegration() {
    assertNull(older.refusalWhileLocked(false, null, null))
  }

  @Test
  fun anIntegrationThatKnowsTheLockIsAsked() {
    assertNull(older.copy(homeChat = true).refusalWhileLocked(true, null, null))
  }
}
