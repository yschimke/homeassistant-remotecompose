@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.view.RemoteComposePlayer
import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxHeight
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.offset
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.width
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rcplayer.edit.RcProfileViolation
import ee.schimke.composeai.rcplayer.edit.flattenGraphicsLayers
import ee.schimke.composeai.rcplayer.edit.validateFor
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHostMetadataAction
import ee.schimke.composeai.rcplayer.protocol.RcHostNamedAction
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaButtonData
import ee.schimke.ha.rc.components.HaSliderSpec
import ee.schimke.ha.rc.components.HaToggleAccent
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.RemoteHaButton
import ee.schimke.ha.rc.components.RemoteHaSlider
import ee.schimke.ha.rc.components.ThemeStyle
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.robolectric.RuntimeEnvironment

/**
 * A card's named design drawn as a launcher widget ([LauncherCardDesigns]): a garage door design in
 * the shape of the one a person published (a 456 × 300 dp card, the door's state on the left and
 * Open / Close `ha-cards/button`s in a right-hand column, each sending a named entity action). It
 * is baked with the card's current state, its taps become numeric actions resolved from the card's
 * own entity, it is scaled whole into the cell at every launcher size class, and it plays in the
 * launcher's operation set. Each render is saved to `build/launcher-card-designs/` for review.
 */
val LauncherCardDesignsTest by testSuite {
  robolectricTestSuite<LauncherCardDesignsTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w411dp-h891dp-xxhdpi"
      },
  )
}

