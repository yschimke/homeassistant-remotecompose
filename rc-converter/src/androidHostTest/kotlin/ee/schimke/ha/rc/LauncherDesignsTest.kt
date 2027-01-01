package ee.schimke.ha.rc

import android.graphics.Bitmap
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.Operation
import androidx.compose.remote.core.RemoteComposeBuffer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rcplayer.edit.bitmapUrls
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcBitmapFontData
import ee.schimke.composeai.rcplayer.protocol.RcCoreText
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcDrawBitmapFontTextRun
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.runtime.RcRasterizedText
import ee.schimke.composeai.rcplayer.runtime.RcTextRasterizer
import ee.schimke.ha.design.CachedFontFace
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.WidgetActionRegistry
import ee.schimke.ha.rc.components.WidgetOpenApp
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Launcher widgets from card designs: a launcher can't receive bindings, so the template is baked
 * with the card's values (`rc-player-edit`). The baked widget must hold no slot bindings, tap the
 * card's real entity, and draw what a direct widget capture draws.
 */
val LauncherDesignsTest by testSuite {
  robolectricTestSuite<LauncherDesignsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class LauncherDesignsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        fun direct(card: CardConfig, filter: LauncherFontFilter?) =
          captureLauncherWidgetDocument(
            org.robolectric.RuntimeEnvironment.getApplication(),
            card,
            snapshotOf(entity("sensor.time", "12:30")),
            registry,
            WIDTH_DP * density / 160,
            HEIGHT_DP * density / 160,
            density,
            widgetsProfile,
            dark = false,
            look = LauncherLook(HaUberTheme.RuggedDigital),
            fontFilter = filter,
          ) {
            null
          }

        /**
         * Each glyph a filled box its text's size: enough to check what the filter does with them.
         */
        val boxGlyphs = RcTextRasterizer { text ->
          val width = (text.fontSize * 0.6f * text.text.length).toInt().coerceAtLeast(1)
          val height = (text.fontSize * 1.2f).toInt().coerceAtLeast(1)
          val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
          bitmap.eraseColor(text.color)
          val png = java.io.ByteArrayOutputStream()
          bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)
          RcRasterizedText(png.toByteArray(), width, height, text.fontSize)
        }

        val compose = rule(createComposeRule())

        // Match the player's device density: capturing at 420dpi then playing at Robolectric's
        // default 160dpi clips text and icons even when the baked/direct pixels match.
        val density =
          org.robolectric.RuntimeEnvironment.getApplication().resources.configuration.densityDpi

        fun bake(
          card: CardConfig,
          snapshot: HaSnapshot,
          widthDp: Int = WIDTH_DP,
          heightDp: Int = HEIGHT_DP,
          look: LauncherLook = LauncherLook(),
        ): LauncherDesigns.Baked {
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          return assertNotNull(
            LauncherDesigns.render(
              context,
              card,
              snapshot,
              widthDp,
              heightDp,
              density,
              dark = false,
              systemTheme = false,
              registry = registry,
              look = look,
            ),
          )
        }

        /**
         * A direct Fixed-mode widget capture of [card], as the provider's fallback path builds it.
         */
        fun directWidget(card: CardConfig, snapshot: HaSnapshot, widthDp: Int, heightDp: Int) =
          runBlocking {
            captureSingleRemoteDocument(
                context = org.robolectric.RuntimeEnvironment.getApplication(),
                creationDisplayInfo =
                  RemoteCreationDisplayInfo(
                    widthDp * density / 160,
                    heightDp * density / 160,
                    density,
                  ),
                profile = widgetsProfile,
              ) {
                LauncherWidgetContent(
                  registry,
                  widgetsProfile,
                  dark = false,
                  WidgetActionRegistry(snapshot.states.mapValues { (_, e) -> formatState(e) }),
                  card,
                  snapshot,
                  captureSizeDp = WidgetCaptureSizeDp(widthDp, heightDp),
                )
              }
              .bytes
          }

        fun renderRegression(
          name: String,
          baked: LauncherDesigns.Baked,
          width: Int,
          height: Int,
        ): androidx.compose.ui.graphics.PixelMap {
          compose.setContent {
            Box(Modifier.size(width.dp, height.dp).testTag("widget")) {
              HaRcComposePlayer(
                documentBytes = baked.bytes,
                modifier = Modifier.size(width.dp, height.dp),
                onIncomplete = { error("regression document must render: $it") },
              )
            }
          }
          compose.waitForIdle()
          return capture(name)
        }

        /**
         * With [played], both documents play in a player of the widget's size, as a launcher plays
         * a widget, rather than the wrap-height card preview: a card that fills its widget (the
         * expanded entities rows share its height) draws nothing in a wrap-height player.
         */
        fun assertWidgetParity(
          name: String,
          card: CardConfig,
          snapshot: HaSnapshot,
          widthDp: Int = WIDTH_DP,
          heightDp: Int = HEIGHT_DP,
          played: Boolean = false,
        ) {
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val baked = bake(card, snapshot, widthDp, heightDp)
          val widthPx = widthDp * density / 160
          val heightPx = heightDp * density / 160
          val captured = runBlocking {
            captureSingleRemoteDocument(
                context = context,
                creationDisplayInfo = RemoteCreationDisplayInfo(widthPx, heightPx, density),
                profile = widgetsProfile,
              ) {
                LauncherWidgetContent(
                  registry,
                  widgetsProfile,
                  dark = false,
                  // As the provider builds it: the tap metadata's state seed is the live state.
                  WidgetActionRegistry(
                    snapshot.states.mapValues { (_, e) -> formatState(e, snapshot) },
                  ),
                  card,
                  snapshot,
                  captureSizeDp = WidgetCaptureSizeDp(widthDp, heightDp),
                )
              }
              .bytes
          }
          // The provider writes a direct capture the way its launcher plays it too.
          val direct =
            LauncherCardDesigns.playableBy(
              context,
              LauncherCardDesigns.targetFor(systemTheme = false),
              captured,
              widthPx,
              heightPx,
              density,
              context.captureFontScale,
            )

          var bytes by mutableStateOf(direct)
          compose.setContent {
            Box(Modifier.size(widthDp.dp, heightDp.dp).testTag("widget")) {
              if (played) {
                androidx.compose.runtime.key(bytes) {
                  HaRcComposePlayer(
                    documentBytes = bytes,
                    modifier = Modifier.size(widthDp.dp, heightDp.dp),
                    onIncomplete = { error("the widget plays in the Compose player: $it") },
                  )
                }
                return@Box
              }
              CachedCardPreview(
                cacheKey = "widget-$name",
                profile = widgetsProfile,
                template =
                  CardTemplatePlayback(
                    bytes,
                    { _, _ ->
                      CardSnapshotBindings(emptyMap(), emptyMap(), emptyMap(), emptyMap())
                    },
                    HaAction.None,
                  ),
              ) {}
            }
          }
          compose.waitForIdle()
          val directPixels = capture("direct-$name")
          compose.runOnIdle { bytes = baked.bytes }
          compose.waitForIdle()
          val bakedPixels = capture("baked-$name")

          var differing = 0
          for (y in 0 until directPixels.height) for (x in 0 until directPixels.width) {
            if (directPixels[x, y] != bakedPixels[x, y]) differing++
          }
          assertEquals(0, differing, "$name: pixels differing between a direct and a baked widget")
        }

        fun capture(name: String) =
          compose
            .onNodeWithTag("widget")
            .captureToImage()
            .also { image ->
              val dir = File("build/launcher-designs").also { it.mkdirs() }
              dir.resolve("$name.png").outputStream().use {
                image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
              }
            }
            .toPixelMap()
      }
    } asContextForEach
      {
        test("android15 platform does not support layout widget documents") {
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val document =
            bake(card("tile", "light.kitchen"), snapshotOf(entity("light.kitchen", "on")))
          val views =
            RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(document.bytes)).build())
          // Android 15 has DrawInstructions but only its original canvas operations, without
          // layout widgets or the V7 header. The phone host must require Android 16 for widgets.
          assertFailsWith<RuntimeException> { views.apply(context, FrameLayout(context)) }
        }

        test("baked widget keeps android16 compatible header") {
          val baked = bake(card("tile", "light.kitchen"), snapshotOf(entity("light.kitchen", "on")))
          val document =
            CoreDocument().apply {
              initFromBuffer(
                RemoteComposeBuffer.fromInputStream(
                  platformWidgetDocument(baked.bytes).inputStream(),
                ),
              )
            }
          assertTrue(document.canBeDisplayed(1, 0, 0L))
        }

        /**
         * A template filtered before it's baked still takes the card's values: Rugged Digital's
         * heading template names G-SPOT, and the card's own title, baked in afterwards, is drawn
         * from its glyphs.
         */
        test("a filtered template still bakes its values") {
          val heading =
            CardConfig(
              type = "heading",
              raw =
                buildJsonObject {
                  put("type", "heading")
                  put("heading", "Kitchen")
                },
            )
          var named = 0
          val baked =
            assertNotNull(
              LauncherDesigns.render(
                org.robolectric.RuntimeEnvironment.getApplication(),
                heading,
                snapshotOf(),
                WIDTH_DP,
                HEIGHT_DP,
                density,
                dark = false,
                systemTheme = false,
                registry = registry,
                look = LauncherLook(HaUberTheme.RuggedDigital),
                fontFilter = { bytes, _ ->
                  // What may go to a remote server: the template, never the card's own contents.
                  assertFalse("Kitchen" in String(bytes, Charsets.ISO_8859_1), "the card's title")
                  val document = RcDocumentCodec.decode(bytes, RcWireLimits())
                  named = cardFontTexts(document)
                  RcDocumentCodec.encode(
                    WidgetBitmapFonts.apply(document, WidgetHost.Launcher, boxGlyphs).document,
                  )
                },
              ),
            )
          assertTrue(named > 0, "the template keeps G-SPOT for the filter")
          val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
          val runs = document.operations.filterIsInstance<RcDrawBitmapFontTextRun>()
          val texts =
            document.operations.filterIsInstance<RcTextData>().associate { it.id to it.text }
          assertTrue(
            runs.any { texts[it.textId] == "Kitchen" },
            "the baked title, drawn from glyphs",
          )
          assertEquals(0, cardFontTexts(document), "no text left in a card font")
          assertReadsOnAndroid16(baked.bytes)
        }

        /**
         * The filter sees the template's placeholder, not the card's title: a title with a
         * character its glyphs lack (`é` against the default set) bakes the plain template rather
         * than lose a letter.
         */
        test("a value the filtered glyphs cant show bakes the plain template") {
          val entree =
            CardConfig(
              type = "heading",
              raw =
                buildJsonObject {
                  put("type", "heading")
                  put("heading", "Entrée")
                },
            )
          var filtered = 0
          val baked =
            assertNotNull(
              LauncherDesigns.render(
                org.robolectric.RuntimeEnvironment.getApplication(),
                entree,
                snapshotOf(),
                WIDTH_DP,
                HEIGHT_DP,
                density,
                dark = false,
                systemTheme = false,
                registry = registry,
                look = LauncherLook(HaUberTheme.RuggedDigital),
                fontFilter = { bytes, _ ->
                  filtered++
                  RcDocumentCodec.encode(
                    WidgetBitmapFonts.apply(
                        RcDocumentCodec.decode(bytes, RcWireLimits()),
                        WidgetHost.Launcher,
                        boxGlyphs,
                      )
                      .document,
                  )
                },
              ),
            )
          assertEquals(1, filtered, "the filter ran")
          val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
          assertTrue(document.operations.none { it is RcDrawBitmapFontTextRun }, "no glyphs drawn")
          assertTrue(
            document.operations.filterIsInstance<RcTextData>().any { it.text == "Entrée" },
            "the whole title, as text",
          )
          assertEquals(0, cardFontTexts(document), "in the theme's own face")
        }

        /** A filter that may send its input to a server never sees a card captured directly. */
        test("a filter that may send its input never sees a direct capture") {
          var asked = 0
          val captured =
            direct(headingCard) { bytes, _ ->
              asked++
              bytes
            }
          assertEquals(0, asked)
          assertEquals(0, cardFontTexts(RcDocumentCodec.decode(captured.bytes, RcWireLimits())))
        }

        /**
         * On the device, a card captured directly keeps its card fonts, drawn from glyphs the
         * phone's own rasterizer draws: Rugged Digital's G-SPOT heading, and its LCD clock's
         * Digital-7, whose digits stand taller than their line and are drawn whole.
         */
        test("on the device a direct capture is drawn from its own glyphs") {
          val fonts = File("../card-fonts")
          HaFontLibrary.install(
            listOf(
              CachedFontFace("digital7", 400, true, "d7", File(fonts, "digital7.ttf").readBytes()),
              CachedFontFace("gspot", 400, false, "gs", File(fonts, "russo-one.ttf").readBytes()),
            ),
          )
          val onDevice =
            OnDeviceWidgetFonts.launcherFilter(org.robolectric.RuntimeEnvironment.getApplication())
          val out = System.getenv("LAUNCHER_FONTS_OUT")?.let(::File)?.apply { mkdirs() }
          for ((name, card) in
            listOf("heading" to headingCard, "clock" to card("clock", "sensor.time"))) {
            val plain = direct(card, null)
            val drawn = direct(card, onDevice)
            out?.let {
              File(it, "$name-plain.rc").writeBytes(plain.bytes)
              File(it, "$name-device.rc").writeBytes(drawn.bytes)
            }
            val document = RcDocumentCodec.decode(drawn.bytes, RcWireLimits())
            assertTrue(
              document.operations.any { it is RcDrawBitmapFontTextRun },
              "$name: drawn from glyphs",
            )
            assertEquals(0, cardFontTexts(document), "$name: no text left in a card font")
            val font = document.operations.filterIsInstance<RcBitmapFontData>().first()
            assertEquals(
              1,
              font.glyphs.map { it.marginTop + it.bitmapHeight + it.marginBottom }.distinct().size,
              "$name: one line for every glyph",
            )
            assertReadsOnAndroid16(drawn.bytes)
          }
        }

        test("adaptive widget defines text resources before platform layout") {
          val baked = bake(card("tile", "light.kitchen"), snapshotOf(entity("light.kitchen", "on")))
          val operations = arrayListOf<Operation>()
          RemoteComposeBuffer.fromInputStream(platformWidgetDocument(baked.bytes).inputStream())
            .inflateFromBuffer(operations)
          val firstLayout = operations.indexOfFirst {
            it.javaClass.simpleName == "RootLayoutComponent"
          }
          assertTrue(firstLayout > 0)
          val textOperations =
            operations.withIndex().filter {
              it.value.javaClass.simpleName in setOf("TextData", "TextFromFloat", "TextMerge")
            }
          assertTrue(textOperations.isNotEmpty())
          assertTrue(
            operations.drop(firstLayout).any {
              it is androidx.compose.remote.core.operations.FloatExpression
            },
            "Canvas expressions must stay local rather than evaluate unmeasured inactive dimensions",
          )
          assertTrue(
            textOperations.all { it.index < firstLayout },
            "Android 16 must load text expressions before inflating adaptive layouts",
          )
        }

        test("resize selects the full layout rather than only stretching the icon") {
          // A configured `icon:` is evocative, so the 1×1 chip drops the name
          // (card-information-hierarchy.md); aOneCellTileKeepsTheNameUnderAGenericIcon has the
          // bulb.
          val card =
            CardConfig(
              "tile",
              buildJsonObject {
                put("type", "tile")
                put("entity", "light.kitchen")
                put("icon", "mdi:ceiling-light")
              },
            )
          val snapshot = snapshotOf(entity("light.kitchen", "on"))
          fun textLayouts(width: Int, height: Int): Int {
            val document = bake(card, snapshot, width, height)
            val operations = arrayListOf<Operation>()
            RemoteComposeBuffer.fromInputStream(
                platformWidgetDocument(document.bytes).inputStream(),
              )
              .inflateFromBuffer(operations)
            return operations.count {
              it is androidx.compose.remote.core.operations.layout.managers.TextLayout
            }
          }
          assertEquals(1, textLayouts(72, 84), "Compact shows the state beneath the icon")
          assertEquals(
            2,
            textLayouts(144, 168),
            "Wide widgets show both the editable name and state",
          )
        }

        /**
         * A bulb is the same on every light: a 1×1 tile keeps the name under it, then the state.
         */
        test("a one cell tile keeps the name under a generic icon") {
          val document =
            bake(card("tile", "light.kitchen"), snapshotOf(entity("light.kitchen", "on")), 72, 84)
          val operations = arrayListOf<Operation>()
          RemoteComposeBuffer.fromInputStream(platformWidgetDocument(document.bytes).inputStream())
            .inflateFromBuffer(operations)
          assertEquals(
            2,
            operations.count {
              it is androidx.compose.remote.core.operations.layout.managers.TextLayout
            },
            "the name and the state beneath the icon",
          )
        }

        /**
         * Two launcher columns (`2×2`) are too narrow for the ARM buttons side by side, tall enough
         * for them stacked: the widget keeps them rather than the Wide chip a `2×1` shows.
         */
        test("a two column alarm panel stacks its arm buttons") {
          val snapshot =
            snapshotOf(entity("alarm_control_panel.house", "disarmed", "friendly_name" to "House"))
          fun texts(widthDp: Int, heightDp: Int): Int {
            val document =
              bake(card("alarm-panel", "alarm_control_panel.house"), snapshot, widthDp, heightDp)
            val operations = arrayListOf<Operation>()
            RemoteComposeBuffer.fromInputStream(
                platformWidgetDocument(document.bytes).inputStream(),
              )
              .inflateFromBuffer(operations)
            return operations.count {
              it is androidx.compose.remote.core.operations.layout.managers.TextLayout
            }
          }
          val chip = texts(130, 100)
          assertEquals(
            chip + 2,
            texts(130, 220),
            "the 2×2 adds ARM AWAY and ARM HOME to the chip's text",
          )
        }

        test("one cell lists bake the first entity and resize reveals more") {
          val snapshot = snapshotOf(entity("light.kitchen", "on"), entity("sensor.hall", "23.5"))
          for (type in listOf("entities", "glance")) {
            val card =
              CardConfig(
                type,
                kotlinx.serialization.json.Json.parseToJsonElement(
                  """{"type":"$type","entities":[{"entity":"light.kitchen","name":"Kitchen"},"sensor.hall"]}""",
                ) as JsonObject,
              )
            val compact = bake(card, snapshot, 72, 84)
            val roomy = bake(card, snapshot, 288, 252)
            fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8)
            assertTrue("On" in text(compact.bytes), "$type must show the first entity state at 1x1")
            assertFalse(
              "23.5" in text(compact.bytes),
              "$type must not cram the second row into 1x1",
            )
            assertTrue("23.5" in text(roomy.bytes), "$type resize must reveal the other entities")
            assertTrue(
              RcDocumentCodec.decode(compact.bytes, RcWireLimits()).namedVariables.isEmpty(),
            )
            assertTrue(
              compact.actions.values.any { it != HaAction.None },
              "$type keeps the first entity action",
            )
            val off =
              bake(
                card,
                snapshotOf(entity("light.kitchen", "off"), entity("sensor.hall", "23.5")),
                72,
                84,
              )
            assertFalse(compact.bytes.contentEquals(off.bytes), "$type state must refresh at 1x1")
          }
        }

        test("one cell tile matches direct capture with the live off tint") {
          assertWidgetParity(
            "one-cell-tile-off",
            card("tile", "light.kitchen"),
            snapshotOf(entity("light.kitchen", "off")),
            widthDp = 72,
            heightDp = 84,
            played = true,
          )
        }

        test("two cell tile matches direct capture after resizing") {
          assertWidgetParity(
            "two-cell-tile-off",
            card("tile", "light.kitchen"),
            snapshotOf(entity("light.kitchen", "off", "friendly_name" to "Kitchen")),
            widthDp = 144,
            heightDp = 84,
            played = true,
          )
        }

        test("one cell entities matches direct capture with the live off tint") {
          assertWidgetParity(
            "one-cell-entities-off",
            CardConfig(
              "entities",
              kotlinx.serialization.json.Json.parseToJsonElement(
                """{"type":"entities","entities":["light.kitchen","sensor.hall"]}""",
              ) as JsonObject,
            ),
            snapshotOf(entity("light.kitchen", "off"), entity("sensor.hall", "23.5")),
            widthDp = 72,
            heightDp = 84,
            played = true,
          )
        }

        test("a look is part of the key and round trips") {
          val card = card("tile", "light.kitchen")
          val snapshot = snapshotOf(entity("light.kitchen", "on"))
          fun key(look: LauncherLook) =
            LauncherDesigns.keyFor(
              card,
              snapshot,
              WIDTH_DP,
              HEIGHT_DP,
              false,
              true,
              registry,
              look,
            )!!
          // The classic system look keeps the key widgets always had.
          assertEquals("widget:system:light", key(LauncherLook()).theme)
          val looks =
            listOf(
              LauncherLook(HaUberTheme.Lcd),
              LauncherLook(HaUberTheme.Lcd, ThemeStyle.TerrazzoHome),
              LauncherLook(HaUberTheme.Ikea),
              LauncherLook(HaUberTheme.Ikea, ThemeStyle.TerrazzoHome),
              LauncherLook(HaUberTheme.Classic, ThemeStyle.entries.last()),
            )
          for (look in looks) {
            val theme = key(look).theme
            assertEquals(look, LauncherLook.parse(theme.split(':').drop(3)), theme)
          }
          assertEquals(looks.size, looks.map { key(it) }.distinct().size)
        }

        test("a styled widget bakes and differs from classic") {
          val card = card("tile", "light.kitchen")
          val snapshot = snapshotOf(entity("light.kitchen", "on"))
          val classic = bake(card, snapshot)
          for (look in
            listOf(
              LauncherLook(HaUberTheme.Lcd),
              LauncherLook(HaUberTheme.Lcd, ThemeStyle.TerrazzoHome),
              LauncherLook(HaUberTheme.Ikea),
              LauncherLook(HaUberTheme.Ikea, ThemeStyle.TerrazzoHome),
            )) {
            val styled = bake(card, snapshot, look = look)
            assertFalse(classic.bytes.contentEquals(styled.bytes), "$look draws differently")
          }
        }

        test("ikea remote bakes readings and explicit power actions") {
          val light = card("light", "light.reading")
          val snapshot = snapshotOf(entity("light.reading", "on", "brightness" to "128"))
          for ((width, height) in listOf(180 to 80, 360 to 290)) {
            val baked = bake(light, snapshot, width, height, LauncherLook(HaUberTheme.Ikea))
            val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
            assertTrue(
              document.namedVariables.none { "light.s0" in it.name },
              "widget values are baked",
            )
            assertTrue(baked.actions.isNotEmpty())
            if (width >= 260) {
              val services = baked.actions.values.filterIsInstance<HaAction.CallService>()
              assertTrue(services.all { it.entityId == "light.reading" })
              assertTrue(services.any { it.service == "turn_off" })
              assertTrue(services.any { it.service == "turn_on" && it.serviceData.isEmpty() })
              assertEquals(
                setOf("103", "153"),
                services
                  .filter { it.serviceData.isNotEmpty() }
                  .map { it.serviceData["brightness"].toString() }
                  .toSet(),
              )
            }
          }
        }

        test("console controls bake at compact sizes and keep their actions") {
          val snapshot = snapshotOf(entity("switch.fan", "on", "friendly_name" to "Fan"))
          for (type in listOf("tile", "button")) for ((width, height) in
            listOf(96 to 64, 180 to 48)) {
            val baked =
              bake(
                card(type, "switch.fan"),
                snapshot,
                width,
                height,
                LauncherLook(HaUberTheme.Console),
              )
            val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
            assertTrue(
              document.namedVariables.none { "switch.s0" in it.name },
              "$type at $width × $height has its state baked",
            )
            val cardActions = baked.actions.values - WidgetOpenApp
            assertTrue(cardActions.isNotEmpty(), "$type retains its action")
            cardActions.forEach { assertEquals(defaultTapActionFor("switch.fan"), it) }
          }
        }

        test("console thermostat bakes readings and real stepper actions") {
          val card = card("thermostat", "climate.studio")
          val snapshot =
            snapshotOf(
              entity(
                "climate.studio",
                "heat",
                "current_temperature" to "19",
                "temperature" to "22",
                "friendly_name" to "Studio",
              ),
            )
          for ((width, height) in listOf(180 to 80, 360 to 290)) {
            val baked = bake(card, snapshot, width, height, LauncherLook(HaUberTheme.Console))
            val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
            assertTrue(
              document.namedVariables.none { "climate.s0" in it.name },
              "all climate readings are baked",
            )
            if (width >= 260) {
              val steps = baked.actions.values.filterIsInstance<HaAction.CallService>()
              assertEquals(2, steps.size)
              steps.forEach {
                assertEquals("climate.studio", it.entityId)
                assertEquals("set_temperature", it.service)
              }
              assertEquals(
                setOf("21.5", "22.5"),
                steps.map { it.serviceData["temperature"].toString() }.toSet(),
              )
            }
          }
        }

        test("launcher glance bakes every entity") {
          val entities = (1..5).map { entity("sensor.room_$it", "${it * 10 + 1}") }
          val card =
            CardConfig(
              "glance",
              kotlinx.serialization.json.Json.parseToJsonElement(
                """{"type":"glance","entities":[${entities.joinToString { "\"${it.entityId}\"" }}]}""",
              ) as JsonObject,
            )
          val baked = bake(card, snapshotOf(*entities.toTypedArray()), 288, 336)
          val bytes = String(baked.bytes, Charsets.ISO_8859_1)
          entities.forEach {
            assertTrue(it.state in bytes, "${it.entityId} must remain in the baked document")
          }
        }

        test("baked widget holds values not bindings") {
          val card = card("tile", "light.kitchen")
          val snapshot = snapshotOf(entity("light.kitchen", "on", "friendly_name" to "Kitchen"))
          val baked = bake(card, snapshot)
          val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
          val slotNames = document.namedVariables.map { it.name }.filter { "light.s0" in it }
          assertEquals(emptyList(), slotNames, "every slot binding is baked")
          assertTrue("Kitchen" in String(baked.bytes, Charsets.ISO_8859_1), "the name is baked in")
          // The tile's tap reaches the real light, never the template's slot.
          // Beside the card's taps, the widget surface opens the app.
          assertTrue(WidgetOpenApp in baked.actions.values, "the widget opens the app")
          val cardActions = baked.actions.values - WidgetOpenApp
          assertTrue(cardActions.isNotEmpty())
          for (action in cardActions) {
            assertEquals(defaultTapActionFor("light.kitchen"), action)
          }
        }

        test("baked widget matches a direct capture") {
          assertWidgetParity(
            "tile",
            card("tile", "sensor.temp"),
            snapshotOf(
              entity(
                "sensor.temp",
                "21.5",
                "friendly_name" to "Living room",
                "device_class" to "temperature",
                "unit_of_measurement" to "°C",
              ),
            ),
          )
        }

        /**
         * A widget of an unavailable entity carries the uber theme's unavailable treatment: its
         * design key gains `unavailable`, so the baked template is captured with the entity
         * unavailable and draws the faded card and its label exactly as a direct capture does.
         */
        test("baked widget of an unavailable entity shows the themes treatment") {
          val card = card("tile", "sensor.temp")
          val snapshot =
            snapshotOf(entity("sensor.temp", "unavailable", "friendly_name" to "Living room"))
          assertEquals(
            "1",
            ee.schimke.ha.design.DesignProperties.parse(
                assertNotNull(
                  registry.converterFor("tile")?.framedDesignProperties(card, snapshot)?.shape,
                ),
              )[UNAVAILABLE_DESIGN_PROPERTY],
            "the design key marks the entity unavailable",
          )
          assertWidgetParity("tile-unavailable", card, snapshot, played = true)
          assertTrue(
            compose.onAllNodesWithText("Unavailable").fetchSemanticsNodes().isNotEmpty(),
            "the baked widget shows the label",
          )
        }

        /**
         * Widgets never receive bindings, so they carry no availability look: no
         * `<id>.is_available` (which a button's or entity's two size tiers would otherwise both
         * register, colliding as state-layout siblings), and no availability colour selects, which
         * the bake leaves as colour expressions that Android 16's platform widget player doesn't
         * draw reliably.
         */
        test("widgets carry no availability binding") {
          val sensors = (1..5).map { "sensor.room_$it" }
          val snapshot =
            snapshotOf(
              *sensors
                .map { entity(it, if (it == sensors.last()) "unavailable" else "12") }
                .toTypedArray(),
              entity("switch.boiler", "unavailable", "friendly_name" to "Boiler"),
            )
          val list = sensors.joinToString { "\"$it\"" }
          val cards =
            listOf(
              card("button", sensors.last()),
              card("entity", sensors.last()),
              card("tile", sensors.last()),
              card("entity", "switch.boiler"),
              CardConfig(
                "glance",
                kotlinx.serialization.json.Json.parseToJsonElement(
                  """{"type":"glance","entities":[$list]}""",
                ) as JsonObject,
              ),
              CardConfig(
                "entities",
                kotlinx.serialization.json.Json.parseToJsonElement(
                  """{"type":"entities","entities":[$list]}""",
                ) as JsonObject,
              ),
            )
          for (card in cards) {
            // Both tiers of the size ladders: icon-only and full.
            for ((w, h) in listOf(80 to 60, 288 to 252)) {
              val names =
                RcDocumentCodec.decode(directWidget(card, snapshot, w, h), RcWireLimits())
                  .namedVariables
                  .map { it.name }
              assertTrue(
                names.none { it.endsWith(".is_available") },
                "${card.type} ${w}x$h widget registers no availability: $names",
              )
            }
          }
          // A glance of read-only sensors has no state colour to select: its widget is all
          // constants.
          val glance = bake(cards[4], snapshot, 288, 336)
          val operations = arrayListOf<Operation>()
          RemoteComposeBuffer.fromInputStream(platformWidgetDocument(glance.bytes).inputStream())
            .inflateFromBuffer(operations)
          assertEquals(
            emptyList(),
            operations
              .filterIsInstance<androidx.compose.remote.core.operations.ColorExpression>()
              .map { it.toString() },
          )
        }

        test("baked gauge widget matches a direct capture") {
          assertWidgetParity(
            "gauge",
            CardConfig(
              type = "gauge",
              raw =
                buildJsonObject {
                  put("type", "gauge")
                  put("entity", "sensor.cpu")
                  put(
                    "severity",
                    buildJsonObject {
                      put("green", 0)
                      put("yellow", 50)
                      put("red", 80)
                    },
                  )
                },
            ),
            snapshotOf(
              entity("sensor.cpu", "86", "friendly_name" to "CPU", "unit_of_measurement" to "%"),
            ),
          )
        }

        test("alarm widget with a typed pin resolves to the real panel") {
          val card =
            CardConfig(
              type = "alarm-panel",
              raw =
                buildJsonObject {
                  put("type", "alarm-panel")
                  put("entity", "alarm_control_panel.home")
                  put("code_length", 4)
                },
            )
          val snapshot =
            snapshotOf(entity("alarm_control_panel.home", "armed_away", "friendly_name" to "Home"))
          val baked = bake(card, snapshot, widthDp = 360, heightDp = 400)
          val pins = baked.actions.values.filterIsInstance<HaAction.AlarmPin>()
          assertTrue(pins.isNotEmpty(), "the widget accumulates the PIN in-document")
          assertTrue(pins.all { it == HaAction.AlarmPin("alarm_control_panel.home", "") })
          assertTrue(
            baked.actions.values.none { "alarm_control_panel.s0" in it.toString() },
            "no action names the template's slot",
          )
        }

        test("baked picture widget embeds the entitys own image") {
          val url = "/api/camera_proxy/camera.driveway?token=abc"
          val card = card("picture-entity", "camera.driveway")
          val snapshot =
            snapshotOf(
              entity(
                "camera.driveway",
                "idle",
                "friendly_name" to "Driveway",
                "entity_picture" to url,
              ),
            )
          val png =
            Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).let { bitmap ->
              android.graphics.Canvas(bitmap).drawColor(android.graphics.Color.YELLOW)
              java.io
                .ByteArrayOutputStream()
                .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                .toByteArray()
            }
          val fetched = mutableListOf<String>()
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val baked =
            assertNotNull(
              LauncherDesigns.render(
                context,
                card,
                snapshot,
                WIDTH_DP,
                HEIGHT_DP,
                density,
                dark = false,
                systemTheme = false,
                registry = registry,
                fetchImage = {
                  fetched += it
                  if (it == url) png else null
                },
              ),
            )
          // Only the card's own picture was fetched, and the widget no longer names any URL.
          assertEquals(listOf(url), fetched)
          val document = RcDocumentCodec.decode(baked.bytes, RcWireLimits())
          assertEquals(emptyList(), document.bitmapUrls)
          // Without the picture there is nothing to embed: the direct capture is kept.
          assertEquals(
            null,
            LauncherDesigns.render(
              context,
              card,
              snapshot,
              WIDTH_DP,
              HEIGHT_DP,
              density,
              dark = false,
              systemTheme = false,
              registry = registry,
              fetchImage = { null },
            ),
          )
        }

        /**
         * An entities widget roomy enough for its expanded rows, with a light and a switch that are
         * on: the baked template must draw them on (accent and switch), as the direct capture does,
         * not in the off state of the template's placeholder entities.
         */
        test("baked expanded entities widget shows the live on off state") {
          assertWidgetParity(
            "entities-expanded",
            CardConfig(
              "entities",
              kotlinx.serialization.json.Json.parseToJsonElement(
                """{"type":"entities","title":"Living Room","entities":
            ["sensor.temp","light.lamp","switch.coffee","binary_sensor.door"]}""",
              ) as JsonObject,
            ),
            snapshotOf(
              entity("sensor.temp", "21.5", "friendly_name" to "Living Room"),
              entity("light.lamp", "on", "friendly_name" to "Office lamp"),
              entity("switch.coffee", "on", "friendly_name" to "Coffee maker"),
              entity(
                "binary_sensor.door",
                "on",
                "friendly_name" to "Front door",
                "device_class" to "door",
              ),
            ),
            widthDp = 288,
            heightDp = 252,
            played = true,
          )
        }

        test("short wide climate widgets hold their reading and steppers or no steppers") {
          val cases =
            listOf(
              Triple(
                "thermostat",
                "climate.studio",
                entity(
                  "climate.studio",
                  "heat",
                  "current_temperature" to "19",
                  "temperature" to "22",
                  "friendly_name" to "Studio",
                ),
              ),
              Triple(
                "humidifier",
                "humidifier.bedroom",
                entity(
                  "humidifier.bedroom",
                  "on",
                  "current_humidity" to "45",
                  "humidity" to "55",
                  "friendly_name" to "Bedroom",
                ),
              ),
              Triple(
                "light",
                "light.kitchen",
                entity("light.kitchen", "on", "brightness" to "128", "friendly_name" to "Kitchen"),
              ),
            )
          val (type, id, state) = cases.first()
          renderRegression(
            "short-wide-climate",
            bakeRegression(card(type, id), snapshotOf(state), 304, 80),
            304,
            80,
          )
          for ((kind, entityId, entityState) in cases) {
            for (family in listOf(HaUberTheme.Classic, HaUberTheme.Console, HaUberTheme.Ikea)) {
              val snapshot = snapshotOf(entityState)
              val config = card(kind, entityId)
              val look = LauncherLook(family)
              val short = bake(config, snapshot, 304, 80, look)
              // The row has room for both steppers beside the reading (the render above). A family
              // with its own body for that dial shows its row without them; none is captured
              // off-screen.
              val ownBody =
                (family == HaUberTheme.Console && kind == "thermostat") ||
                  (family == HaUberTheme.Ikea && kind == "light")
              assertEquals(
                if (ownBody) 0 else 2,
                short.actions.values.count { it is HaAction.CallService },
                "$kind/${family.id}: a short widget's steppers",
              )
              assertTrue(
                bake(config, snapshot, 304, 57, look).actions.values.none {
                  it is HaAction.CallService
                },
                "$kind/${family.id}: a widget too short for a dial has no steppers",
              )
              val full = bake(config, snapshot, 304, 320, look)
              assertTrue(
                full.actions.values.filterIsInstance<HaAction.CallService>().size >= 2,
                "$kind/${family.id}: a tall widget retains controls",
              )
            }
          }
        }

        test("media widget shows a continuous seek track for its position") {
          val snapshot =
            snapshotOf(
              entity(
                "media_player.office",
                "paused",
                "friendly_name" to "Office speaker",
                "media_title" to "The Anthem",
                "media_artist" to "Good Charlotte",
                "media_position" to "100",
                "media_duration" to "200",
              ),
            )
          val baked =
            bakeRegression(card("media-control", "media_player.office"), snapshot, 320, 180)
          val pixels = renderRegression("media-seek-track", baked, 320, 180)
          var longest = 0
          for (y in 0 until pixels.height) {
            var run = 0
            for (x in 0 until pixels.width) {
              if (pixels[x, y] == androidx.compose.ui.graphics.Color(0xFF673AB7)) {
                run++
                longest = maxOf(longest, run)
              } else run = 0
            }
          }
          assertTrue(
            longest > 60 * pixels.width / 320,
            "a half-full seek track must draw a continuous accent run, got $longest px",
          )
          assertEquals(
            3,
            baked.actions.values.filterIsInstance<HaAction.CallService>().size,
            "transport actions remain present",
          )
        }
      }
  })

