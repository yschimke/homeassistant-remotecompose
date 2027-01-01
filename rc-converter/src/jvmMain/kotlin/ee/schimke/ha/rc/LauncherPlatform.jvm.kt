@file:Suppress("RestrictedApi")
@file:OptIn(ExperimentalRcPlayerApi::class)

package ee.schimke.ha.rc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.RemoteDensity
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rcplayer.compose.ExperimentalRcPlayerApi
import ee.schimke.composeai.rcplayer.compose.LocalRcComponentCoordinates
import ee.schimke.composeai.rcplayer.compose.RcComponentCoordinatesListener
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.composeai.rcplayer.edit.RcComponentSize
import ee.schimke.composeai.rcplayer.edit.RcLayerImage
import ee.schimke.composeai.rcplayer.edit.RcLayerPicture
import ee.schimke.composeai.rcplayer.edit.RcTextWidth
import ee.schimke.composeai.rcplayer.protocol.RcDimensionType
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcOffsetModifier
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.runtime.RcDocumentLinker
import ee.schimke.composeai.rcplayer.runtime.RcLayoutNode
import ee.schimke.composeai.rcplayer.runtime.RcLayoutTree
import kotlin.math.roundToInt
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface

/**
 * A widget capture on a computer, for a preview of what the phone or watch would draw: the same
 * capture and the same edits, measured in the Compose Multiplatform player instead of the AndroidX
 * one, with [typefaces] as the device's fonts at [density] and [fontScale].
 */
class PlayerCaptureHost(
  override val supportedOperations: Set<Int>,
  internal val typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
  internal val density: Float = 1f,
  internal val fontScale: Float = 1f,
) : CaptureHost()

/** A captured Remote Compose document: its serialized `.rc` [bytes]. */
class CapturedDocument(val bytes: ByteArray)

/** [content] captured headlessly for [profile]'s player ([captureRemoteDocument]). */
@Suppress("UNUSED_PARAMETER") // Android's capture reads its context; one signature for both.
suspend fun captureSingleRemoteDocument(
  context: CaptureHost,
  creationDisplayInfo: RemoteCreationDisplayInfo,
  remoteDensity: RemoteDensity? = null,
  profile: CaptureProfile = androidX,
  content: @Composable @RemoteComposable () -> Unit,
): CapturedDocument =
  CapturedDocument(
    captureRemoteDocument(
      creationDisplayInfo = creationDisplayInfo,
      profile = profile,
      remoteDensity = remoteDensity,
      encodePng = ::encodePng,
      content = content,
    ),
  )

internal val CaptureHost.captureFontScale: Float
  get() = (this as? PlayerCaptureHost)?.fontScale ?: 1f

internal fun decodeCardImage(bytes: ByteArray): ImageBitmap? = runCatching {
  Image.makeFromEncoded(bytes).toComposeImageBitmap()
}
  .getOrNull()

/** One component where the player laid it out, in document pixels. */
private class Placed(val x: Float, val width: Float, val height: Float)

/**
 * [document] laid out in [constraints] off screen, each component where it landed by its id, with
 * the whole document's size as the last value.
 */
private fun laidOut(
  context: CaptureHost,
  document: RcDocument,
  constraints: Constraints,
): Pair<Map<Int, Placed>, RcComponentSize> {
  val placed = HashMap<Int, Placed>()
  var size = RcComponentSize(0f, 0f)
  val listener = RcComponentCoordinatesListener { id, at ->
    placed[id] =
      Placed(at.localToRoot(Offset.Zero).x, at.size.width.toFloat(), at.size.height.toFloat())
  }
  // The scene is a pixel large: only where things land is wanted, not the picture.
  played(context, document, 1, 1, listener) { measurable ->
    measurable(constraints).also { size = RcComponentSize(it.first.toFloat(), it.second.toFloat()) }
  }
  return placed to size
}

/**
 * [document] played off screen in a [widthPx] × [heightPx] picture, laid out as [size] says (the
 * player's own size at the constraints it is given).
 */
private fun played(
  context: CaptureHost,
  document: RcDocument,
  widthPx: Int,
  heightPx: Int,
  listener: RcComponentCoordinatesListener? = null,
  size: ((Constraints) -> Pair<Int, Int>) -> Pair<Int, Int>,
): Image {
  val host = context as? PlayerCaptureHost
  val density = Density(host?.density ?: 1f, host?.fontScale ?: 1f)
  val scene =
    ImageComposeScene(widthPx, heightPx, density) {
      CompositionLocalProvider(LocalRcComponentCoordinates provides listener) {
        RcComposePlayer(
          document,
          NoPictures,
          modifier =
            Modifier.layout { measurable, _ ->
              var placeable: androidx.compose.ui.layout.Placeable? = null
              val (w, h) =
                size { constraints ->
                  val measured = measurable.measure(constraints)
                  placeable = measured
                  measured.width to measured.height
                }
              layout(w, h) { placeable?.place(0, 0) }
            },
          typefaces = host?.typefaces ?: RcTypefaceLoader.Default,
        )
      }
    }
  return try {
    // The first frame lays out with sizes it is still measuring; the second reads them.
    scene.render(0L)
    scene.render(FRAME_NANOS)
  } finally {
    scene.close()
  }
}

/** Every picture a widget has is in its document. */
private val NoPictures = RcImageLoader { null }