internal class LauncherCardDesignsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val registry = defaultRegistry()

        fun render(
          template: ByteArray,
          widthDp: Int,
          heightDp: Int,
          state: String = "closed",
        ): LauncherCardDesigns.Outcome {
          val snapshot = snapshot(state)
          val designCard = CardDesignTemplates.designCard(card, snapshot, registry)
          return LauncherCardDesigns.render(
            context = context,
            template = template,
            playback = CardDesignTemplates.playback(designCard, template, registry),
            snapshot = snapshot,
            widthDp = widthDp,
            heightDp = heightDp,
            densityDpi = DENSITY_DPI,
            fontScale = 1f,
            layoutWidthDp = 387,
            captureProfile = widgetsProfile,
            target = LauncherCardDesigns.targetFor(systemTheme = false),
          )
        }
      }
    } asContextForEach
      {
        test("draws the design with current values at every size") {
          val template = garageDesign()
          val dir = File("build/launcher-card-designs").also { it.mkdirs() }
          // Small 2×1, Medium 2×2, Large 4×2 and a tall 4×3: the launcher's size classes.
          for ((cells, rows) in listOf(2 to 1, 2 to 2, 4 to 2, 4 to 3)) {
            val w = cells * 72
            val h = rows * 84
            val baked = baked(render(template, w, h, "open"))
            val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
            val texts = document.operations.filterIsInstance<RcTextData>().map { it.text }
            // The first frame is the live state, baked in: no template placeholder.
            assertTrue("Open" in texts, "${cells}x$rows: state text, got $texts")
            // The design fits the cell whole, at its own 456 dp width (wider than the 387 dp the
            // dashboard lays a card out at) and its 300 dp height.
            assertEquals(minOf(w / 456f, h / 300f, 1f), baked.scale, 2e-3f, "${cells}x$rows: scale")
            // Nothing Android 16's launcher can't play: its operations, and no forever-repainting
            // draw-content (what the app's own launcher captures also carry is tolerated).
            assertEquals(
              emptyList(),
              document
                .validateFor(LauncherCardDesigns.targetFor(systemTheme = false))
                .filter {
                  it.kind !in
                    setOf(
                      RcProfileViolation.Kind.HEADER_API_LEVEL,
                      RcProfileViolation.Kind.DYNAMIC_VALUE,
                      RcProfileViolation.Kind.DENSITY_SCALED,
                    )
                }
                .map { it.message },
              "${cells}x$rows: launcher operations",
            )
            val bitmap = play(baked.bytes, w, h)
            // The right-hand column's buttons are drawn: a column of pixels just inside the
            // design's right edge crosses them.
            val px = DENSITY_DPI / 160f * baked.scale
            val x = ((456 - 24) * px).toInt()
            assertTrue(
              x < bitmap.width,
              "${cells}x$rows: design right edge $x beyond ${bitmap.width}",
            )
            assertTrue(
              (0 until bitmap.height).any { y ->
                val c = bitmap.getPixel(x, y)
                android.graphics.Color.red(c) > 200 &&
                  android.graphics.Color.green(c) > 200 &&
                  android.graphics.Color.blue(c) > 200
              },
              "${cells}x$rows: the Open/Close buttons are drawn at x=$x",
            )
            bitmap.compress(
              Bitmap.CompressFormat.PNG,
              100,
              File(dir, "garage-${cells}x$rows.png").outputStream(),
            )
          }
        }

        test("taps become the cards own entity actions") {
          val baked = baked(render(garageDesign(), 144, 168))
          val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
          val texts =
            document.operations.filterIsInstance<RcTextData>().associate { it.id to it.text }
          // No named action is left for the launcher to ignore.
          assertTrue(
            document.operations.filterIsInstance<RcHostNamedAction>().none {
              texts[it.nameTextId]?.startsWith("ha") == true
            },
          )
          val numeric =
            document.operations.filterIsInstance<RcHostMetadataAction>().map { it.actionId }
          assertTrue(numeric.isNotEmpty())
          assertTrue(baked.actions.keys.containsAll(numeric.toSet()))
          // Resolved on the card's real entity from its own config, never the design's slot name.
          val services =
            baked.actions.values.filterIsInstance<HaAction.CallService>().map {
              "${it.domain}.${it.service} ${it.entityId}"
            }
          assertEquals(
            setOf("cover.open_cover $entityId", "cover.close_cover $entityId"),
            services.toSet(),
          )
        }

        test("a design with a drag control is refused") {
          val refused =
            assertIs<LauncherCardDesigns.Outcome.Refused>(
              render(garageDesign(slider = true), 144, 168),
            )
          assertTrue("drag control" in refused.reason, refused.reason)
        }

        test("a design that fills needs no more than the dashboard width") {
          // A padded full-width card with a long label and an end-aligned icon: nothing in it is
          // drawn to a fixed width wider than the dashboard's card, so it is never laid out wider
          // than there.
          val key =
            CardDesignTemplates.selectedDesignKeyFor(
              remoteComposeInnerCard(card)!!,
              snapshot("closed"),
              ThemeStyle.entries.first(),
              false,
            )!!
          val fluid =
            CardDesignTemplates.captureWith(context, key) { _, _, modifier ->
                RemoteColumn(modifier.fillMaxWidth().padding(16.rdp)) {
                  RemoteRow(RemoteModifier.fillMaxWidth()) {
                    RemoteBox(RemoteModifier.weight(1f.rf)) {
                      RemoteText(
                        LiveValues.named("cover.s0", "name", "Garage"),
                        color = Color.White.rc,
                        fontSize = 28.rsp,
                      )
                    }
                    RemoteBox(
                      RemoteModifier.width(24.rdp).height(24.rdp).background(Color.White.rc),
                    ) {}
                  }
                  RemoteText(
                    "The door to the garage at the side of the house, by the bins".rs,
                    color = Color.White.rc,
                    fontSize = 16.rsp,
                  )
                }
              }
              .bytes
          // A cell as wide as a dashboard card draws it as the dashboard does, at its own size.
          assertEquals(1f, baked(render(fluid, 387, 168)).scale, 2e-3f)
          // A narrow one with the height for it lays it out narrower, so it is drawn larger.
          assertEquals(144f / 240f, baked(render(fluid, 144, 168)).scale, 2e-3f)
        }

        test("a rows gaps count towards its width") {
          // 200 dp and 180 dp columns 32 dp apart need 412 dp: wider than the dashboard's 387 dp
          // card.
          val key =
            CardDesignTemplates.selectedDesignKeyFor(
              remoteComposeInnerCard(card)!!,
              snapshot("closed"),
              ThemeStyle.entries.first(),
              false,
            )!!
          val spaced =
            CardDesignTemplates.captureWith(context, key) { _, _, modifier ->
                RemoteRow(
                  modifier.height(300.rdp).background(Color(0xFF263238).rc),
                  horizontalArrangement = RemoteArrangement.spacedBy(32.rdp),
                ) {
                  RemoteBox(
                    RemoteModifier.width(200.rdp).fillMaxHeight().background(Color.White.rc),
                  ) {}
                  RemoteBox(
                    RemoteModifier.width(180.rdp).fillMaxHeight().background(Color.White.rc),
                  ) {}
                }
              }
              .bytes
          val baked = baked(render(spaced, 144, 168))
          assertEquals(144f / 412f, baked.scale, 2e-3f)
        }

        test("an offset column counts towards its width") {
          val dir = File("build/launcher-card-designs").also { it.mkdirs() }
          for (stageFills in listOf(false, true)) {
            val template = offsetGarageDesign(stageFills)
            for ((cells, rows) in listOf(2 to 1, 2 to 2, 4 to 2, 4 to 3)) {
              val w = cells * 72
              val h = rows * 84
              val baked = baked(render(template, w, h))
              assertEquals(
                minOf(w / 456f, h / 300f, 1f),
                baked.scale,
                2e-3f,
                "${cells}x$rows (stage fills: $stageFills): scale",
              )
              val bitmap = play(baked.bytes, w, h)
              bitmap.compress(
                Bitmap.CompressFormat.PNG,
                100,
                File(dir, "garage-offset${if (stageFills) "-fill" else ""}-${cells}x$rows.png")
                  .outputStream(),
              )
              // Both buttons are drawn whole: their right edge (the column's 8 dp padding inside
              // 456 dp) is inside the cell, and a line just inside their left edge, clear of icon
              // and label, crosses two separate runs of their light surface.
              val px = DENSITY_DPI / 160f * baked.scale
              assertTrue(
                (448 * px).toInt() <= bitmap.width,
                "${cells}x$rows: buttons end at ${448 * px} beyond ${bitmap.width}",
              )
              val x = ((368 + 6) * px).toInt()
              var runs = 0
              var inRun = false
              // Only over the card, centred in the cell: the cell's own background around it is
              // light too.
              val top = ((bitmap.height - 300 * px) / 2).toInt().coerceAtLeast(0) + 2
              val bottom = ((bitmap.height + 300 * px) / 2).toInt().coerceAtMost(bitmap.height) - 2
              for (y in top until bottom) {
                val c = bitmap.getPixel(x, y)
                val light =
                  android.graphics.Color.red(c) > 200 &&
                    android.graphics.Color.green(c) > 200 &&
                    android.graphics.Color.blue(c) > 200
                if (light && !inRun) runs++
                inRun = light
              }
              assertEquals(2, runs, "${cells}x$rows: the Open and Close buttons at x=$x")
            }
          }
        }

        test("a centred or end aligned group counts whole") {
          // Columns of 316 dp and 140 dp centred (or pushed to the end) in a full-width row: every
          // edge moves with the width, but together they still need 456 dp.
          for (arrangement in listOf(RemoteArrangement.Center, RemoteArrangement.End)) {
            val design = designOf { modifier ->
              RemoteRow(
                modifier.fillMaxWidth().height(300.rdp).background(Color(0xFF263238).rc),
                horizontalArrangement = arrangement,
              ) {
                RemoteBox(
                  RemoteModifier.width(316.rdp).fillMaxHeight().background(Color.White.rc),
                ) {}
                RemoteBox(
                  RemoteModifier.width(140.rdp).fillMaxHeight().background(Color.Gray.rc),
                ) {}
              }
            }
            assertEquals(144f / 456f, baked(render(design, 144, 168)).scale, 2e-3f, "$arrangement")
          }
        }

        test("a design wider than the smaller probe is still measured") {
          // 700 dp of fixed columns is 2,100 px at this density: well past a phone's card, and past
          // where an earlier probe saturated.
          val design = designOf { modifier ->
            RemoteRow(modifier.height(300.rdp).background(Color(0xFF263238).rc)) {
              RemoteBox(RemoteModifier.width(560.rdp).fillMaxHeight().background(Color.White.rc)) {}
              RemoteBox(RemoteModifier.width(140.rdp).fillMaxHeight().background(Color.Gray.rc)) {}
            }
          }
          assertEquals(288f / 700f, baked(render(design, 288, 252)).scale, 2e-3f)
        }

        test("a design drawn at fixed pixel sizes is refused") {
          // The UI Builder's export: every size in pixels at the builder's density 2.
          val pixels =
            with(LauncherCardDesigns) {
              RcDocumentCodec.decode(garageDesign(), RcWireLimits()).dpSizesAsPixels(2f)
            }
          val refused =
            assertIs<LauncherCardDesigns.Outcome.Refused>(
              render(RcDocumentCodec.encode(pixels), 144, 168),
            )
          assertTrue("fixed pixel sizes" in refused.reason, refused.reason)
        }

        test("a document too large for a widget update is not sent") {
          // The garage design's published export embeds a full-size photo: about 1 MB, which a
          // widget update (RemoteViews across Binder) can't carry.
          assertTrue(
            LauncherCardDesigns.fitsAWidgetUpdate(baked(render(garageDesign(), 144, 168)).bytes),
          )
          assertTrue(!LauncherCardDesigns.fitsAWidgetUpdate(ByteArray(1_017_227)))
        }

        test("a wide design scales to fit rather than crop") {
          // A 456 × 300 dp design (wider than a phone's 387 dp dashboard card), in a 144 × 168
          // cell.
          assertEquals(144f / 456f, LauncherCardDesigns.fitScale(144, 168, 456f, 300f), 1e-4f)
          // Height-bound: a 4×1 cell.
          assertEquals(84f / 300f, LauncherCardDesigns.fitScale(288, 84, 456f, 300f), 1e-4f)
          // Never enlarged.
          assertEquals(1f, LauncherCardDesigns.fitScale(1000, 1000, 456f, 300f))
          // Unmeasured: by width.
          assertEquals(0.5f, LauncherCardDesigns.fitScale(200, 50, 400f, null))
        }

        test("a flexible design is tried narrower where a cell has height to spare") {
          // From the dashboard's width to the narrowest a card is drawn, its own parts permitting.
          assertEquals(
            listOf(387f, 338f, 289f, 240f),
            LauncherCardDesigns.layoutWidths(178, 387f, 120f),
          )
          assertEquals(300f, LauncherCardDesigns.layoutWidths(178, 387f, 300f).last())
          // Never narrower than the cell, and only the one width when its parts couldn't be
          // measured or need more than the dashboard's.
          assertEquals(360f, LauncherCardDesigns.layoutWidths(360, 387f, 120f).last())
          assertEquals(listOf(387f), LauncherCardDesigns.layoutWidths(178, 387f, null))
          assertEquals(listOf(456f), LauncherCardDesigns.layoutWidths(178, 387f, 456f))
        }

        test("a cards surface fills a tall cell and a cell taller than the launcher said") {
          val key =
            CardDesignTemplates.selectedDesignKeyFor(
              remoteComposeInnerCard(card)!!,
              snapshot("closed"),
              ThemeStyle.entries.first(),
              false,
            )!!
          val template =
            CardDesignTemplates.captureWith(context, key) { _, _, modifier ->
                RemoteBox(
                  modifier.fillMaxWidth().background(Color(0xFF263238).rc).padding(12.rdp),
                ) {
                  RemoteText(
                    LiveValues.named("cover.s0", "name", "Garage"),
                    color = Color.White.rc,
                    fontSize = 28.rsp,
                  )
                }
              }
              .bytes
          val baked = baked(render(template, 144, 252))
          assertEquals(144f / 240f, baked.scale, 2e-3f)
          for (height in listOf(252, 300)) {
            val bitmap = play(baked.bytes, 144, height)
            val rows = (0 until bitmap.height).map { bitmap.getPixel(bitmap.width - 2, it) }
            assertEquals(setOf(0xFF263238.toInt()), rows.toSet(), "bare rows in a $height dp cell")
            // Its text is in the middle, not at the top.
            val lit =
              (0 until bitmap.height).filter { y ->
                (0 until bitmap.width).any {
                  android.graphics.Color.red(bitmap.getPixel(it, y)) > 200
                }
              }
            assertEquals(bitmap.height / 2f, (lit.first() + lit.last()) / 2f, bitmap.height * 0.04f)
          }
        }

        test("flatten graphics layers bakes closed open half open and night layers") {
          fun docWithLayer(
            rotationX: Float = 0f,
            alpha: Float = 1f,
            childHeightType: Int = 1, // FILL
          ): ee.schimke.composeai.rcplayer.protocol.RcDocument {
            val base = RcDocumentCodec.decode(garageDesign(), RcWireLimits())
            val boxOp = ee.schimke.composeai.rcplayer.protocol.RcBoxLayout(0, 0, 0, 0)
            val contentOp = ee.schimke.composeai.rcplayer.protocol.RcLayoutContent(-1)
            val endOp =
              ee.schimke.composeai.rcplayer.protocol.RcNoArg(
                ee.schimke.composeai.rcplayer.protocol.RcOpcodes.CONTAINER_END,
              )
            val layer =
              ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier(
                listOf(
                  ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerAttribute.FloatValue(
                    ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier.ROTATION_X,
                    ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(rotationX),
                  ),
                  ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerAttribute.FloatValue(
                    ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier.ALPHA,
                    ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(alpha),
                  ),
                  ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerAttribute.FloatValue(
                    ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
                      .TRANSFORM_ORIGIN_Y,
                    ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(0f),
                  ),
                ),
              )
            val bg =
              ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier(
                flags = 0,
                colorId = 0,
                reserved1 = 0,
                reserved2 = 0,
                red = ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(0f),
                green = ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(0f),
                blue = ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(0f),
                alpha = ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(1f),
                shapeType = 0,
              )
            val parentHeight =
              ee.schimke.composeai.rcplayer.protocol.RcHeightModifier(
                0,
                ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(200f),
              )
            val childHeight =
              ee.schimke.composeai.rcplayer.protocol.RcHeightModifier(
                childHeightType,
                ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(200f),
              )
            return base.copy(
              operations =
                listOf(
                  boxOp,
                  parentHeight,
                  contentOp,
                  boxOp,
                  childHeight,
                  layer,
                  bg,
                  contentOp,
                  endOp,
                  endOp,
                  endOp,
                  endOp,
                ),
            )
          }

          with(LauncherCardDesigns) {
            // Closed (0°): layer stripped, child kept intact.
            val closed = docWithLayer(rotationX = 0f, alpha = 1f).flattenGraphicsLayers()
            assertTrue(
              closed.operations.none {
                it is ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
              },
            )
            assertEquals(
              1,
              closed.operations.count {
                it is ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier
              },
            )

            // Open (86°): child subtree dropped completely.
            val open = docWithLayer(rotationX = 86f, alpha = 1f).flattenGraphicsLayers()
            assertTrue(
              open.operations.none {
                it is ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
              },
            )
            assertEquals(
              0,
              open.operations.count {
                it is ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier
              },
            )

            // Half-open (60°): layer stripped, FILL height replaced by parentHeight * cos(60°) =
            // 100px.
            val half = docWithLayer(rotationX = 60f, alpha = 1f).flattenGraphicsLayers()
            assertTrue(
              half.operations.none {
                it is ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
              },
            )
            val heights =
              half.operations.filterIsInstance<
                ee.schimke.composeai.rcplayer.protocol.RcHeightModifier,
              >()
            assertEquals(2, heights.size)
            assertEquals(100f, heights[1].value.value, 0.5f)

            // Translucent night overlay (alpha = 0.5): layer stripped, background alpha scaled to
            // 0.5.
            val night = docWithLayer(rotationX = 0f, alpha = 0.5f).flattenGraphicsLayers()
            assertTrue(
              night.operations.none {
                it is ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
              },
            )
            val nightBg =
              night.operations
                .filterIsInstance<ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier>()
                .single()
            assertEquals(0.5f, nightBg.alpha.value, 1e-3f)

            // Translucent layer wrapping text (e.g. unavailable card): retained so text stays
            // faded.
            val nightWithTextOps =
              docWithLayer(rotationX = 0f, alpha = 0.5f).operations.toMutableList().apply {
                val insertAt =
                  indexOfLast { it is ee.schimke.composeai.rcplayer.protocol.RcLayoutContent } + 1
                add(
                  insertAt,
                  ee.schimke.composeai.rcplayer.protocol.RcTextLayout(
                    componentId = 4,
                    animationId = 0,
                    textId = 1,
                    color = 0xFFFFFFFF.toInt(),
                    fontSize = ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(14f),
                    fontStyle = 0,
                    fontWeight = ee.schimke.composeai.rcplayer.protocol.RcFloatWord.literal(400f),
                    fontFamilyId = -1,
                    textAlignAndFlags = 0,
                    overflow = 0,
                    maxLines = 1,
                  ),
                )
                add(
                  insertAt + 1,
                  ee.schimke.composeai.rcplayer.protocol.RcNoArg(
                    ee.schimke.composeai.rcplayer.protocol.RcOpcodes.CONTAINER_END,
                  ),
                )
              }
            val retained =
              docWithLayer(rotationX = 0f, alpha = 0.5f)
                .copy(operations = nightWithTextOps)
                .flattenGraphicsLayers()
            assertTrue(
              retained.operations.any {
                it is ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
              },
            )
          }
        }
      }
  })

