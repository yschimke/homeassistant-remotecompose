package ee.schimke.ha.designs

import ee.schimke.ha.rc.CommonCaptureHost
import ee.schimke.ha.rc.components.HaBundledImages
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A bitmap a card draws reaches the document on the JVM as it does on Android: the published
 * library is captured here, and a capture with no PNG encoder dropped the Rugged clock's G-SPOT
 * wordmark that the app's own capture keeps (`checkCardDesignParity`).
 */
class JvmCaptureBitmapTest {
  @Test
  fun theRuggedClockCarriesItsWordmark() {
    JvmComposeGraphics.ensureRegistered()
    assertNotNull(HaBundledImages.gSpotWordmarkBitmap, "the wordmark decodes on the JVM")
    val key =
      CardDesignLibrary.librarySources()
        .flatMap { CardDesignLibrary.keysOf(it.card, it.snapshot) }
        .first {
          it.cardType == "clock" &&
            it.shape == "date=0;h24=0;has_title=0;large=1;seconds=0;zoned=1" &&
            it.theme == "style:rugged:light"
        }
    val bytes =
      CardDesignLibrary.capture(CommonCaptureHost(LibraryCaptureProfile.OPERATIONS), key).bytes
    assertTrue(bytes.containsPng(HaBundledImages.gSpotWordmark), "the document embeds the PNG")
  }

  private fun ByteArray.containsPng(png: ByteArray): Boolean {
    // The capture re-encodes the bitmap, so look for any PNG, not these exact bytes.
    val signature = png.copyOfRange(0, 8)
    return (0..size - signature.size).any { i ->
      signature.indices.all { this[i + it] == signature[it] }
    }
  }
}
