package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaGridLayout
import ee.schimke.ha.rc.components.ProvideHaTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.haThemeFor
import java.io.File
import kotlin.math.abs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * `grid` columns and picture `aspect_ratio` at playback: one captured document, played through the
 * default (Compose) card player at different widths, lays its cells out per row by the width it is
 * given and sizes square / aspect cells from their live width. Heights are the observable result: a
 * row of squares is as tall as one cell is wide.
 *
 * Renders land in `build/grid-layout-playback/` for review. Known player issue, not the grid's: a
 * `RemoteSizeBreakpoint` tier first revealed by a resize draws its icon chips without their round
 * clip in the Compose card player (it reproduces with a single tile behind a breakpoint, no grid),
 * so the second width of a test that crosses the grid's gate shows square chips.
 */
val GridLayoutPlaybackTest by testSuite {
  robolectricTestSuite<GridLayoutPlaybackTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w1000dp-h2000dp"
      },
  )
}

internal class GridLayoutPlaybackTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val registry = defaultRegistry()

        /**
         * Plays [card]'s one document at each of [widthsDp] in turn; returns each played height in
         * dp.
         */
        fun heightsAt(
          name: String,
          card: CardConfig,
          vararg widthsDp: Int,
          mode: CardSizeMode = CardSizeMode.Wrap,
          capturePerWidth: Boolean = false,
        ): List<Float> {
          val theme = haThemeFor(ThemeStyle.TerrazzoHome, darkTheme = true)
          var width by mutableIntStateOf(widthsDp.first())
          compose.setContent {
            Box(Modifier.width(width.dp).testTag("card")) {
              CachedCardPreview(
                // One key: every width plays the same captured document — unless, like the
                // launcher, the document is re-captured for every width it is shown at.
                cacheKey =
                  if (capturePerWidth) "grid-playback-$name-$width" else "grid-playback-$name",
                profile = androidXExperimentalWrap,
                card = card,
                snapshot = snapshot,
              ) {
                CompositionLocalProvider(
                  LocalWidgetCaptureSizeDp provides
                    if (capturePerWidth) WidgetCaptureSizeDp(width, heightDp = 400) else null,
                ) {
                  ProvideCardRegistry(registry) {
                    ProvideCardSizeMode(mode) {
                      ProvideHaTheme(theme) {
                        RenderChild(card, snapshot, RemoteModifier.fillMaxWidth())
                      }
                    }
                  }
                }
              }
            }
          }
          return widthsDp.map { w ->
            compose.runOnIdle { width = w }
            compose.waitForIdle()
            played[w] = save("$name-${w}dp")
            compose
              .onNodeWithTag("card")
              .getUnclippedBoundsInRoot()
              .let { it.bottom - it.top }
              .value
          }
        }

        /** The last frame played at each width, by width in dp. */
        val played = mutableMapOf<Int, PixelMap>()

        fun save(name: String): PixelMap {
          val image = compose.onNodeWithTag("card").captureToImage()
          val dir = File("build/grid-layout-playback").also { it.mkdirs() }
          dir.resolve("$name.png").outputStream().use {
            image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
          }
          return image.toPixelMap()
        }

        /**
         * The row of [perRow] equal cells played at [widthDp], sampled across its middle at [yDp]:
         * each cell sits where `(width − gaps) ÷ perRow` puts it, with an empty gap between
         * neighbours, so no cell is wider than its share and none runs past the right edge.
         */
        fun assertCellsFit(widthDp: Int, perRow: Int, yDp: Float, what: String) {
          val pixels = played.getValue(widthDp)
          val scale = pixels.width / widthDp.toFloat()
          val y = (yDp * scale).toInt()
          val cell = (widthDp - 8f * (perRow - 1)) / perRow
          for (k in 0 until perRow) {
            val start = k * (cell + 8f)
            // The cell itself has content across its middle.
            val mid = ((start + cell / 2f) * scale).toInt()
            assertTrue(
              !isBackground(pixels[mid, y]),
              "$what: cell $k should have content at x=$mid",
            )
            if (k > 0) {
              // The gap before it is empty: a cell sized width ÷ perRow (gaps ignored) covers it.
              val gap = start - 8f
              for (x in ((gap + 2f) * scale).toInt()..((gap + 6f) * scale).toInt()) {
                assertTrue(
                  isBackground(pixels[x, y]),
                  "$what: gap before cell $k should be empty at x=$x (cells overflow the row)",
                )
              }
            }
          }
        }
      }
    } asContextForEach
      {
        test("two square pictures share a row and grow with the width") {
          val (phone, tablet) = heightsAt("square-pictures", squarePictures, 360, 700)
          // Two squares side by side: one row as tall as a cell is wide.
          assertNear((360f - 8f) / 2f, phone, "360 dp")
          assertNear((700f - 8f) / 2f, tablet, "700 dp")
          assertCellsFit(360, perRow = 2, yDp = phone / 2f, "pictures at 360 dp")
          assertCellsFit(700, perRow = 2, yDp = tablet / 2f, "pictures at 700 dp")
        }

        test("two square pictures stack when too narrow for two") {
          // 2 × 140 + 8 = 288 dp is the narrowest two-across row; at 250 dp each picture takes a
          // row.
          val (narrow) = heightsAt("square-pictures-narrow", squarePictures, 250)
          assertNear(250f * 2f + 8f, narrow, "250 dp")
        }

        test("four column buttons fit a phone row as squares") {
          val (phone, narrow) = heightsAt("four-buttons", fourButtons, 360, 300)
          assertNear((360f - 3 * 8f) / 4f, phone, "360 dp, one row of four")
          // 300 dp is narrower than four 80 dp cells: three to a row, then one.
          val cell = (300f - 2 * 8f) / 3f
          assertNear(cell * 2 + 8f, narrow, "300 dp, three and one")
          assertCellsFit(360, perRow = 4, yDp = phone / 2f, "buttons at 360 dp")
          assertCellsFit(300, perRow = 3, yDp = cell / 2f, "buttons at 300 dp")
        }

        test("four column buttons at a tablet width") {
          val (tablet) = heightsAt("four-buttons-700", fourButtons, 700)
          assertNear((700f - 3 * 8f) / 4f, tablet, "700 dp, one row of four")
          assertCellsFit(700, perRow = 4, yDp = tablet / 2f, "buttons at 700 dp")
        }

        test("tile grid wraps to more rows on a phone") {
          val (phone, tablet) = heightsAt("tiles", sixTiles, 360, 700)
          // Tiles keep their own height; a phone lays out 2 per row (3 rows), a tablet 3 (2 rows).
          val rowWithGap = (phone - tablet) // one extra row and its gap
          assertTrue(
            rowWithGap > 30f,
            "phone ($phone dp) should be one row taller than tablet ($tablet)",
          )
          assertNear(tablet * 1.5f + 4f, phone, "three rows vs two")
          assertCellsFit(360, perRow = 2, yDp = 24f, "tiles at 360 dp")
          assertCellsFit(700, perRow = 3, yDp = 24f, "tiles at 700 dp")
        }

        test("a hidden child takes no column of a horizontal stack") {
          val stack =
            card(
              """{"type":"horizontal-stack","cards":[
          {"type":"tile","entity":"light.kitchen"},
          {"type":"tile","entity":"switch.pump",$whileOfficeIsOn},
          {"type":"tile","entity":"switch.fan"}]}""",
            )
          val (phone) = heightsAt("horizontal-hidden", stack, 360)
          assertCellsFit(360, perRow = 2, yDp = phone / 2f, "two shown tiles")
        }

        test("a hidden child takes no row or gap of a vertical stack") {
          fun picture(more: String = "") =
            """{"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"1:1"$more}"""
          val stack =
            card(
              """{"type":"vertical-stack",
          "cards":[${picture()},${picture(",$whileOfficeIsOn")},${picture()}]}""",
            )
          val (height) = heightsAt("vertical-hidden", stack, 300)
          assertNear(300f * 2f + 8f, height, "two shown pictures")
        }

        /**
         * An odd tile out spans its row rather than sitting beside an empty column: the second
         * row's one tile has content where the first row's gap and second cell are.
         */
        test("a short last row of tiles stretches across the grid") {
          val (height) = heightsAt("three-tiles", threeTiles, 360)
          val pixels = played.getValue(360)
          val scale = pixels.width / 360f
          val rowHeight = (height - 8f) / 2f
          val y = ((rowHeight + 8f + rowHeight / 2f) * scale).toInt()
          for (xDp in listOf(178f, 270f)) {
            assertTrue(
              !isBackground(pixels[(xDp * scale).toInt(), y]),
              "the last row's tile should cover x=$xDp dp",
            )
          }
          assertCellsFit(360, perRow = 2, yDp = rowHeight / 2f, "the full first row")
        }

        /**
         * A picture alone in a 2-column grid keeps HA's column: a column's square, not a square as
         * wide as the grid (a 360 dp tall picture on a phone).
         */
        test("a lone picture keeps its column") {
          val (phone) = heightsAt("lone-picture", lonePicture, 360)
          assertNear((360f - 8f) / 2f, phone, "one column's square")
        }

        /**
         * A picture grid's short last row isn't stretched: the third picture is a column's square.
         */
        test("a picture grids short last row keeps its columns") {
          val (phone) = heightsAt("three-pictures", threePictures, 360)
          val cell = (360f - 8f) / 2f
          assertNear(cell * 2 + 8f, phone, "two rows of column squares")
        }

        /**
         * A hidden conditional takes no cell: the grid lays its shown cards out as if it weren't
         * there. Before, its full-width (240 dp) default minimum forced the whole grid to one card
         * per row on a phone, with an empty cell where each hidden card sat.
         */
        test("hidden conditionals take no cell") {
          heightsAt("four-tiles-hidden-conditionals", fourTilesAndHiddenConditionals, 360)
          // Two to a row: with one per row each tile spans the gap this checks for.
          assertCellsFit(360, perRow = 2, yDp = 24f, "tiles beside hidden conditionals")
        }

        test("a widget grid of buttons keeps its minimum on a narrow slot") {
          // Captured once and played through the runtime gate (a Wear slot): below the four-across
          // threshold the narrow tier is what fits the widget floor — one 80 dp button per row —
          // not the three that fit a phone, which at 160 dp would be 48 dp each.
          val (w200, w160) =
            heightsAt("four-buttons-fixed", fourButtons, 200, 160, mode = CardSizeMode.Fixed)
          assertNear(4 * 200f + 3 * 8f, w200, "200 dp, one per row")
          assertNear(4 * 160f + 3 * 8f, w160, "160 dp, one per row")
          assertCellsAtLeast(80, 200, perRow = 1, "buttons at 200 dp")
          assertCellsAtLeast(80, 160, perRow = 1, "buttons at 160 dp")
          assertCellsFit(200, perRow = 1, yDp = 100f, "buttons at 200 dp")
          assertCellsFit(160, perRow = 1, yDp = 80f, "buttons at 160 dp")
        }

        test("a launcher grid of buttons fits its capture width") {
          // The launcher re-captures for every size: two 80 dp buttons fit 200 dp. At 160 dp one
          // would fit across, but four 160 dp squares one per row overrun the widget's 400 dp
          // height, so two 76 dp squares share each row (HaGridLayout.fit) and all four cards still
          // show.
          val (w200, w160) =
            heightsAt(
              "four-buttons-launcher",
              fourButtons,
              200,
              160,
              mode = CardSizeMode.Fixed,
              capturePerWidth = true,
            )
          val cell200 = (200f - 8f) / 2f
          assertNear(cell200 * 2 + 8f, w200, "200 dp, two rows of two")
          val cell160 = (160f - 8f) / 2f
          assertNear(cell160 * 2 + 8f, w160, "160 dp, two rows of two that fit its height")
          assertCellsAtLeast(80, 200, perRow = 2, "buttons at 200 dp")
          assertCellsAtLeast(HaGridLayout.MIN_FIXED_CELL_DP, 160, perRow = 2, "buttons at 160 dp")
          assertCellsFit(200, perRow = 2, yDp = cell200 / 2f, "buttons at 200 dp")
          assertCellsFit(160, perRow = 2, yDp = cell160 / 2f, "buttons at 160 dp")
        }

        /**
         * A grid nested in a horizontal stack lays its rows out for its own half of the launcher
         * widget, not the whole widget: at 400 dp each grid has (400 − 8) ÷ 2 = 196 dp, so its four
         * 80 dp buttons go two to a row as squares. Planned from the widget's 400 dp, all four
         * would share one row at about 43 dp each.
         */
        test("a launcher grid inside a stack fits its own share") {
          val grid = fourButtons.raw.toString()
          val stack = card("""{"type":"horizontal-stack","cards":[$grid,$grid]}""")
          val (height) =
            heightsAt(
              "stacked-grids-launcher",
              stack,
              400,
              mode = CardSizeMode.Fixed,
              capturePerWidth = true,
            )
          val cell = (196f - 8f) / 2f
          assertNear(cell * 2 + 8f, height, "two rows of two square buttons in each half")
        }

        test("a widget grid of tiles is one column on a narrow slot") {
          val (w200, w160) = heightsAt("tiles-fixed", sixTiles, 200, 160, mode = CardSizeMode.Fixed)
          assertTrue(w200 > 0f && w160 > 0f, "tiles should play at 200 and 160 dp")
          assertCellsAtLeast(140, 200, perRow = 1, "tiles at 200 dp")
          assertCellsFit(200, perRow = 1, yDp = 24f, "tiles at 200 dp")
          assertCellsFit(160, perRow = 1, yDp = 24f, "tiles at 160 dp")
        }

        /**
         * Square pictures side by side in a horizontal stack take their height from their own
         * column, like the grid's: each column is (360 − 8) ÷ 2 = 176 dp, so the stack is 176 dp
         * tall.
         */
        test("square pictures in a horizontal stack size from their column") {
          val stack =
            card(
              """{"type":"horizontal-stack","cards":[
          {"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"1:1"},
          {"type":"picture-entity","entity":"camera.nozzle","aspect_ratio":"1:1"}]}""",
            )
          val (phone, tablet) = heightsAt("stacked-square-pictures", stack, 360, 700)
          assertNear((360f - 8f) / 2f, phone, "360 dp")
          assertNear((700f - 8f) / 2f, tablet, "700 dp")
        }

        test("picture entity honours aspect ratio") {
          val wide =
            card("""{"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"16:9"}""")
          val (h360, h700) = heightsAt("picture-16x9", wide, 360, 700)
          assertNear(360f * 9f / 16f, h360, "16:9 at 360 dp")
          assertNear(700f * 9f / 16f, h700, "16:9 at 700 dp")
        }

        test("a percentage aspect ratio is height over width") {
          val half =
            card("""{"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"50%"}""")
          val (h) = heightsAt("picture-50pc", half, 360)
          assertNear(180f, h, "50% at 360 dp")
        }
      }
  })

