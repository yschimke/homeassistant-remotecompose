package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import java.io.File
import org.robolectric.RuntimeEnvironment

/**
 * Every built-in card type, as the launcher widget draws it (the real path: a template captured at
 * the widget's size, baked with its values, or a direct capture for a card with no design) on each
 * launcher grid size from 1×1 to 4×3, on Android's `(73n − 16) × (118m − 16)` cells. The renders
 * land in `build/launcher-sweep/` for review, with `report.tsv` listing every finding.
 *
 * Each render is checked against the launcher rules in docs/architecture/adaptive-card-layouts.md:
 * content must not run off the cell's right or bottom edge (clipped), and a cell of two rows or
 * more must not hold its content against the top with the rest blank (pinned — "No dead space").
 * The test fails on any size that gives no widget and on any finding.
 */
val LauncherGridSweepTest by testSuite {
  robolectricTestSuite<LauncherGridSweepTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class LauncherGridSweepTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        var shown by mutableStateOf<Shown?>(null)

        var contentSet = false

        fun render(file: File, bytes: ByteArray, width: Int, height: Int): Bitmap {
          if (!contentSet) {
            compose.setContent {
              val current = shown ?: return@setContent
              Box(Modifier.size(current.width.dp, current.height.dp).testTag("widget")) {
                key(current) {
                  HaRcComposePlayer(
                    documentBytes = current.bytes,
                    modifier = Modifier.size(current.width.dp, current.height.dp),
                    onIncomplete = { error("${file.name} must play: $it") },
                  )
                }
              }
            }
            contentSet = true
          }
          compose.runOnIdle { shown = Shown(bytes, width, height) }
          compose.waitForIdle()
          val image = compose.onNodeWithTag("widget").captureToImage().asAndroidBitmap()
          file.parentFile.mkdirs()
          file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
          return image
        }
      }
    } asContextForEach
      {
        test("every card on every launcher cell") {
          val out = File(System.getProperty("launcherSweepOut") ?: "build/launcher-sweep")
          val missing = mutableListOf<String>()
          val findings = mutableListOf<String>()
          val report = StringBuilder("card\tcell\ttop\tbottom\tleft\tright\tfindings\n")
          for ((name, card) in launcherSweepCards) for (m in 1..3) for (n in 1..4) {
            val (width, height) = launcherCell(n, m)
            val baked =
              LauncherDesigns.render(
                context,
                card,
                launcherSweepSnapshot,
                width,
                height,
                densityDpi = 160,
                dark = true,
                systemTheme = false,
                registry = registry,
              )
            // Cards with no launcher design capture directly, as TerrazzoWidgetProvider does.
            val bytes =
              baked?.bytes
                ?: runCatching {
                  captureLauncherWidgetDocument(
                      context,
                      card,
                      launcherSweepSnapshot,
                      registry,
                      width,
                      height,
                      densityDpi = 160,
                      captureProfile = widgetsProfile,
                      dark = true,
                      fetchImage = { null },
                    )
                    .bytes
                }
                  .getOrNull()
            if (bytes == null) {
              missing += "$name ${n}x$m"
              continue
            }
            val image = render(out.resolve("$name-${n}x$m.png"), bytes, width, height)
            val layout = LauncherCellLayout.of(image)
            val problems = layout.findings(columns = n, rows = m)
            report.append(
              "$name\t${n}x$m\t${layout.top}\t${layout.bottom}\t${layout.left}\t${layout.right}\t",
            )
            report.append(problems.joinToString(",")).append('\n')
            problems.forEach { findings += "$name ${n}x$m: $it" }
          }
          out.mkdirs()
          out.resolve("report.tsv").writeText(report.toString())
          kotlin.test.assertEquals(emptyList(), missing, "sizes with no widget")
          kotlin.test.assertEquals(emptyList(), findings, "see ${out.resolve("report.tsv")}")
        }
      }
  })

private class Shown(val bytes: ByteArray, val width: Int, val height: Int)

private val registry by lazy { CardDesignTemplates.defaultTemplateRegistry }

private val context
  get() = RuntimeEnvironment.getApplication()

/**
 * Where a rendered launcher widget's content sits in its cell, as the gaps (px) between the content
 * and the widget surface's inner edge, read off the pixels: the surface colour is the commonest
 * colour on a ring just inside its border, and content is anything far from it.
 */
