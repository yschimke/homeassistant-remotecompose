package ee.schimke.terrazzo.desktop.preview

import ee.schimke.ha.rc.components.HaLockBadgeReachDp
import kotlin.math.abs
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image

/** One text a card laid out, where it is in its widget. All in dp from the widget's top left. */
internal class LaidOutText(
  val text: String,
  /** What fits of it is followed by "…", or it is cut without one. */
  val cut: Boolean,
  /** Its box is shorter than its letters, so they are cut through. */
  val sliced: Boolean,
  val sizeDp: Float,
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
)

/** A kind of finding, named as a summary says it. */
internal enum class FindingKind(val says: String) {
  NothingDrawn("nothing is drawn"),
  NotTheDesign("the app's own card is drawn, not the design"),
  Shrunk("the design is shrunk too small to use"),
  SmallText("text is too small to read"),
  OffTheEdge("part of the card is cut off"),
  StopsShort("the card stops short of the widget's frame"),
  Pinned("content sits at the top over blank space"),
  Sparse("content is small in a large widget"),
  Cut("text is cut"),
}

internal class Finding(val kind: FindingKind, val text: String) {
  override fun equals(other: Any?) = other is Finding && other.kind == kind && other.text == text

  override fun hashCode() = text.hashCode()
}

/**
 * What a reader of the picture might miss, found without them: [problems] are a widget nobody
 * should ship, [remarks] are things to look at.
 */
internal class WidgetFindings(val problems: List<Finding>, val remarks: List<Finding>)

/** What is wrong with [drawn], [document] as it plays at [place]. */
internal fun findingsOf(
  place: PreviewPlace,
  document: WidgetDocument,
  drawn: DrawnDocument?,
  density: Float,
  longNames: Boolean,
): WidgetFindings {
  val problems = mutableListOf<Finding>()
  val remarks = mutableListOf<Finding>()
  fun problem(kind: FindingKind, text: String) = problems.add(Finding(kind, text)).let {}
  document.refusal?.let { reason ->
    if (document.bytes == null) problem(FindingKind.NothingDrawn, "nothing is drawn: $reason")
    else problem(FindingKind.NotTheDesign, "the app's own card is drawn, not the design: $reason")
  }
  if (drawn == null || document.bytes == null) return WidgetFindings(problems, remarks)
  val texts = drawn.texts
  val width = place.widthDp
  val height = place.heightDp

  if (document.scale < SMALLEST_SCALE)
    problem(
      FindingKind.Shrunk,
      "the design is shrunk to ${(document.scale * 100).roundToInt()}% to fit: it is laid out " +
        "for a dashboard, not for this size",
    )
  val small = texts.filter { it.sizeDp < SMALLEST_TEXT_DP }
  if (small.isNotEmpty())
    problem(
      FindingKind.SmallText,
      "text too small to read (${small.minOf { it.sizeDp }.oneDecimal()} dp): ${small.quoted()}",
    )

  fun off(side: String, beyond: (LaidOutText) -> Float) {
    val over = texts.filter { beyond(it) > EDGE_SLACK_DP }
    val cut = drawn.beyond[side] ?: 0f
    if (over.isNotEmpty())
      problem(FindingKind.OffTheEdge, "text runs off the $side: ${over.quoted()}")
    else if (cut > EDGE_SLACK_DP)
      problem(
        FindingKind.OffTheEdge,
        "part of the card is cut off: it reaches ${cut.roundToInt()} dp past the $side",
      )
  }
  off("left edge") { -it.left }
  off("right edge") { it.right - width }
  off("top") { -it.top }
  off("bottom") { it.bottom - height }

  val sliced = texts.filter { it.sliced }
  if (problems.none { it.kind == FindingKind.OffTheEdge }) {
    val squeezed = drawn.squeezed
    if (sliced.isNotEmpty())
      problem(FindingKind.OffTheEdge, "text is cut through: ${sliced.quoted()}")
    else if (squeezed != null)
      problem(
        FindingKind.OffTheEdge,
        "part of the card is cut off or squashed: it is ${squeezed.first} dp and gets " +
          "${squeezed.second} dp",
      )
  }

  val picture = PictureLayout.of(drawn.image, density, document.lockBadge)
  val gaps = picture.gaps.filter { (_, dp) -> dp > GAP_DP }
  val rows = (place as? PreviewPlace.Launcher)?.rows ?: 1
  when {
    picture.blank -> problem(FindingKind.NothingDrawn, "the widget is blank")
    gaps.isNotEmpty() ->
      problem(
        FindingKind.StopsShort,
        "the card stops short of the widget's frame, leaving " +
          gaps.entries.joinToString(" and ") { (side, dp) -> "$dp dp $side" } +
          " of $width x $height dp empty",
      )
    picture.fullBleed -> Unit
    rows >= 2 && picture.below - picture.above > height * PINNED_FRACTION ->
      problem(
        FindingKind.Pinned,
        "the card's content sits at the top, with ${picture.below} dp blank under it",
      )
    picture.contentShare < SPARSE_SHARE ->
      remarks +=
        Finding(
          FindingKind.Sparse,
          "content takes ${(picture.contentShare * 100).roundToInt()}% of the widget: there is " +
            "room to show more, or to draw it larger",
        )
  }

  // A long name is meant to be cut; a value or an ordinary name isn't.
  val cut = texts.filter { it.cut }
  if (cut.isNotEmpty() && !longNames)
    remarks += Finding(FindingKind.Cut, "text is cut: ${cut.quoted()}")
  return WidgetFindings(problems.distinct(), remarks)
}