private val snapshot by lazy {
  HaSnapshot(
    states =
      listOf(
          entity("camera.chamber", "streaming", "friendly_name" to "Chamber"),
          entity("camera.nozzle", "streaming", "friendly_name" to "Nozzle"),
          entity("light.kitchen", "on", "friendly_name" to "Kitchen"),
          entity("light.office", "off", "friendly_name" to "Office"),
          entity("switch.fan", "on", "friendly_name" to "Fan"),
          entity("switch.pump", "off", "friendly_name" to "Pump"),
        )
        .associateBy { it.entityId },
  )
}

private fun entity(id: String, state: String, vararg attrs: Pair<String, String>) =
  EntityState(id, state, JsonObject(attrs.associate { (k, v) -> k to JsonPrimitive(v) }))

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json).jsonObject
  return CardConfig(type = (raw["type"] as JsonPrimitive).content, raw = raw)
}

private val squarePictures =
  card(
    """{"type":"grid","columns":2,"cards":[
        {"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"1:1"},
        {"type":"picture-entity","entity":"camera.nozzle","aspect_ratio":"1:1"}]}""",
  )

private val fourButtons =
  card(
    """{"type":"grid","columns":4,"cards":[
        {"type":"button","entity":"light.kitchen"},{"type":"button","entity":"light.office"},
        {"type":"button","entity":"switch.fan"},{"type":"button","entity":"switch.pump"}]}""",
  )