private const val DENSITY_DPI = 480

private val context
  get() = RuntimeEnvironment.getApplication()

private val entityId = "cover.garage_door_garage_door_2"

private val card by lazy {
  CardConfig(
    "custom:remote-compose-card",
    Json.parseToJsonElement(
        """{"type":"custom:remote-compose-card","design_id":"user:garage-door-yschimke-2",
            |"card":{"type":"tile","entity":"$entityId","features":[{"type":"cover-open-close"}],
            |"features_position":"inline","icon":"mdi:garage","name":"Garage Door",
            |"tap_action":{"action":"more-info"}},"grid_options":{"columns":"full"}}"""
          .trimMargin(),
      )
      .jsonObject,
  )
}

private fun snapshot(state: String) =
  HaSnapshot(
    states =
      mapOf(
        entityId to
          EntityState(
            entityId,
            state,
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Garage Door"),
                "device_class" to JsonPrimitive("garage"),
                "supported_features" to JsonPrimitive(3),
              ),
            ),
          ),
      ),
  )

/** The design, captured as the design server captures a person's design for the dashboard. */
private fun garageDesign(slider: Boolean = false): ByteArray {
  // The key the app finds a named design under: the card's own, else its one entity's tile.
  val key =
    CardDesignTemplates.selectedDesignKeyFor(
      remoteComposeInnerCard(card)!!,
      snapshot("closed"),
      ThemeStyle.entries.first(),
      false,
    )!!
  return CardDesignTemplates.captureWith(context, key) { _, _, modifier ->
      RemoteRow(modifier.width(456.rdp).height(300.rdp).background(Color(0xFF263238).rc)) {
        // Fixed columns, as a person's design is drawn: nothing gives way when the card is
        // narrower than 456 dp, so a layout at the dashboard's width would cut off the buttons.
        RemoteBox(RemoteModifier.width(316.rdp).fillMaxHeight().padding(24.rdp)) {
          RemoteColumn {
            RemoteText(
              LiveValues.named("cover.s0", "name", "Garage"),
              color = Color.White.rc,
              fontSize = 28.rsp,
            )
            RemoteText(
              LiveValues.state("cover.s0", "Closed"),
              color = Color.White.rc,
              fontSize = 40.rsp,
            )
            if (slider) {
              RemoteHaSlider(
                HaSliderSpec(
                  HaAction.SetValue(
                    domain = "cover",
                    service = "set_cover_position",
                    entityId = "cover.s0",
                    field = "position",
                    min = 0.0,
                    step = 1.0,
                    maxTicks = 100,
                    from = 0,
                    ticks = 0,
                  ),
                  "Position",
                ),
                accent = Color(0xFFFFA000).rc,
              )
            }
          }
        }
        RemoteColumn(RemoteModifier.width(140.rdp).fillMaxHeight().padding(12.rdp)) {
          for ((label, action, icon) in
            listOf(
              Triple("Open", "open_cover", Icons.Filled.KeyboardArrowUp),
              Triple("Close", "close_cover", Icons.Filled.KeyboardArrowDown),
            )) {
            RemoteHaButton(
              HaButtonData(
                entityId = "cover.s0",
                name = label,
                icon = icon,
                accent = HaToggleAccent(Color(0xFFFFA000).rc, Color(0xFF9E9E9E).rc),
                entityAction = action,
              ),
              RemoteModifier.fillMaxWidth().weight(1f.rf).padding(4.rdp),
            )
          }
        }
      }
    }
    .bytes
}