private const val FRAME_NANOS = 16_000_000L

/** The most a document may measure, as on Android: a taller one has no height of its own. */
private const val MAX_DIMENSION_PX = 4096

/** The height, in pixels, [bytes] lays out to at [widthPx] wide; null when it can't be measured. */
fun measureDocumentHeightPx(context: CaptureHost, bytes: ByteArray, widthPx: Int): Int? =
  runCatching {
    val document = RcDocumentCodec.decode(bytes, RcWireLimits())
    laidOut(context, document, Constraints(maxWidth = widthPx)).second.height.roundToInt().takeIf {
      it in 1 until MAX_DIMENSION_PX
    }
  }
  .getOrNull()

/**
 * The narrowest [bytes] can be laid out without squeezing a part drawn at a fixed width, in pixels
 * ([minWidthOf]); null when it can't be measured.
 */
fun measureDocumentMinWidthPx(context: CaptureHost, bytes: ByteArray): Int? = runCatching {
  val document = RcDocumentCodec.decode(bytes, RcWireLimits())
  val narrow = laidOutParts(context, document, NARROW_PROBE_PX)
  val wide = laidOutParts(context, document, WIDE_PROBE_PX)
  if (narrow == null || wide == null || narrow.size != wide.size) return@runCatching null
  (minWidthOf(narrow, wide) ?: 0f).toInt().takeIf { it < NARROW_PROBE_PX }
}
  .getOrNull()

/** Every component of [document] laid out at most [widthPx] wide, depth first, where it lands. */
private fun laidOutParts(
  context: CaptureHost,
  document: RcDocument,
  widthPx: Int,
): List<LaidOutPart>? {
  val root = RcLayoutTree.build(RcDocumentLinker.link(document)) ?: return null
  val placed = laidOut(context, document, Constraints(maxWidth = widthPx)).first
  val parts = mutableListOf<LaidOutPart>()
  fun visit(node: RcLayoutNode) {
    // A component the player skips (a hidden state) isn't laid out, nor is anything in it.
    val at = placed[node.componentId]
    if (at == null) {
      node.inside.forEach(::visit)
      return
    }
    // Reported before the component's own offset, which moves it and its children as painted.
    val offset =
      node.modifiers.ordered
        .filterIsInstance<RcOffsetModifier>()
        .sumOf { it.x.value.toDouble() }
        .toFloat()
        .takeIf { it.isFinite() } ?: 0f
    val type = node.modifiers.width?.type
    val fixed = type == RcDimensionType.EXACT || type == RcDimensionType.EXACT_DP
    val part = LaidOutPart(fixed, at.x + offset, at.width, end = 0)
    parts += part
    node.inside.forEach(::visit)
    part.end = parts.size
  }
  visit(root)
  return parts
}

/** The components drawn inside this one. */
val RcLayoutNode.inside: List<RcLayoutNode>
  get() =
    when (this) {
      is RcLayoutNode.Root -> children
      is RcLayoutNode.Content -> children
      is RcLayoutNode.Custom -> children
      is RcLayoutNode.Canvas -> listOfNotNull(content)
      is RcLayoutNode.Box -> listOfNotNull(content)
      is RcLayoutNode.Row -> listOf(content)
      is RcLayoutNode.Column -> listOf(content)
      is RcLayoutNode.Flow -> listOf(content)
      is RcLayoutNode.State -> listOf(content)
      is RcLayoutNode.CollapsibleRow -> listOf(content)
      is RcLayoutNode.CollapsibleColumn -> listOf(content)
      is RcLayoutNode.FitBox -> listOf(content)
      is RcLayoutNode.CanvasContent,
      is RcLayoutNode.Image,
      is RcLayoutNode.EmbeddedDoc,
      is RcLayoutNode.Text,
      is RcLayoutNode.CoreText -> emptyList()
    }

/** The size, in pixels, of each component of [bytes] played at [widthPx] × [heightPx]. */
internal fun componentSizesPx(
  context: CaptureHost,
  bytes: ByteArray,
  widthPx: Int,
  heightPx: Int,
): Map<Int, RcComponentSize> =
  laidOut(
      context,
      RcDocumentCodec.decode(bytes, RcWireLimits()),
      Constraints.fixed(widthPx, heightPx),
    )
    .first
    .mapValues { (_, at) -> RcComponentSize(at.width, at.height) }

/**
 * No measure of Android's text here: a widget drawn on a computer is a picture of one, by a player
 * that draws its own ellipses.
 */
internal fun platformTextWidth(): RcTextWidth? = null

/** [picture], a graphics layer, drawn as a still image. */
internal fun layerImage(context: CaptureHost, picture: RcLayerPicture): RcLayerImage {
  val image =
    played(context, picture.document, picture.width, picture.height) {
      it(Constraints.fixed(picture.width, picture.height))
    }
  val surface = Surface.makeRasterN32Premul(picture.imageWidth, picture.imageHeight)
  surface.canvas.concat(
    picture.matrix.let { m ->
      Matrix33(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8])
    },
  )
  surface.canvas.drawImage(
    image,
    0f,
    0f,
    Paint().apply { alpha = (picture.alpha * 255).roundToInt() },
  )
  val png = checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
  return RcLayerImage(png, picture.imageWidth, picture.imageHeight)
}