private val headingCard by lazy {
  CardConfig(
    type = "heading",
    raw =
      buildJsonObject {
        put("type", "heading")
        put("heading", "Kitchen")
      },
  )
}

private fun assertReadsOnAndroid16(bytes: ByteArray) {
  val platform =
    CoreDocument().apply {
      initFromBuffer(
        RemoteComposeBuffer.fromInputStream(platformWidgetDocument(bytes).inputStream()),
      )
    }
  assertTrue(platform.canBeDisplayed(1, 0, 0L))
}

/**
 * How many of [document]'s texts (`CoreText` or the launcher's `TextLayout`) are in a card font.
 */
private fun cardFontTexts(document: ee.schimke.composeai.rcplayer.protocol.RcDocument): Int {
  val strings = document.operations.filterIsInstance<RcTextData>().associate { it.id to it.text }
  val core =
    document.operations.filterIsInstance<RcCoreText>().count { text ->
      val family =
        text.properties.firstOrNull { it.id == 8 }
          as? ee.schimke.composeai.rcplayer.protocol.RcTextStyleProperty.IntValue
      strings[family?.value] in WidgetBitmapFonts.FAMILIES
    }
  val layouts =
    document.operations
      .filterIsInstance<ee.schimke.composeai.rcplayer.protocol.RcTextLayout>()
      .count { strings[it.fontFamilyId] in WidgetBitmapFonts.FAMILIES }
  return core + layouts
}

private val registry by lazy { CardDesignTemplates.defaultTemplateRegistry }

private const val WIDTH_DP = 180

private const val HEIGHT_DP = 80

private fun card(type: String, entity: String) =
  CardConfig(
    type = type,
    raw =
      buildJsonObject {
        put("type", type)
        put("entity", entity)
      },
  )

private fun snapshotOf(vararg states: EntityState) =
  HaSnapshot(states = states.associateBy { it.entityId })

private fun entity(id: String, state: String, vararg attrs: Pair<String, String>) =
  EntityState(id, state, JsonObject(attrs.associate { (k, v) -> k to JsonPrimitive(v) }))

// Match these pixel assertions to the mdpi Compose host, rather than the 420dpi documents
// used by the separate platform-encoding and action-parity tests above.
private fun bakeRegression(card: CardConfig, snapshot: HaSnapshot, width: Int, height: Int) =
  assertNotNull(
    LauncherDesigns.render(
      org.robolectric.RuntimeEnvironment.getApplication(),
      card,
      snapshot,
      width,
      height,
      160,
      dark = false,
      systemTheme = false,
      registry = registry,
    ),
  )
