package ee.schimke.terrazzo.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import okio.ByteString.Companion.encodeUtf8

/** A single frame of a camera's video, and when it was taken. */
class CameraFrame(val bitmap: Bitmap, val takenAtMs: Long)

/**
 * The last frame sampled from each WebRTC camera a home-screen widget shows, one file a camera
 * under [directory]. Kept until the next one or sign-out, unlike [VideoPictures]: a widget is
 * redrawn long after the video stopped, by a process that may never have played it, and says when
 * its frame was taken.
 */
class CameraFrames(private val directory: File) {

  /** Keeps [bitmap] as [entityId]'s frame on [baseUrl], in place of the last. */
  fun put(baseUrl: String, entityId: String, bitmap: Bitmap, takenAtMs: Long) {
    val file = file(baseUrl, entityId)
    val home = checkNotNull(file.parentFile).also { it.mkdirs() }
    // Written aside, so a widget drawn meanwhile reads the last frame or this one, never half; a
    // file of its own, as a tap and a state change can each take a frame of the camera at once.
    val partial = File.createTempFile(entityId, ".part", home)
    try {
      partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
      partial.setLastModified(takenAtMs)
      if (!partial.renameTo(file)) throw IOException("Couldn't keep the camera's frame")
    } finally {
      partial.delete()
    }
  }

  fun get(baseUrl: String, entityId: String): CameraFrame? {
    val file = file(baseUrl, entityId)
    val bitmap = BitmapFactory.decodeFile(file.path) ?: return null
    return CameraFrame(bitmap, file.lastModified())
  }

  /** When [entityId]'s frame was taken, or null with none. */
  fun takenAtMs(baseUrl: String, entityId: String): Long? =
    file(baseUrl, entityId).lastModified().takeIf { it > 0 }

  fun clear() {
    directory.deleteRecursively()
  }

  private fun file(baseUrl: String, entityId: String) =
    directory.resolve(baseUrl.trimEnd('/').encodeUtf8().sha256().hex()).resolve("$entityId.jpg")

  private companion object {
    const val QUALITY = 90
  }
}
