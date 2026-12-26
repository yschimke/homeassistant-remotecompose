package ee.schimke.terrazzo.wear.notify

import androidx.core.app.NotificationCompat
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.wearsync.proto.WearNotification
import ee.schimke.terrazzo.wearsync.proto.WearNotificationAction
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

val WearHaNotificationsTest by testSuite {
  robolectricTestSuite<WearHaNotificationsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearHaNotificationsTestContent :
  RobolectricTestSuiteContent({
    test("standard fields with the entity a toggle and ha buttons") {
      val n = WearHaNotifications.build(context, payload)
      assertEquals("Kitchen", n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
      assertEquals(
        "Left on",
        n.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString(),
      )
      assertEquals(
        "Kitchen light · On",
        n.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT).toString(),
      )
      assertEquals(listOf("Turn off", "OK"), n.actions.map { it.title.toString() })
      assertNotNull(n.deleteIntent, "a dismissal tells the phone")
      assertTrue(n.contentView == null && n.bigContentView == null)
    }

    test("an update does not alert again") {
      val update = WearHaNotifications.build(context, payload.copy(update = true))
      val fresh = WearHaNotifications.build(context, payload)
      assertTrue(update.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
      assertTrue(fresh.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE == 0)
    }

    test("without an entity no sub text or toggle") {
      val n =
        WearHaNotifications.build(
          context,
          payload.copy(entityName = "", entityState = "", toggleEntityId = ""),
        )
      assertEquals(null, n.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT))
      assertEquals(listOf("OK"), n.actions.map { it.title.toString() })
    }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private val payload by lazy {
  WearNotification(
    id = 7,
    baseUrl = "http://homeassistant.test:8123",
    title = "Kitchen",
    message = "Left on",
    tag = "kitchen",
    entityName = "Kitchen light",
    entityState = "On",
    toggleEntityId = "light.kitchen",
    actions = listOf(WearNotificationAction("ACK", "OK")),
    postedAtMs = 1_000,
  )
}
