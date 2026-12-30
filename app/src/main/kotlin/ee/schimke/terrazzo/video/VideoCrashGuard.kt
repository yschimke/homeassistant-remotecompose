package ee.schimke.terrazzo.video

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Process
import android.util.Log
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.terrazzo.core.di.AppScope
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** Live video crashed the app earlier, so it isn't started until someone asks for it again. */
class VideoCrashedException : IOException("Live video crashed the app")

/**
 * Keeps live video that crashes the app from doing it more than once. WebRTC is a native library:
 * when it aborts there is nothing to catch, and the app is gone. So while a video plays a marker
 * file names this process, and the next run asks Android how that process ended. A native crash
 * turns live video off, and the cameras' cards say so and keep to stills, until [allow] or an
 * update of the app. Any other end (swiped away, out of memory) doesn't.
 */
@SingleIn(AppScope::class)
@Inject
class VideoCrashGuard(private val context: Context) {
  private val directory by lazy { File(context.noBackupFilesDir, "terrazzo/live-video") }
  private val marker by lazy { directory.resolve("playing") }
  private val crashed by lazy { directory.resolve("crashed") }

  private val _blocked = MutableStateFlow(false)

  /** Whether live video is off because it crashed the app; known once a video was asked for. */
  val blocked: StateFlow<Boolean> = _blocked.asStateFlow()

  private var checked = false
  private var playing = 0

  /** Reads files, so not on the main thread. Throws [VideoCrashedException] when video is off. */
  suspend fun <T> whilePlaying(play: suspend () -> T): T {
    enter()
    try {
      return play()
    } finally {
      leave()
    }
  }

  /** Lets live video play again: it may have been a one-off. */
  fun allow() {
    synchronized(this) { crashed.delete() }
    _blocked.value = false
  }

  suspend fun awaitAllowed() {
    blocked.first { !it }
  }

  @Synchronized
  private fun enter() {
    if (!checked) {
      checked = true
      _blocked.value = crashedBefore()
    }
    if (_blocked.value) throw VideoCrashedException()
    if (playing++ == 0) write(marker, "${Process.myPid()}\n${version()}")
  }

  @Synchronized
  private fun leave() {
    if (--playing == 0) marker.delete()
  }

  private fun crashedBefore(): Boolean {
    val playedBy = read(marker)?.lines()
    val pid = playedBy?.first()?.toIntOrNull()
    if (pid != null) {
      val since = marker.lastModified()
      marker.delete()
      if (endedInNativeCrash(pid, since)) {
        Log.w(TAG, "live video crashed the app: it is off until asked for or an update")
        // The version that crashed, which an update since may have replaced.
        write(crashed, playedBy.getOrElse(1) { "" })
      }
    }
    // A new version may have the fix.
    return read(crashed) == version()
  }

  private fun endedInNativeCrash(pid: Int, since: Long): Boolean = runCatching {
    context
      .getSystemService(ActivityManager::class.java)
      .getHistoricalProcessExitReasons(context.packageName, pid, 1)
      .any { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && it.timestamp >= since }
  }
    .getOrDefault(false)

  private fun version(): String =
    context.packageManager.getPackageInfo(context.packageName, 0).let {
      "${it.longVersionCode} ${it.lastUpdateTime}"
    }

  private fun read(file: File): String? = runCatching { file.readText() }.getOrNull()

  private fun write(file: File, text: String) {
    // Best effort: a full disk mustn't stop the video.
    runCatching {
      directory.mkdirs()
      file.writeText(text)
    }
  }

  private companion object {
    const val TAG = "VideoCrashGuard"
  }
}