private val sixTiles =
  card(
    """{"type":"grid","columns":3,"cards":[
        {"type":"tile","entity":"light.kitchen"},{"type":"tile","entity":"light.office"},
        {"type":"tile","entity":"switch.fan"},{"type":"tile","entity":"switch.pump"},
        {"type":"tile","entity":"light.kitchen"},{"type":"tile","entity":"switch.fan"}]}""",
  )

/** The window behind the card: every gap between cells shows it. */
private fun isBackground(c: Color) = (c.red + c.green + c.blue) / 3f > 0.8f

/** [perRow] cells across [widthDp] are each at least [minCellDp] wide. */
private fun assertCellsAtLeast(minCellDp: Int, widthDp: Int, perRow: Int, what: String) {
  val cell = (widthDp - 8f * (perRow - 1)) / perRow
  assertTrue(cell >= minCellDp, "$what: $perRow per row gives $cell dp cells, under $minCellDp")
}

private fun assertNear(expected: Float, actual: Float, what: String) =
  assertTrue(abs(expected - actual) <= 2f, "$what: expected ≈ $expected dp, was $actual dp")

/** Hidden by its own `visibility:`: the office light is off. */
private val whileOfficeIsOn =
  """"visibility":[{"condition":"state","entity":"light.office","state":"on"}]"""

