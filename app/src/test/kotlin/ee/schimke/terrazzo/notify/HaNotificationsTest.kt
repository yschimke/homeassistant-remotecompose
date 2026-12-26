package ee.schimke.terrazzo.notify

import androidx.core.app.NotificationCompat
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.client.HaPushNotification
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

val HaNotificationsTest by testSuite {
  robolectricTestSuite<HaNotificationsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class HaNotificationsTestContent :
  RobolectricTestSuiteContent({
    test("bridges with the tag and a dismissal id shared across devices") {
      val wear =
        NotificationCompat.WearableExtender(
          HaNotifications.build(context, BASE_URL, message, watchHasApp = false),
        )
      assertEquals(HaNotifications.BRIDGE_TAG, wear.bridgeTag)
      assertEquals("tag:washer", wear.dismissalId)
      assertTrue(wear.actions.isEmpty(), "no watch action without the Wear app")
    }

    test("a watch with the app gets its own copy not the bridged one") {
      val n = HaNotifications.build(context, BASE_URL, message, watchHasApp = true)
      assertTrue(NotificationCompat.getLocalOnly(n), "the Wear app posts its own; nothing bridges")
      assertNotNull(n.deleteIntent, "dismissing the phone's copy takes the watch's down")
      assertTrue(NotificationCompat.WearableExtender(n).actions.isEmpty())
    }

    test("without the wear app it bridges") {
      val n = HaNotifications.build(context, BASE_URL, message, watchHasApp = false)
      assertFalse(NotificationCompat.getLocalOnly(n))
      assertNull(n.deleteIntent)
    }

    test("ha actions become buttons") {
      val n = HaNotifications.build(context, BASE_URL, message, watchHasApp = false)
      assertEquals(listOf("OK"), n.actions.map { it.title.toString() })
      assertEquals("Laundry", n.extras.getString(NotificationCompat.EXTRA_TITLE))
    }

    test("the same tag posts under the same id") {
      assertEquals(
        HaNotifications.idOf(message),
        HaNotifications.idOf(message.copy(message = "Washer done again")),
      )
    }

    test("a card refresh does not alert again but a new message does") {
      val refresh = HaNotifications.build(context, BASE_URL, message, false, refresh = true)
      val fresh = HaNotifications.build(context, BASE_URL, message, false)
      assertTrue(refresh.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
      assertTrue(fresh.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE == 0)
    }

    test("a card is the phones expanded body with no style to avoid the dp template wrap") {
      val card =
        android.widget.RemoteViews(context.packageName, android.R.layout.simple_list_item_1)
      val n = HaNotifications.build(context, BASE_URL, message, watchHasApp = true, card = card)
      assertTrue(n.bigContentView != null, "the phone's expanded body is the card")
      // No Notification.Style when a card is attached: on Android 17 DP, combining BigTextStyle (or
      // DecoratedCustomViewStyle) with a DrawInstructions custom view routes inflation through
      // `Notification$Builder.minimallyDecoratedExpandedContentView` →
      // `buildCustomContentIntoTemplate` → `RemoteViews.addView`, which hits a new
      // `validateNestedViews` and throws "Cannot add a nested view that has DrawInstructions."
      // SystemUI then drops the notification with REASON_ERROR. Omitting the style keeps the
      // default notification chrome around the custom view and avoids the template-wrap path.
      // Bridged watches (no Wear app) see this card notification without the BigText expansion as a
      // trade-off — card messages are short in practice; watches with the Wear app receive
      // WearNotifications' richer copy, unchanged.
      assertNull(NotificationCompat.Style.extractStyleFromNotification(n))
      assertNull(n.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT))
      assertEquals(listOf("OK"), n.actions.map { it.title.toString() })
    }

    test("a cardless notification keeps big text style for the bridged watch") {
      val n = HaNotifications.build(context, BASE_URL, message, watchHasApp = false)
      assertEquals(
        NotificationCompat.BigTextStyle::class.java.name,
        NotificationCompat.Style.extractStyleFromNotification(n)?.javaClass?.name,
      )
      assertEquals(
        "Washer done",
        n.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString(),
      )
    }
  })

private const val BASE_URL = "http://homeassistant.test:8123"

private val context
  get() = RuntimeEnvironment.getApplication()

private val message by lazy {
  HaPushNotification(
    message = "Washer done",
    title = "Laundry",
    tag = "washer",
    actions = listOf(HaPushNotification.Action("ACK", "OK")),
  )
}
