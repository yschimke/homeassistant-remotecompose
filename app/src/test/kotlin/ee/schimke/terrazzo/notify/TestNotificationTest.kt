package ee.schimke.terrazzo.notify

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val TestNotificationTest by testSuite {
  test("every test notification shares one id so a second replaces the first") {
    assertEquals(
      HaNotifications.idOf(TestNotification.message("light.kitchen")),
      HaNotifications.idOf(TestNotification.message(null)),
    )
    assertEquals("tag:${TestNotification.TAG}", TestNotification.message(null).dedupeKey)
  }
}
