package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import ee.schimke.ha.model.CardConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Captures what the app draws, to share with an agent when the person taps Share screen or Show the
 * agent (docs/architecture/screen-share.md). Only ever called from such a tap: nothing here
 * captures by itself.
 *
 * It records the app's own drawing below [ScreenCaptureRoot]: never the system bars, the keyboard,
 * other apps, or the app's own pop-up windows (dialogs, menus), which are other windows. While a
 * capture runs, [capturing] is true for a frame: [privateInScreenshots] content draws as a plain
 * block then, and [hiddenInScreenshots] chrome (the prompt, the button) not at all.
 */
class ScreenCapturer internal constructor(internal val layer: GraphicsLayer) {
  var capturing by mutableStateOf(false)
    private set

  private var drawnForCapture: CompletableDeferred<Unit>? = null

  /** Read by the root as it draws: a change records the screen again. */
  internal var recordAgain by mutableStateOf(0)

  /** The root has recorded the screen; while [capturing], that drawing is the one to capture. */
  internal fun recorded() {
    drawnForCapture?.complete(Unit)
  }

  /** Why the screen can't be shared now (an Android `FLAG_SECURE` window), or null. */
  internal var protectedReason: () -> String? = { null }

  /**
   * The screen as a PNG at most [MAX_SCREENSHOT_SIDE] on its long side and [MAX_SCREENSHOT_BYTES]
   * long, or null when it couldn't be drawn. Throws [ScreenProtectedException] for a protected one.
   */
  suspend fun capture(): ByteArray? {
    protectedReason()?.let { throw ScreenProtectedException(it) }
    capturing = true
    val drawn =
      try {
        // Frames for the screen to draw again with private content blanked and the chrome left
        // out; then the root records once more, and the capture is of that recording.
        withFrameNanos {}
        withFrameNanos {}
        val recorded = CompletableDeferred<Unit>()
        drawnForCapture = recorded
        recordAgain++
        withTimeoutOrNull(CAPTURE_DRAW_TIMEOUT_MS) { recorded.await() }
        runCatching { layer.toImageBitmap() }.getOrNull()
      } finally {
        capturing = false
        drawnForCapture = null
      } ?: return null
    if (drawn.width == 0 || drawn.height == 0) return null
    return screenshotPng(drawn.drawable())
  }
}

/** The screen can't be shared: [message] says why, for the person. */
class ScreenProtectedException(message: String) : Exception(message)

/** The app's [ScreenCapturer], provided by [ScreenCaptureRoot]; null outside one. */
val LocalScreenCapturer = compositionLocalOf<ScreenCapturer?> { null }

@Composable
fun rememberScreenCapturer(): ScreenCapturer {
  val layer = rememberGraphicsLayer()
  val protectedReason = platformScreenProtectedReason()
  return remember(layer) { ScreenCapturer(layer) }.also { it.protectedReason = protectedReason }
}

/** What [capturer] can capture: [content], drawn as usual and recorded for a capture. */
@Composable
fun ScreenCaptureRoot(
  modifier: Modifier = Modifier,
  capturer: ScreenCapturer = rememberScreenCapturer(),
  content: @Composable () -> Unit,
) {
  Box(
    modifier.drawWithContent {
      // Read here so the whole screen is recorded again for the capture frame.
      @Suppress("UNUSED_VARIABLE") val recordAgain = capturer.capturing to capturer.recordAgain
      capturer.layer.record { this@drawWithContent.drawContent() }
      capturer.recorded()
      drawLayer(capturer.layer)
    },
  ) {
    CompositionLocalProvider(LocalScreenCapturer provides capturer) { content() }
  }
}

/**
 * Content that is never shared with an agent: drawn as a plain block while a screen is captured.
 * Use it for every PIN, code or secret the app shows (alarm panels, locks, password fields).
 */
@Composable
fun Modifier.privateInScreenshots(private: Boolean = true): Modifier {
  if (!private) return this
  val capturer = LocalScreenCapturer.current ?: return this
  val block = MaterialTheme.colorScheme.surfaceVariant
  return drawWithContent { if (capturer.capturing) drawRect(block) else drawContent() }
}

