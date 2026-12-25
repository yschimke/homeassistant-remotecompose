package ee.schimke.terrazzo.core.session

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.DashboardAgent
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val ControlsLockGuardTest by testSuite {
  test("an older integration is not asked while locked") {
    val reply = assertNotNull(older.refusalWhileLocked(true, "conversation", "session"))
    assertTrue(reply.error)
    assertEquals("conversation", reply.conversationId)
    assertEquals("session", reply.sessionId)
  }

  test("an unlocked app asks any integration") {
    assertNull(older.refusalWhileLocked(false, null, null))
  }

  test("an integration that knows the lock is asked") {
    assertNull(older.copy(homeChat = true).refusalWhileLocked(true, null, null))
  }
}

private val older = DashboardAgent(enabled = true, chat = true, homeChat = false)
