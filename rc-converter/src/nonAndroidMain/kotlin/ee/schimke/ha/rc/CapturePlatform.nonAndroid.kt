@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import androidx.collection.MutableIntSet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import ee.schimke.composeai.rccreation.common.CoreDocument
import ee.schimke.composeai.rccreation.common.Profile
import ee.schimke.composeai.rccreation.common.RcProfiles
import ee.schimke.composeai.rccreation.compose.capture.Profile
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.RemoteDensity
import ee.schimke.composeai.rccreation.compose.capture.captureCommonRemoteDocument
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

actual abstract class CaptureHost {
  /** The Remote Compose opcodes a captured document may use: what its player supports. */
  abstract val supportedOperations: Set<Int>
}

/** A capture outside Android whose documents may use [supportedOperations]. */
class CommonCaptureHost(override val supportedOperations: Set<Int>) : CaptureHost()

/**
 * The AndroidX player with its experimental operations, as the app's own capture declares, held to
 * this host's operations: the writer refuses any other. Its header is the app capture's too
 * ([APP_HEADER_TAGS]): without `FEATURE_PAINT_MEASURE = 0` a player reports the document's declared
 * size instead of what it measures, and a card that wraps its height stands the canvas's full
 * height.
 */
private fun CaptureHost.profile(): Profile =
  Profile(
    profileFlags = RcProfiles.PROFILE_ANDROIDX or RcProfiles.PROFILE_EXPERIMENTAL,
    supportedOperations = MutableIntSet().also { set -> supportedOperations.forEach(set::add) },
    headerTags = APP_HEADER_TAGS,
  )

internal actual val DOCUMENT_API_LEVEL: Int = CoreDocument.DOCUMENT_API_LEVEL

internal actual suspend fun captureTemplateDocument(
  host: CaptureHost,
  display: RemoteCreationDisplayInfo,
  content: @Composable @RemoteComposable () -> Unit,
): ByteArray =
  captureCommonRemoteDocument(
    creationDisplayInfo = display,
    remoteDensity = RemoteDensity.Host,
    profile = host.profile(),
    encodePng = ::encodePng,
    content = content,
  )

/**
 * A bitmap the card draws (the Rugged clock's G-SPOT wordmark), as PNG bytes for the document, as
 * the Android capture compresses it. Without an encoder the creation API drops the bitmap and its
 * draw, so the JVM library lost what the app's own capture keeps (`checkCardDesignParity`).
 */
internal fun encodePng(bitmap: ImageBitmap): ByteArray? = runCatching {
  Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes
}
  .getOrNull()

internal actual fun logWarning(tag: String, message: String, error: Throwable) {
  println("W/$tag: $message\n${error.stackTraceToString()}")
}

@Composable
actual fun rememberCaptureHost(): CaptureHost = remember {
  CommonCaptureHost(APP_CAPTURE_OPERATIONS)
}