/** The app's own chrome around a capture (the prompt, the button): left out of what is shared. */
@Composable
fun Modifier.hiddenInScreenshots(): Modifier {
  val capturer = LocalScreenCapturer.current ?: return this
  return drawWithContent { if (!capturer.capturing) drawContent() }
}

/** Where a platform can tell a screen is protected from capture; elsewhere never. */
@Composable internal expect fun platformScreenProtectedReason(): () -> String?

private const val CAPTURE_DRAW_TIMEOUT_MS = 2_000L

/** No shared screen is over this many pixels on its long side (the repository's image limit). */
const val MAX_SCREENSHOT_SIDE = 1800

/** Home Assistant takes up to 1.5 MB; a little under, for the PNG encoders' differences. */
const val MAX_SCREENSHOT_BYTES = 1_400_000

/** A [width] by [height] image scaled down, keeping its shape, to at most [maxSide] each way. */
fun screenshotSize(width: Int, height: Int, maxSide: Int = MAX_SCREENSHOT_SIDE): IntSize {
  val longSide = maxOf(width, height)
  if (longSide <= maxSide) return IntSize(width, height)
  val scale = maxSide.toDouble() / longSide
  return IntSize(
    (width * scale).toInt().coerceIn(1, maxSide),
    (height * scale).toInt().coerceIn(1, maxSide),
  )
}

/**
 * [image] as a PNG within [MAX_SCREENSHOT_SIDE] and [maxBytes]: scaled down, and down again while
 * the PNG is too long. Null when it can't be encoded small enough.
 */
fun screenshotPng(image: ImageBitmap, maxBytes: Int = MAX_SCREENSHOT_BYTES): ByteArray? {
  var size = screenshotSize(image.width, image.height)
  repeat(4) {
    val png = image.scaledWithin(size.width, size.height).encodePng() ?: return null
    if (png.size <= maxBytes) return png
    size = IntSize((size.width * 3 / 4).coerceAtLeast(1), (size.height * 3 / 4).coerceAtLeast(1))
  }
  return null
}

/** This image no larger than [maxWidth] by [maxHeight], keeping its aspect ratio. */
private fun ImageBitmap.scaledWithin(maxWidth: Int, maxHeight: Int): ImageBitmap {
  if (width <= maxWidth && height <= maxHeight) return this
  val scale = minOf(maxWidth.toDouble() / width, maxHeight.toDouble() / height)
  val newWidth = (width * scale).toInt().coerceIn(1, maxWidth)
  val newHeight = (height * scale).toInt().coerceIn(1, maxHeight)
  val target = ImageBitmap(newWidth, newHeight)
  androidx.compose.ui.graphics
    .Canvas(target)
    .drawImageRect(
      this,
      dstSize = IntSize(newWidth, newHeight),
      paint =
        androidx.compose.ui.graphics.Paint().apply {
          filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium
        },
    )
  return target
}

/** Domains whose cards show a PIN or code UI: never shared with an agent. */
private val PRIVATE_DOMAINS = setOf("alarm_control_panel", "lock")
private val PRIVATE_CARD_TYPES = setOf("alarm-panel")

/**
 * Whether [this] card (or a card inside it) is an alarm panel or a lock, whose keypad and code are
 * blanked in a shared screen.
 */
fun CardConfig.isPrivateInScreenshots(): Boolean =
  type in PRIVATE_CARD_TYPES || raw.mentionsPrivateEntity()

private fun JsonElement.mentionsPrivateEntity(): Boolean =
  when (this) {
    is JsonObject ->
      (this["type"] as? JsonPrimitive)?.content in PRIVATE_CARD_TYPES ||
        entries.any { (key, value) ->
          ((key == "entity" || key == "entity_id") &&
            (value as? JsonPrimitive).isPrivateEntity()) || value.mentionsPrivateEntity()
        }
    is JsonArray -> any { it.mentionsPrivateEntity() }
    // An entities card's rows may be bare entity ids.
    is JsonPrimitive -> isPrivateEntity()
  }

private fun JsonPrimitive?.isPrivateEntity(): Boolean =
  this != null && isString && '.' in content && content.substringBefore('.') in PRIVATE_DOMAINS
