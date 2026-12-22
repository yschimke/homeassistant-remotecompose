package ee.schimke.terrazzo.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import ee.schimke.ha.rc.components.R as ComponentsR
import kotlin.concurrent.thread

/** Says a session capture is running for as long as it does, whoever started it, and stops it. */
internal object CaptureNotification {
  private const val CHANNEL_ID = "session_capture"
  private const val ID = 0x5e55

  fun show(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, "Session capture", NotificationManager.IMPORTANCE_LOW),
    )
    val stop =
      PendingIntent.getBroadcast(
        context,
        ID,
        Intent(context, SessionCaptureStopReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val notification =
      NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(ComponentsR.drawable.ic_launcher_monochrome)
        .setContentTitle("Recording this session")
        .setContentText("Terrazzo is saving its cards, states, pictures and taps on this phone.")
        .setOngoing(true)
        .setUsesChronometer(true)
        .addAction(0, "Stop", stop)
        .build()
    // Without the notifications permission this shows nothing; the dashboard's mark still does.
    runCatching { manager.notify(ID, notification) }
      .onFailure { Log.i("SessionCapture", "No capture notification: ${it.message}") }
  }

  fun cancel(context: Context) {
    context.getSystemService(NotificationManager::class.java)?.cancel(ID)
  }
}

/** The capture notification's Stop. */
class SessionCaptureStopReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val pending = goAsync()
    thread(name = "session-capture-stop") {
      try {
        SessionCaptures.stop(context)
      } catch (failure: Exception) {
        Log.w("SessionCapture", "Couldn't save the capture", failure)
      } finally {
        pending.finish()
      }
    }
  }
}
