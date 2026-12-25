package ee.schimke.terrazzo.notify

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val NotificationCardsTest by testSuite {
  test("below api36 the platform player cant play a card") {
    assertFalse(NotificationCards.isSupported(35))
  }

  /** Android 17 included: the card goes wrapped ([NotificationCards.wrapForNotification]). */
  test("from api36 the notification carries the live card") {
    assertTrue(NotificationCards.isSupported(36))
    assertTrue(NotificationCards.isSupported(37))
  }
}
