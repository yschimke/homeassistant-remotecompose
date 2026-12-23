@file:OptIn(ExperimentalRcPlayerApi::class)

package ee.schimke.terrazzo.desktop.preview

import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.use
import ee.schimke.composeai.rcplayer.compose.ExperimentalRcPlayerApi
import ee.schimke.composeai.rcplayer.compose.LocalRcComponentCoordinates
import ee.schimke.composeai.rcplayer.compose.LocalRcTimeSource
import ee.schimke.composeai.rcplayer.compose.RcComponentCoordinatesListener
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.protocol.RcDimensionType
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.runtime.RcDocumentLinker
import ee.schimke.composeai.rcplayer.runtime.RcLayoutNode
import ee.schimke.composeai.rcplayer.runtime.RcLayoutTree
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.inside
import ee.schimke.terrazzo.shared.RcDisabledDocuments
import ee.schimke.terrazzo.shared.RcErrorBoundary
import ee.schimke.terrazzo.shared.rcDocumentKey
import kotlin.math.roundToInt
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface

/** A document drawn off screen, and the texts it laid out. */
internal class DrawnDocument(
  val image: Image,
  val texts: List<LaidOutText>,
  /** How far its parts reach past each side of it, in dp; nothing for a side they stay within. */
  val beyond: Map<String, Float>,
  /** The part of a fixed size that got least of it: what it asks for and what it has, in dp. */
  val squeezed: Pair<Int, Int>?,
  /** What stopped it, when it threw as it played. */
  val failure: String?,
)

/**
 * [bytes] as a player draws it at [widthDp] × [heightDp], or as tall as it wants to be when
 * [heightDp] is null: what is around it stays transparent.
 */
internal fun drawDocument(
  bytes: ByteArray,
  values: Map<String, RcNamedValue>,
  widthDp: Int,
  heightDp: Int?,
  look: PreviewLook,
  clock: HaClock,
): DrawnDocument {
  val document = RcDocumentCodec.decode(bytes)
  val density = Density(look.density, look.fontScale)
  val widthPx = (widthDp * look.density).toInt()
  var heightPx = heightDp?.let { (it * look.density).toInt() }
  val texts = linkedMapOf<Int, LaidOutText>()
  val parts = linkedMapOf<Int, Rect>()
  val listener =
    object : RcComponentCoordinatesListener {
      override fun onPositioned(componentId: Int, coordinates: LayoutCoordinates) {
        parts[componentId] = Rect(coordinates.localToRoot(Offset.Zero), coordinates.size.toSize())
      }

      override fun onTextLaidOut(
        componentId: Int,
        content: LayoutCoordinates,
        layout: TextLayoutResult,
      ) {
        val text = layout.layoutInput.text.text
        if (text.isBlank()) texts -= componentId
        else texts[componentId] = laidOutText(text, content, layout, look.density)
      }
    }
  fun render(width: Int, height: Int, constraints: Constraints, onSize: (Int) -> Unit): Image =
    ImageComposeScene(width, height, density) {
        Box(
          Modifier.layout { measurable, _ ->
            val placeable = measurable.measure(constraints)
            onSize(placeable.height)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
          },
          propagateMinConstraints = true,
        ) {
          CompositionLocalProvider(LocalRcComponentCoordinates provides listener) {
            PlayedDocument(document, bytes, values, clock)
          }
        }
      }
      .use { scene ->
        // The first frames lay out with sizes still being measured; the last is past any entrance.
        scene.render(0L)
        scene.render(FRAME_NANOS)
        scene.render(SETTLED_NANOS)
      }
  if (heightPx == null) {
    var wanted = 1
    render(1, 1, Constraints(minWidth = widthPx, maxWidth = widthPx)) { wanted = it }
    heightPx = wanted.coerceIn(1, MAX_CARD_PX)
  }
  val image = render(widthPx, heightPx, Constraints.fixed(widthPx, heightPx)) {}
  return DrawnDocument(
    image,
    texts.values.toList(),
    beyond =
      parts.values
        .filter { it.width > 0f && it.height > 0f }
        .let { all ->
          mapOf(
            "top" to all.maxOfOrNull { -it.top },
            "bottom" to all.maxOfOrNull { it.bottom - heightPx },
            "left edge" to all.maxOfOrNull { -it.left },
            "right edge" to all.maxOfOrNull { it.right - widthPx },
          )
        }
        .mapNotNull { (side, px) -> px?.takeIf { it > 0f }?.let { side to it / look.density } }
        .toMap(),
    squeezed =
      document
        .fixedSizes(look.density)
        .mapNotNull { (id, asked) ->
          val got = parts[id]?.takeIf { it.width > 0f && it.height > 0f } ?: return@mapNotNull null
          listOfNotNull(
              asked.first?.let { it to got.width / look.density },
              asked.second?.let { it to got.height / look.density },
            )
            .minByOrNull { (wanted, has) -> has / wanted }
        }
        .filter { (wanted, has) -> wanted >= SMALL_PART_DP && has < wanted * SQUEEZED }
        .minByOrNull { (wanted, has) -> has / wanted }
        ?.let { (wanted, has) -> wanted.roundToInt() to has.roundToInt() },
    failure = RcDisabledDocuments.reason(rcDocumentKey(bytes)),
  )
}

