package ee.schimke.terrazzo.capture

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import ee.schimke.composeai.rcplayer.protocol.RcBinaryData
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcVersion
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.capture.CaptureArchive
import ee.schimke.terrazzo.core.capture.CaptureEvent
import ee.schimke.terrazzo.core.capture.CaptureSources
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import ee.schimke.terrazzo.core.capture.CardLook
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentPicturesTest {
  private val camera =
    ByteArrayOutputStream()
      .also {
        Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888)
          .apply { eraseColor(Color.RED) }
          .compress(Bitmap.CompressFormat.PNG, 100, it)
      }
      .toByteArray()

  private fun picture(encoding: Int, data: ByteArray) =
    RcBitmapData(7, 8, 6, RcBitmapData.TYPE_PNG_8888, encoding, data)

  private fun document(vararg operations: ee.schimke.composeai.rcplayer.protocol.RcOperation) =
    RcDocumentCodec.encode(RcDocument(RcHeader(RcVersion(1, 0, 0)), operations.toList()))

  private fun pictures(document: ByteArray) =
    RcDocumentCodec.decode(document, RcWireLimits()).operations.filterIsInstance<RcBitmapData>()

  private fun assertBlank(picture: RcBitmapData) {
    val image = assertNotNull(BitmapFactory.decodeByteArray(picture.data, 0, picture.data.size))
    assertEquals(8 to 6, image.width to image.height)
    assertEquals(0, Color.alpha(image.getPixel(3, 3)))
  }

  @Test
  fun aWidgetsPicturesAreBlankInACaptureWithoutPictures() {
    val context = RuntimeEnvironment.getApplication()
    SessionCaptures.start(context, images = false)
    checkNotNull(SessionCaptures.active.value)
      .card(
        slot = "widget-1",
        surface = CaptureSurfaces.WIDGET,
        card = CardConfig("picture-entity", JsonObject(emptyMap())),
        entities = emptyList(),
        snapshot = HaSnapshot(),
        document = document(picture(RcBitmapData.ENCODING_INLINE, camera)),
        source = CaptureSources.CONVERTER,
        look = CardLook(),
      )
    val capture = CaptureArchive.read(assertNotNull(SessionCaptures.stop(context)))
    val card = capture.events.filterIsInstance<CaptureEvent.Card>().single()
    assertBlank(pictures(capture.file(card.document)).single())
  }

  @Test
  fun aPictureInADocumentInsideAnotherIsBlankAndAnAddressStays() {
    val url = "/api/image/1".encodeToByteArray()
    val inner = document(picture(RcBitmapData.ENCODING_INLINE, camera))
    val clean =
      withoutPictures(
        document(
          picture(RcBitmapData.ENCODING_URL, url),
          RcBinaryData(9, RcBinaryData.TYPE_RC_DOC, 0, inner),
        ),
      )
    assertEquals(url.toList(), pictures(clean).single().data.toList())
    val nested =
      RcDocumentCodec.decode(clean, RcWireLimits())
        .operations
        .filterIsInstance<RcBinaryData>()
        .single()
    assertBlank(pictures(nested.data).single())
  }
}
