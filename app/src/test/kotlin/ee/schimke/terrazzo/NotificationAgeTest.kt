package ee.schimke.terrazzo

import android.app.Application
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.notifications.notificationAge
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

val NotificationAgeTest by testSuite {
  robolectricTestSuite<NotificationAgeTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

class NotificationAgeTestContent :
  RobolectricTestSuiteContent({
    val now = Instant.parse("2026-05-17T08:05:00Z").toEpochMilli()

    test("a notification says how long ago it was raised, in any zone") {
      assertEquals("5 min. ago", notificationAge("2026-05-17T09:59:59.123456+02:00", now))
    }

    test("a server clock ahead of the phone's still reads as now") {
      assertEquals(
        notificationAge("2026-05-17T08:05:00+00:00", now),
        notificationAge("2026-05-17T08:07:00+00:00", now),
      )
    }

    test("text that isn't a time is left out") { assertNull(notificationAge("", now)) }
  })