private val threeTiles =
  card(
    """{"type":"grid","columns":2,"cards":[
        {"type":"tile","entity":"light.kitchen"},{"type":"tile","entity":"light.office"},
        {"type":"tile","entity":"switch.fan"}]}""",
  )

private val lonePicture =
  card(
    """{"type":"grid","columns":2,"cards":[
        {"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"1:1"}]}""",
  )

private val threePictures =
  card(
    """{"type":"grid","columns":2,"cards":[
        {"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"1:1"},
        {"type":"picture-entity","entity":"camera.nozzle","aspect_ratio":"1:1"},
        {"type":"picture-entity","entity":"camera.chamber","aspect_ratio":"1:1"}]}""",
  )

/** Four tiles with two conditionals between them whose conditions don't hold. */
private val fourTilesAndHiddenConditionals =
  card(
    """{"type":"grid","columns":2,"cards":[
        {"type":"tile","entity":"light.kitchen"},
        {"type":"conditional","conditions":[{"entity":"light.office","state":"on"}],
         "card":{"type":"entities","entities":["light.office"]}},
        {"type":"tile","entity":"light.office"},{"type":"tile","entity":"switch.fan"},
        {"type":"conditional","conditions":[{"entity":"switch.pump","state":"on"}],
         "card":{"type":"entities","entities":["switch.pump"]}},
        {"type":"tile","entity":"switch.pump"}]}""",
  )