internal class LauncherCellLayout(
  val width: Int,
  val height: Int,
  val top: Int,
  val bottom: Int,
  val left: Int,
  val right: Int,
  /** The content reaches the right edge on this many rows of text-sized height. */
  val rightEdgeRows: Int,
  val fullBleed: Boolean,
  /** The bottom row's content reaches both side edges: a band, not a cut line of text. */
  val bottomBand: Boolean,
) {
  /**
   * The launcher rules a render breaks: `clipped` when content runs into the right edge (text cut
   * by the cell, not an inset row), `pinned` when a cell of two rows or more holds its content to
   * the top and leaves the bottom blank.
   */
  fun findings(columns: Int, rows: Int): List<String> = buildList {
    if (fullBleed) return@buildList
    // Content as near the left edge as the right (a centred chip as wide as the cell) isn't cut.
    if (rightEdgeRows >= CLIP_ROWS && left - right > EDGE) add("clipped")
    // Content running into the bottom edge under a padded top has run out of height; a band drawn
    // edge to edge there (a picture's strip) is meant to.
    if (bottom <= 1 && top - bottom > CLIP_ROWS && !bottomBand) add("clipped-bottom")
    if (rows >= 2 && bottom - top > height * PINNED_FRACTION) add("pinned")
  }

  companion object {
    /** Inset past the surface's 1 dp border and anti-aliased edge. */
    private const val INSET = 3

    /** Rows touching the right edge before it counts as clipped text: a glyph run, not a dot. */
    private const val CLIP_ROWS = 6

    /** Blank below the content exceeding blank above it by this share of the cell is "pinned". */
    private const val PINNED_FRACTION = 0.25

    private const val DISTANCE = 48

    /** How near the inner edge (px) content counts as touching it. */
    private const val EDGE = 3

    fun of(image: Bitmap): LauncherCellLayout {
      val w = image.width
      val h = image.height
      val pixels = IntArray(w * h)
      image.getPixels(pixels, 0, w, 0, 0, w, h)
      val corner = 14
      val ring = buildList {
        for (x in corner until w - corner) {
          add(pixels[INSET * w + x])
          add(pixels[(h - 1 - INSET) * w + x])
        }
        for (y in corner until h - corner) {
          add(pixels[y * w + INSET])
          add(pixels[y * w + w - 1 - INSET])
        }
      }
      val counts = ring.groupingBy { it }.eachCount()
      val surface = counts.maxBy { it.value }.key
      val ringContent = ring.count { distance(it, surface) > DISTANCE }
      fun content(x: Int, y: Int) = distance(pixels[y * w + x], surface) > DISTANCE
      var top = -1
      var bottom = -1
      var left = w
      var right = -1
      for (y in INSET until h - INSET) {
        val xFrom = if (y < corner || y >= h - corner) corner else INSET
        for (x in xFrom until w - xFrom) {
          if (content(x, y)) {
            if (top < 0) top = y
            bottom = y
            if (x < left) left = x
            if (x > right) right = x
          }
        }
      }
      // Overflow is lopsided: a row of text starts at the left padding and runs off the right
      // edge. Content at both edges (an image, a centred chip as wide as the cell) is not cut.
      var edgeRows = 0
      for (y in corner until h - corner) {
        val atRight = (w - INSET - EDGE until w - INSET).any { content(it, y) }
        val atLeft = (INSET until INSET + EDGE).any { content(it, y) }
        if (atRight && !atLeft) edgeRows++
      }
      val empty = top < 0
      return LauncherCellLayout(
        width = w,
        height = h,
        top = if (empty) h else top - INSET,
        bottom = if (empty) h else h - 1 - INSET - bottom,
        left = if (empty) w else left - INSET,
        right = if (empty) w else w - 1 - INSET - right,
        rightEdgeRows = edgeRows,
        bottomBand =
          // The last row above the border, at either rounded corner's inner end.
          (h - 2 - INSET).let { y ->
            content(INSET + corner, y) && content(w - 1 - INSET - corner, y)
          },
        fullBleed = ringContent > ring.size / 3,
      )
    }

    private fun distance(a: Int, b: Int): Int {
      val dr = ((a shr 16) and 0xff) - ((b shr 16) and 0xff)
      val dg = ((a shr 8) and 0xff) - ((b shr 8) and 0xff)
      val db = (a and 0xff) - (b and 0xff)
      return kotlin.math.abs(dr) + kotlin.math.abs(dg) + kotlin.math.abs(db)
    }
  }
}