/**
 * The person's published garage design, as the design server compiles it: a 456 × 300 dp stage
 * holding a 360 dp picture, and the Open / Close column placed beside it by an offset (360 dp
 * right, 96 dp wide), not by a row.
 */
private fun offsetGarageDesign(stageFills: Boolean): ByteArray {
  val key =
    CardDesignTemplates.selectedDesignKeyFor(
      remoteComposeInnerCard(card)!!,
      snapshot("closed"),
      ThemeStyle.entries.first(),
      false,
    )!!
  return CardDesignTemplates.captureWith(context, key) { _, _, modifier ->
      RemoteBox(modifier.fillMaxWidth()) {
        // The stage either says it is 456 dp wide or fills the card and is only as wide as the
        // offset column reaches.
        val stage = if (stageFills) RemoteModifier.fillMaxWidth() else RemoteModifier.width(456.rdp)
        RemoteBox(stage.height(300.rdp)) {
          RemoteBox(
            RemoteModifier.width(360.rdp).height(300.rdp).background(Color(0xFF8D4B3A).rc),
          ) {}
          RemoteColumn(
            RemoteModifier.offset(360.rdp, 0.rdp)
              .width(96.rdp)
              .height(300.rdp)
              .background(Color(0xFF3B3346).rc)
              .padding(8.rdp),
            verticalArrangement = RemoteArrangement.SpaceEvenly,
          ) {
            for ((label, action) in listOf("Open" to "open_cover", "Close" to "close_cover")) {
              RemoteHaButton(
                HaButtonData(
                  entityId = "cover.s0",
                  name = label,
                  icon = Icons.Filled.KeyboardArrowUp,
                  accent = HaToggleAccent(Color(0xFFFFA000).rc, Color(0xFF9E9E9E).rc),
                  entityAction = action,
                ),
                RemoteModifier.width(80.rdp).height(120.rdp),
              )
            }
          }
        }
      }
    }
    .bytes
}

