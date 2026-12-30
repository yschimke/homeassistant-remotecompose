package ee.schimke.terrazzo.video

import android.graphics.Bitmap
import android.graphics.Matrix
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/**
 * The latest picture from each camera whose WebRTC video is playing, which stands in for the
 * camera's still (`/api/camera_proxy/…`) wherever the app draws one: a dashboard card is a document
 * that names a picture, not a place to put a video. A Nest camera's own still is only a
 * placeholder.
 *
 * A picture is served for [MAX_AGE_MS] and then forgotten, so a camera whose video stopped goes
 * back to its own still rather than showing an old scene as if it were now.
 */
class VideoPictures(private val nowMs: () -> Long = System::currentTimeMillis) {
  private class Picture(val bitmap: Bitmap, val takenAtMs: Long)

  private val pictures = ConcurrentHashMap<String, Picture>()

  fun put(entityId: String, bitmap: Bitmap) {
    pictures[entityId] = Picture(bitmap, nowMs())
  }

  fun get(entityId: String): Bitmap? {
    val picture = pictures[entityId] ?: return null
    if (nowMs() - picture.takenAtMs <= MAX_AGE_MS) return picture.bitmap
    pictures.remove(entityId, picture)
    return null
  }

  /** The latest picture that stands in for the still at [url], as a file, or null. */
  internal fun jpeg(url: String): ByteArray? {
    val bitmap = cameraOfPicture(url)?.let(::get) ?: return null
    return ByteArrayOutputStream().use {
      bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
      it.toByteArray()
    }
  }

  fun clear() = pictures.clear()

  /** Keeps [entityId]'s picture current from its video: attach it to the camera's [LiveVideo]. */
  fun sink(entityId: String): VideoSink = VideoSink { frame ->
    // On the decoder's thread, at the video's own rate: most frames are only passed over.
    val last = pictures[entityId]?.takenAtMs ?: 0
    if (nowMs() - last >= INTERVAL_MS) put(entityId, frame.toBitmap(MAX_DIMENSION_PX))
  }

  companion object {
    /** Between pictures; the dashboard asks for a live camera's every couple of seconds. */
    const val INTERVAL_MS = 1_000L

    const val MAX_AGE_MS = 10_000L

    /** The largest side a picture is kept at: a full-width card on a large phone. */
    const val MAX_DIMENSION_PX = 1_280

    private const val JPEG_QUALITY = 85
  }
}

/** Answers a camera's still with its video's latest picture, when there is one. */
internal class VideoPictureInterceptor(private val pictures: VideoPictures) : Interceptor {
  override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
    val bitmap = cameraOfPicture(chain.request.data.toString())?.let(pictures::get)
    return if (bitmap == null) chain.proceed()
    else SuccessResult(bitmap.asImage(), chain.request, DataSource.MEMORY)
  }
}

/** The camera whose still [url] is (`/api/camera_proxy/camera.door?…`), else null. */
internal fun cameraOfPicture(url: String): String? {
  val segments = url.toHttpUrlOrNull()?.pathSegments ?: return null
  return segments.getOrNull(2)?.takeIf {
    segments.size == 3 && segments[0] == "api" && segments[1] == "camera_proxy"
  }
}

/** The frame as a picture, upright and no larger than [maxDimensionPx] a side. */
internal fun VideoFrame.toBitmap(maxDimensionPx: Int): Bitmap {
  val source = buffer
  val scale = minOf(1f, maxDimensionPx.toFloat() / maxOf(source.width, source.height))
  // Even sides, which I420's half-size colour planes need.
  val width = (source.width * scale).toInt().coerceAtLeast(2) and 1.inv()
  val height = (source.height * scale).toInt().coerceAtLeast(2) and 1.inv()
  val scaled = source.cropAndScale(0, 0, source.width, source.height, width, height)
  val i420 = scaled.toI420()
  scaled.release()
  checkNotNull(i420) { "Couldn't read the frame" }
  val pixels =
    try {
      argbPixels(
        width,
        height,
        i420.dataY,
        i420.strideY,
        i420.dataU,
        i420.strideU,
        i420.dataV,
        i420.strideV,
      )
    } finally {
      i420.release()
    }
  val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
  if (rotation == 0) return bitmap
  val upright = Matrix().apply { postRotate(rotation.toFloat()) }
  return Bitmap.createBitmap(bitmap, 0, 0, width, height, upright, true)
}

/** BT.601 limited-range I420 as ARGB: the conversion WebRTC's own renderers draw frames with. */
internal fun argbPixels(
  width: Int,
  height: Int,
  y: ByteBuffer,
  strideY: Int,
  u: ByteBuffer,
  strideU: Int,
  v: ByteBuffer,
  strideV: Int,
): IntArray {
  val pixels = IntArray(width * height)
  for (row in 0 until height) {
    for (column in 0 until width) {
      val luma = 298 * ((y.get(row * strideY + column).toInt() and 0xFF) - 16) + 128
      val cb = (u.get(row / 2 * strideU + column / 2).toInt() and 0xFF) - 128
      val cr = (v.get(row / 2 * strideV + column / 2).toInt() and 0xFF) - 128
      val r = ((luma + 409 * cr) shr 8).coerceIn(0, 255)
      val g = ((luma - 100 * cb - 208 * cr) shr 8).coerceIn(0, 255)
      val b = ((luma + 516 * cb) shr 8).coerceIn(0, 255)
      pixels[row * width + column] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
  }
  return pixels
}
