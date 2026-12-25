package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.AgentEditSession
import kotlin.test.assertEquals
import kotlin.test.assertNull

val DirectPresenceTest by testSuite {
  testFixture {
    object {
      val session =
        AgentEditSession(
          id = "s1",
          agent = AgentEditSession.Activity("Drafting", seenAt = 100.0),
          serverTime = 110.0,
        )
    }
  } asContextForEach
    {
      test("an agent that went quiet stops showing as connected") {
        assertEquals(true, directLive(session)?.agent?.connected)
        // No session event comes when an agent stops: elapsed time alone ages it.
        val later = directLive(session, sinceReply = 120.0)
        assertEquals(false, later?.agent?.connected)
        assertEquals(130L, later?.agent?.lastSeenSecondsAgo)
      }

      test("before the agent is active there is no live panel") {
        assertNull(directLive(AgentEditSession(id = "s1")))
      }
    }
}
