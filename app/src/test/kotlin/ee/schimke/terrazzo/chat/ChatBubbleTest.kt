package ee.schimke.terrazzo.chat

import android.app.Application
import android.app.Notification
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** What Android needs before it shows a notification as a bubble. */
val ChatBubbleTest by testSuite {
  robolectricTestSuite<ChatBubbleTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class ChatBubbleTestContent :
  RobolectricTestSuiteContent({
    test("it is a conversation with a long lived shortcut and a resizable activity") {
      val notification = ChatBubble.notification(context, "Claude", "Hello", unread = false)
      val shortcut = context.getSystemService(ShortcutManager::class.java).dynamicShortcuts.single()
      assertEquals(shortcut.id, notification.shortcutId)
      assertEquals(
        Notification.MessagingStyle::class.java.name,
        notification.extras.getString(Notification.EXTRA_TEMPLATE),
      )
      val bubble = assertNotNull(notification.bubbleMetadata)
      val opens = shadowOf(bubble.intent).savedIntent.component!!
      assertEquals(ChatBubbleActivity::class.java.name, opens.className)
      val activity = context.packageManager.getActivityInfo(opens, PackageManager.GET_META_DATA)
      assertTrue(activity.flags and FLAG_ALLOW_EMBEDDED != 0)
    }

    test("only a reply that arrived while closed also shows in the shade") {
      fun suppressed(unread: Boolean) =
        ChatBubble.notification(context, "Claude", "Hi", unread)
          .bubbleMetadata!!
          .isNotificationSuppressed
      assertTrue(suppressed(unread = false))
      assertFalse(suppressed(unread = true))
    }
  })

/** `ActivityInfo.FLAG_ALLOW_EMBEDDED`, which the SDK hides: `android:allowEmbedded`. */
private const val FLAG_ALLOW_EMBEDDED = 1 shl 31

private val context
  get() = RuntimeEnvironment.getApplication()
