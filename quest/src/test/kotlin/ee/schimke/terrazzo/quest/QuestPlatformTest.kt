package ee.schimke.terrazzo.quest

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val QuestPlatformTest by testSuite {
  test("room mapping uses the android14 path only") {
    assertFalse(supportsQuestRoomMapping(33))
    assertTrue(supportsQuestRoomMapping(34))
    assertTrue(supportsQuestRoomMapping(35))
  }
}
