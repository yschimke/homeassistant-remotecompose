package ee.schimke.terrazzo.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Settings
import ee.schimke.terrazzo.R

/**
 * The home chat as an Android bubble. A bubble is a conversation notification that carries
 * [ChatBubbleActivity]: it needs a long-lived shortcut, a messaging-style notification, and the
 * person's leave for this app's conversations to bubble ([allowed]). Only this notification asks
 * to, so that leave covers nothing else Terrazzo posts.
 */
internal object ChatBubble {
  private const val CHANNEL_ID = "home_chat"
  private const val SHORTCUT_ID = "home_chat"
  private const val TAG = "home_chat"
  private const val ID = 1

  private fun manager(context: Context): NotificationManager =
    context.getSystemService(NotificationManager::class.java)

  /** Whether a bubble would show: notifications on, and every conversation allowed to bubble. */
  fun allowed(context: Context): Boolean {
    val nm = manager(context)
    return nm.areNotificationsEnabled() &&
      nm.bubblePreference == NotificationManager.BUBBLE_PREFERENCE_ALL
  }

  /** Android's screen where the person allows it. */
  fun settings(context: Context): Intent =
    Intent(Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS)
      .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

  fun isShowing(context: Context): Boolean =
    manager(context).activeNotifications.any { it.tag == TAG && it.id == ID }

  /** Puts the chat in a bubble, collapsed, with no notification beside it. */
  fun show(context: Context, agentName: String) {
    post(context, agentName, "Tap to chat about your home.", unread = false)
  }

  /** [agentName] replied while the chat was away: marks the bubble, if there is one. */
  fun replied(context: Context, agentName: String, text: String) {
    if (isShowing(context)) post(context, agentName, text, unread = true)
  }

  /** The chat is open, so whatever the bubble was marked for has been read. */
  fun read(context: Context) {
    val shown =
      manager(context).activeNotifications.firstOrNull { it.tag == TAG && it.id == ID } ?: return
    val name = shown.notification.extras.getString(EXTRA_AGENT) ?: return
    if (shown.notification.bubbleMetadata?.isNotificationSuppressed == false) show(context, name)
  }

  fun remove(context: Context) {
    manager(context).cancel(TAG, ID)
    context
      .getSystemService(ShortcutManager::class.java)
      .removeLongLivedShortcuts(listOf(SHORTCUT_ID))
  }

  private fun post(context: Context, agentName: String, text: String, unread: Boolean) {
    val nm = manager(context)
    val notification = notification(context, agentName, text, unread)
    try {
      nm.notify(TAG, ID, notification)
    } catch (_: SecurityException) {
      // Notifications were turned off between the check and the post.
    }
  }

  /** The conversation's notification, with the channel and shortcut Android wants before it. */
  internal fun notification(
    context: Context,
    agentName: String,
    text: String,
    unread: Boolean,
  ): Notification {
    manager(context)
      .createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Chat", NotificationManager.IMPORTANCE_DEFAULT).apply {
          description = "The chat bubble, and replies that arrive while it is closed."
          setAllowBubbles(true)
        },
      )
    val icon = Icon.createWithResource(context, R.mipmap.ic_launcher_chat)
    val person = Person.Builder().setName(agentName).setIcon(icon).setBot(true).build()
    val open =
      Intent(context, ChatActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context
      .getSystemService(ShortcutManager::class.java)
      .pushDynamicShortcut(
        ShortcutInfo.Builder(context, SHORTCUT_ID)
          .setShortLabel(agentName)
          .setIcon(icon)
          .setPerson(person)
          .setLongLived(true)
          .setIntent(open)
          .build(),
      )
    val bubble =
      Notification.BubbleMetadata.Builder(
          // Mutable, as the system fills in how the bubble is launched; the intent is explicit.
          PendingIntent.getActivity(
            context,
            0,
            Intent(context, ChatBubbleActivity::class.java).setAction(Intent.ACTION_VIEW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
          ),
          icon,
        )
        .setDesiredHeight(BUBBLE_HEIGHT_DP)
        .setSuppressNotification(!unread)
        .build()
    val now = System.currentTimeMillis()
    return Notification.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_chat)
      .setContentTitle(agentName)
      .setContentText(text)
      .setContentIntent(
        PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE),
      )
      .setCategory(Notification.CATEGORY_MESSAGE)
      .setShortcutId(SHORTCUT_ID)
      .setStyle(
        Notification.MessagingStyle(Person.Builder().setName("You").build())
          .addMessage(text, now, person),
      )
      .setBubbleMetadata(bubble)
      .setOnlyAlertOnce(!unread)
      .setLocalOnly(true)
      .setShowWhen(true)
      .setWhen(now)
      .addExtras(Bundle().apply { putString(EXTRA_AGENT, agentName) })
      .build()
  }

  private const val EXTRA_AGENT = "ee.schimke.terrazzo.chat.AGENT"
  private const val BUBBLE_HEIGHT_DP = 640
}