/** The width and height, in dp, of each component that names one, by its id. */
private fun RcDocument.fixedSizes(density: Float): Map<Int, Pair<Float?, Float?>> {
  val sizes = mutableMapOf<Int, Pair<Float?, Float?>>()
  fun dp(type: Int?, value: RcFloatWord?): Float? =
    when {
      value == null || value.isNaNEncoded -> null
      type == RcDimensionType.EXACT -> value.value / density
      type == RcDimensionType.EXACT_DP -> value.value
      else -> null
    }?.takeIf { it > 0f }
  fun visit(node: RcLayoutNode) {
    val width = node.modifiers.width?.let { dp(it.type, it.value) }
    val height = node.modifiers.height?.let { dp(it.type, it.value) }
    if (width != null || height != null) sizes[node.componentId] = width to height
    node.inside.forEach(::visit)
  }
  RcLayoutTree.build(RcDocumentLinker.link(this))?.let(::visit)
  return sizes
}

private fun laidOutText(
  text: String,
  content: LayoutCoordinates,
  layout: TextLayoutResult,
  density: Float,
): LaidOutText {
  val at = content.localToRoot(Offset.Zero)
  val lines = 0 until layout.lineCount
  // The ink's own width, not its box's: a box may be wider than the widget with its text inside.
  val left = lines.minOfOrNull { layout.getLineLeft(it) } ?: 0f
  val right = lines.maxOfOrNull { layout.getLineRight(it) } ?: 0f
  val style = layout.layoutInput.style.fontSize
  val size = with(layout.layoutInput.density) { if (style.isSp) style.toPx() else 14.sp.toPx() }
  return LaidOutText(
    text = text,
    cut = lines.any(layout::isLineEllipsized) || layout.didOverflowWidth,
    sliced = layout.multiParagraph.height - layout.size.height > SLICED_SHARE * size,
    sizeDp = size / density,
    left = (at.x + left) / density,
    top = at.y / density,
    right = (at.x + right) / density,
    bottom = (at.y + layout.size.height) / density,
  )
}

@Composable
private fun PlayedDocument(
  document: RcDocument,
  bytes: ByteArray,
  values: Map<String, RcNamedValue>,
  clock: HaClock,
) {
  val named =
    remember(values) { mutableStateMapOf<String, RcNamedValue>().apply { putAll(values) } }
  val time = remember(clock) { clock.asRcTimeSource() }
  RcErrorBoundary(bytes, namedValues = { values }) {
    CompositionLocalProvider(LocalRcTimeSource provides time) {
      RcComposePlayer(document, NoPictures, namedValues = named, typefaces = PreviewTypefaces)
    }
  }
}

/** One frame of a sheet: a widget, or the card in the app. */
internal class SheetFrame(
  val name: String,
  val widthDp: Int,
  val heightDp: Int,
  val image: Image?,
  val findings: WidgetFindings,
  val onWatch: Boolean = false,
)

/** One row of a sheet: a card in one situation, everywhere it can be. */
internal class SheetBand(val situation: String, val frames: List<SheetFrame>)

/**
 * [bands] as pictures to look at, each small enough to read in a chat ([SHEET_PX] a side). A band
 * is split over two only when it is too tall for one.
 */
