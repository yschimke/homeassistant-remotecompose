package ee.schimke.terrazzo.chat

import android.app.Application
import android.app.Notification
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** What Android needs before it shows a notification as a bubble. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], application = Application::class)
class ChatBubbleTest {
  private val context = RuntimeEnvironment.getApplication()

  @Test
  fun itIsAConversationWithALongLivedShortcutAndAResizableActivity() {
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

  @Test
  fun onlyAReplyThatArrivedWhileClosedAlsoShowsInTheShade() {
    fun suppressed(unread: Boolean) =
      ChatBubble.notification(context, "Claude", "Hi", unread)
        .bubbleMetadata!!
        .isNotificationSuppressed
    assertTrue(suppressed(unread = false))
    assertFalse(suppressed(unread = true))
  }

  private companion object {
    /** `ActivityInfo.FLAG_ALLOW_EMBEDDED`, which the SDK hides: `android:allowEmbedded`. */
    const val FLAG_ALLOW_EMBEDDED = 1 shl 31
  }
}