private fun List<LaidOutText>.quoted(): String = map {
  it.text
}
  .distinct()
  .let { all ->
    all.take(3).joinToString { "“$it”" } + if (all.size > 3) " and ${all.size - 3} more" else ""
  }

private fun Float.oneDecimal(): String = "${(this * 10).roundToInt() / 10f}"

/**
 * Below this a dashboard design's 14 sp text is under 8 dp and its buttons are half a fingertip:
 * the picture may look right, but nobody can use it.
 */
private const val SMALLEST_SCALE = 0.6f
private const val SMALLEST_TEXT_DP = 8f

/** Text drawn this far over an edge is a rounding, or a glyph's own margin. */
private const val EDGE_SLACK_DP = 2f

/** A widget's rounded corners and hairline border leave less than this. */
private const val GAP_DP = 6

/** As the launcher sweep test has it: more blank under the content than over it is "pinned". */
private const val PINNED_FRACTION = 0.25f

/** Under this share of the widget, content is a small thing in a large box. */
private const val SPARSE_SHARE = 0.1f

/** Where a widget's picture has paint, and where in it there is anything but its surface. In dp. */
internal class PictureLayout(
  /** The transparent band at each side the card's surface doesn't reach. */
  val gaps: Map<String, Int>,
  /** Blank surface above and below the content. */
  val above: Int,
  val below: Int,
  /** The box around the content, as a share of the widget. */
  val contentShare: Float,
  /** Content runs around the edge: a photo or a gradient, with no surface to tell it from. */
  val fullBleed: Boolean,
  val blank: Boolean,
) {
  companion object {
    private const val DISTANCE = 40
    private const val INSET_DP = 3
    private const val CORNER_DP = 26

    /** The layout of [image]. A [lockBadge] in its top end corner is no part of the content. */
    fun of(image: Image, density: Float, lockBadge: Boolean = false): PictureLayout {
      val bitmap = Bitmap.makeFromImage(image)
      val bytes = checkNotNull(bitmap.readPixels())
      val w = image.width
      val h = image.height
      fun channel(x: Int, y: Int, c: Int) = bytes[(y * w + x) * 4 + c].toInt() and 0xFF
      fun painted(x: Int, y: Int) = channel(x, y, 3) >= 128
      fun dp(px: Int) = (px / density).roundToInt()

      val paintedRows = (0 until h).filter { y -> (0 until w step 2).any { painted(it, y) } }
      val paintedColumns = (0 until w).filter { x -> (0 until h step 2).any { painted(x, it) } }
      if (paintedRows.isEmpty()) return PictureLayout(emptyMap(), 0, 0, 0f, false, blank = true)
      val gaps =
        mapOf(
          "above" to dp(paintedRows.first()),
          "below" to dp(h - 1 - paintedRows.last()),
          "at the left" to dp(paintedColumns.first()),
          "at the right" to dp(w - 1 - paintedColumns.last()),
        )

      // The surface is the commonest colour on a ring just inside the edge.
      val inset = (INSET_DP * density).toInt()
      val corner = minOf((CORNER_DP * density).toInt(), minOf(w, h) / 3)
      fun colour(x: Int, y: Int) =
        (channel(x, y, 0) shl 16) or (channel(x, y, 1) shl 8) or channel(x, y, 2)
      val ring = buildList {
        for (x in corner until w - corner) {
          add(colour(x, inset))
          add(colour(x, h - 1 - inset))
        }
        for (y in corner until h - corner) {
          add(colour(inset, y))
          add(colour(w - 1 - inset, y))
        }
      }
      val surface = ring.groupingBy { it }.eachCount().maxBy { it.value }.key
      fun far(a: Int): Boolean =
        abs((a shr 16 and 0xFF) - (surface shr 16 and 0xFF)) +
          abs((a shr 8 and 0xFF) - (surface shr 8 and 0xFF)) +
          abs((a and 0xFF) - (surface and 0xFF)) > DISTANCE
      val badge = if (lockBadge) ((HaLockBadgeReachDp + 1) * density).roundToInt() else 0
      var top = h
      var bottom = -1
      var left = w
      var right = -1
      for (y in inset until h - inset) {
        val from = if (y < corner || y >= h - corner) corner else inset
        for (x in from until w - from) {
          if (x >= w - badge && y < badge) continue
          if (!painted(x, y) || !far(colour(x, y))) continue
          if (y < top) top = y
          if (y > bottom) bottom = y
          if (x < left) left = x
          if (x > right) right = x
        }
      }
      val empty = bottom < 0
      return PictureLayout(
        gaps = gaps,
        above = if (empty) 0 else dp(top),
        below = if (empty) 0 else dp(h - 1 - bottom),
        contentShare =
          if (empty) 0f else (right - left + 1f) * (bottom - top + 1f) / (w.toFloat() * h),
        fullBleed = ring.count(::far) > ring.size / 3,
        blank = empty,
      )
    }
  }
}