private fun designOf(content: @androidx.compose.runtime.Composable (RemoteModifier) -> Unit) =
  CardDesignTemplates.captureWith(
      context,
      CardDesignTemplates.selectedDesignKeyFor(
        remoteComposeInnerCard(card)!!,
        snapshot("closed"),
        ThemeStyle.entries.first(),
        false,
      )!!,
    ) { _, _, modifier ->
      content(modifier)
    }
    .bytes

private fun baked(outcome: LauncherCardDesigns.Outcome): LauncherCardDesigns.Outcome.Baked =
  when (outcome) {
    is LauncherCardDesigns.Outcome.Baked -> outcome
    is LauncherCardDesigns.Outcome.Refused -> error("refused: ${outcome.reason}")
  }

private fun play(bytes: ByteArray, widthDp: Int, heightDp: Int): Bitmap {
  val w = widthDp * DENSITY_DPI / 160
  val h = heightDp * DENSITY_DPI / 160
  val player = RemoteComposePlayer(context)
  player.setDocument(RemoteDocument(bytes))
  val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  repeat(2) {
    player.measure(
      View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
    )
    player.layout(0, 0, w, h)
    bitmap.eraseColor(0xFFE0E0E0.toInt())
    player.draw(Canvas(bitmap))
  }
  return bitmap
}
