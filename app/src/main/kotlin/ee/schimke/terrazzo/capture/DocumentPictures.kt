package ee.schimke.terrazzo.capture

import android.graphics.Bitmap
import ee.schimke.composeai.rcplayer.protocol.RcBinaryData
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import java.io.ByteArrayOutputStream

/** Encodings that name a picture, or a buffer to draw into, and hold none. */
private val WITHOUT_PIXELS =
  setOf(
    RcBitmapData.ENCODING_URL,
    RcBitmapData.ENCODING_FILE,
    RcBitmapData.ENCODING_EMPTY,
    RcBitmapData.ENCODING_COMPONENT_OFFSCREEN_BUFFER,
  )

/**
 * [document] with every picture in it blank, at the size it was: for a capture made without
 * pictures, since a widget's document carries the camera image it shows. A design's own artwork,
 * and text drawn as an image, go too; which picture is private can't be told from its bytes.
 */
internal fun withoutPictures(document: ByteArray): ByteArray {
  val decoded = RcDocumentCodec.decode(document, RcWireLimits())
  val operations =
    decoded.operations.map { operation ->
      when {
        operation is RcBitmapData && operation.encoding !in WITHOUT_PIXELS ->
          operation.copy(
            type = RcBitmapData.TYPE_PNG_8888,
            encoding = RcBitmapData.ENCODING_INLINE,
            data = blank(operation.width, operation.height),
          )
        operation is RcBinaryData && operation.type == RcBinaryData.TYPE_RC_DOC ->
          RcBinaryData(
            operation.id,
            operation.type,
            operation.flags,
            withoutPictures(operation.data),
          )
        else -> operation
      }
    }
  return RcDocumentCodec.encode(decoded.copy(operations = operations))
}

private fun blank(width: Int, height: Int): ByteArray {
  val bitmap =
    Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
  return ByteArrayOutputStream()
    .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    .toByteArray()
}