internal fun drawSheets(title: String, bands: List<SheetBand>): List<ByteArray> {
  val heading = drawPart { SheetTitle(title) }
  val pictures = listOf(heading) + bands.flatMap { drawBand(it, SHEET_PX - heading.height) }
  val sheets = mutableListOf(mutableListOf(pictures.first()))
  for (picture in pictures.drop(1)) {
    val sheet = sheets.last()
    if (sheet.size > 1 && sheet.sumOf { it.height } + picture.height > SHEET_PX)
      sheets += mutableListOf(pictures.first(), picture)
    else sheet += picture
  }
  return sheets.map { parts ->
    val surface = Surface.makeRasterN32Premul(SHEET_PX, parts.sumOf { it.height })
    var y = 0
    for (part in parts) {
      surface.canvas.drawImage(part, 0f, y.toFloat())
      y += part.height
    }
    checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
  }
}

/** [band], in as many parts as it takes for each to be at most [maxPx] tall. */
private fun drawBand(band: SheetBand, maxPx: Int): List<Image> {
  val whole = drawPart { Band(band) }
  if (whole.height <= maxPx || band.frames.size < 2) return listOf(whole)
  return band.frames.chunked((band.frames.size + 1) / 2).flatMap {
    drawBand(SheetBand(band.situation, it), maxPx)
  }
}

private fun drawPart(content: @Composable () -> Unit): Image {
  var height = 1
  fun scene(heightPx: Int): Image =
    ImageComposeScene(SHEET_PX, heightPx, Density(SHEET_DENSITY)) {
        Box(
          Modifier.layout { measurable, _ ->
            val placeable =
              measurable.measure(Constraints(minWidth = SHEET_PX, maxWidth = SHEET_PX))
            height = placeable.height
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
          },
          propagateMinConstraints = true,
        ) {
          content()
        }
      }
      .use { it.render(0L) }
  scene(1)
  return scene(height.coerceAtLeast(1))
}

@Composable
private fun SheetText(
  text: String,
  size: Int = 13,
  color: Color = Ink,
  bold: Boolean = false,
  maxLines: Int = Int.MAX_VALUE,
) {
  Text(
    text,
    color = color,
    fontSize = size.sp,
    lineHeight = (size + 4).sp,
    fontFamily = PreviewTypefaces.default,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
  )
}

@Composable
private fun SheetTitle(title: String) {
  Box(Modifier.background(Paper).fillMaxWidth().padding(start = 20.dp, top = 16.dp)) {
    SheetText(title, size = 20, bold = true)
  }
}

@Composable
private fun Band(band: SheetBand) {
  Column(
    Modifier.background(Paper).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    SheetText(band.situation, size = 16, bold = true)
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      band.frames.forEach { Frame(it) }
    }
  }
}

@Composable
private fun Frame(frame: SheetFrame) {
  val bad = frame.findings.problems.isNotEmpty()
  Column(
    Modifier.width(maxOf(frame.widthDp, CAPTION_WIDTH_DP).dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    SheetText(frame.name, color = if (bad) Warning else Ink, bold = bad)
    Box(
      Modifier.size(frame.widthDp.dp, frame.heightDp.dp)
        // Unlike any card, so what a widget leaves empty shows.
        .background(if (frame.onWatch) Color.Black else Wallpaper)
        .border(1.dp, if (bad) Warning else Color.Transparent),
      contentAlignment = Alignment.TopStart,
    ) {
      frame.image?.let {
        ComposeImage(
          it.toComposeImageBitmap(),
          contentDescription = null,
          Modifier.size(frame.widthDp.dp, frame.heightDp.dp),
          // A card cut to fit the sheet shows its top.
          alignment = Alignment.TopStart,
          contentScale = ContentScale.FillWidth,
        )
      }
    }
    // The report has each in full.
    frame.findings.problems.forEach {
      SheetText(it.text, size = 11, color = Warning, maxLines = 5)
    }
  }
}

private val Paper = Color(0xFFF6F7F9)
private val Ink = Color(0xFF1C1F24)
private val Warning = Color(0xFFB3261E)
private val Wallpaper = Color(0xFF8FA3B5)

/** Wide enough to say what is wrong beside the smallest widget. */
private const val CAPTION_WIDTH_DP = 130

/** A picture this large still shows whole and sharp in a chat. */
private const val SHEET_PX = 1800
private const val SHEET_DENSITY = 1.2f

/** A part with less of its size than this is cut or squashed, not rounded. */
private const val SQUEEZED = 0.9f

/** A hairline or a dot: its rounding is most of it. */
private const val SMALL_PART_DP = 8f

/** A line's own spacing may be cut; this much of a letter's height is the letter. */
private const val SLICED_SHARE = 0.3f

private const val FRAME_NANOS = 16_000_000L
private const val SETTLED_NANOS = 2_000_000_000L
private const val MAX_CARD_PX = 4096
