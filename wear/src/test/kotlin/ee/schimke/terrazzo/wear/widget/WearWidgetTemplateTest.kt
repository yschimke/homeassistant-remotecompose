package ee.schimke.terrazzo.wear.widget

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.glance.wear.core.ContainerInfo
import androidx.glance.wear.core.WearWidgetParams
import androidx.glance.wear.core.WidgetInstanceId
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.edit.validateFor
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.ContainerTint
import ee.schimke.ha.rc.HaRcComposePlayer
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.HaWearGradient
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.wearBackground
import ee.schimke.terrazzo.wear.ui.terrazzoWearColorScheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.robolectric.RuntimeEnvironment

/**
 * One Wear widget template, captured with named container values and the app's profile, made into
 * each widget's document on the watch: the same header Glance Wear writes, playable as a Wear
 * widget, and drawn as Glance Wear's own capture for those params draws.
 */
val WearWidgetTemplateTest by testSuite {
  robolectricTestSuite<WearWidgetTemplateTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearWidgetTemplateTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val registry = defaultRegistry()

        val template = runBlocking {
          WearWidgetTemplate.capture(context) {
            SlotContent(registry, colors, card, snapshot, template = false, HaUberTheme.Classic)
          }
        }

        fun pixels(name: String) =
          compose
            .onNodeWithTag("widget")
            .captureToImage()
            .also { image ->
              val dir = File("build/wear-templates").also { it.mkdirs() }
              dir.resolve("$name.png").outputStream().use {
                image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
              }
            }
            .toPixelMap()
      }
    } asContextForEach
      {
        test(
          "each widget gets glance wears header and a playable document with its container values",
        ) {
          for ((name, params) in containers) {
            val widget =
              assertNotNull(
                runBlocking { WearWidgetTemplate.instantiate(context, template, params) },
                name,
              )
            // CardWidget clips Glance's raw content to the host outline before it is displayed.
            val glance = runBlocking {
              slotDirectDocument(registry, colors, card, snapshot)
                .clippedToHost()
                .captureRawContent(context, params, false)
                .rcDocument
            }
            val document = RcDocumentCodec.decode(widget.rcDocument, RcWireLimits())
            assertEquals(
              RcDocumentCodec.decode(glance, RcWireLimits()).header,
              document.header,
              name,
            )
            assertEquals(emptyList(), document.validateFor(RcTargetProfiles.WEAR_WIDGETS), name)
            assertTrue(
              document.namedVariables.none { it.name.contains("wear.container.") },
              "$name: the container's values are hardcoded",
            )
          }
        }

        test("a container tint is written into the widgets document") {
          val tint = 0xFF5A3A2E.toInt()
          val (_, params) = containers.first()
          val widget =
            assertNotNull(
              runBlocking {
                WearWidgetTemplate.instantiate(context, template, params, false, tint)
              },
            )
          val untinted =
            assertNotNull(runBlocking { WearWidgetTemplate.instantiate(context, template, params) })
          fun holds(bytes: ByteArray, argb: Int): Boolean {
            val word =
              byteArrayOf(
                (argb ushr 24).toByte(),
                (argb ushr 16).toByte(),
                (argb ushr 8).toByte(),
                argb.toByte(),
              )
            return (0..bytes.size - 4).any { i -> (0 until 4).all { bytes[i + it] == word[it] } }
          }
          assertTrue(holds(widget.rcDocument, tint), "the tint fills the container")
          assertTrue(
            !holds(untinted.rcDocument, tint),
            "an untinted widget keeps the default surface",
          )
        }

        test("each widget draws as glance wears own capture for its params") {
          var bytes by mutableStateOf(ByteArray(0))
          var size by mutableStateOf(200f to 60f)
          compose.setContent {
            Box(Modifier.size(size.first.dp, size.second.dp).testTag("widget")) {
              key(bytes) {
                if (bytes.isNotEmpty()) {
                  HaRcComposePlayer(
                    documentBytes = bytes,
                    modifier = Modifier.size(size.first.dp, size.second.dp),
                    onIncomplete = { error("a Wear widget document must play: $it") },
                  )
                }
              }
            }
          }
          for ((name, params) in containers) {
            val glance = runBlocking {
              slotDirectDocument(registry, colors, card, snapshot)
                .clippedToHost()
                .captureRawContent(context, params, false)
                .rcDocument
            }
            val widget = runBlocking { WearWidgetTemplate.instantiate(context, template, params) }!!
            compose.runOnIdle {
              size = params.widthDp to params.heightDp
              bytes = glance
            }
            compose.waitForIdle()
            val expected = pixels("template-$name-glance")
            compose.runOnIdle { bytes = widget.rcDocument }
            compose.waitForIdle()
            val actual = pixels("template-$name-neutral")
            var differing = 0
            for (y in 0 until expected.height) for (x in 0 until expected.width) {
              if (expected[x, y] != actual[x, y]) differing++
            }
            // Text rewritten from CORE_TEXT may antialias a few edge pixels differently.
            val total = expected.width * expected.height
            assertTrue(differing * 100 < total, "$name: $differing of $total pixels differ")
          }
        }

        test("a card styles background fills the container at the hosts corner radius") {
          var bytes by mutableStateOf(ByteArray(0))
          var size by mutableStateOf(200f to 112f)
          compose.setContent {
            Box(Modifier.size(size.first.dp, size.second.dp).testTag("widget")) {
              key(bytes) {
                if (bytes.isNotEmpty()) {
                  HaRcComposePlayer(
                    documentBytes = bytes,
                    modifier = Modifier.size(size.first.dp, size.second.dp),
                    onIncomplete = { error("a Wear widget document must play: $it") },
                  )
                }
              }
            }
          }
          val styles =
            listOf(
              HaUberTheme.Classic,
              HaUberTheme.HomeAssistant,
              HaUberTheme.Expressive,
              HaUberTheme.Console,
            )
          val surfaces = mutableMapOf<String, Int>()
          for (style in styles) {
            val styled = runBlocking {
              WearWidgetTemplate.capture(context, style) {
                SlotContent(registry, colors, card, snapshot, template = false, style)
              }
            }
            val fill = ContainerTint.argbFor(card, snapshot, style)
            for ((name, params) in
              containers.filter { it.first == "large" || it.first == "square" }) {
              val widget =
                assertNotNull(
                  runBlocking {
                    WearWidgetTemplate.instantiate(context, styled, params, false, fill)
                  },
                  "${style.id} $name",
                )
              assertEquals(
                emptyList(),
                RcDocumentCodec.decode(widget.rcDocument, RcWireLimits())
                  .validateFor(RcTargetProfiles.WEAR_WIDGETS),
                "${style.id} $name",
              )
              val glance = runBlocking {
                slotDocument(registry, colors, card, snapshot, cardStyle = style, tint = fill)
                  .clippedToHost()
                  .captureRawContent(context, params, false)
                  .rcDocument
              }
              compose.runOnIdle {
                size = params.widthDp to params.heightDp
                bytes = glance
              }
              compose.waitForIdle()
              val expected = pixels("styled-${style.id}-$name-glance")
              compose.runOnIdle { bytes = widget.rcDocument }
              compose.waitForIdle()
              val actual = pixels("styled-${style.id}-$name-neutral")
              // Glance Wear's brush paints colours and straight gradients only: a style made of
              // nothing else draws the same on both paths, and one with a glow or an edge keeps its
              // base there.
              val background = style.wearBackground()
              if (
                background == null ||
                  (background.edge == null && background.layers.all { it is HaWearGradient })
              ) {
                var differing = 0
                for (y in 0 until expected.height) for (x in 0 until expected.width) {
                  if (expected[x, y] != actual[x, y]) differing++
                }
                val total = expected.width * expected.height
                assertTrue(
                  differing * 100 < total,
                  "${style.id} $name: $differing of $total pixels differ",
                )
              }
              // The container's corner is the host's: outside it, the backdrop shows, not the
              // style.
              val surface = actual[actual.width / 2, 2].toArgb()
              assertTrue(
                actual[0, 0].toArgb() != surface,
                "${style.id} $name: the corner is clipped",
              )
              if (name == "large") surfaces[style.id] = surface
            }
          }
          assertEquals(
            styles.size,
            surfaces.values.toSet().size,
            "each style has its own surface: $surfaces",
          )
        }
      }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private val colors by lazy { wearWidgetColors(terrazzoWearColorScheme(ThemeStyle.entries.first())) }

private val card by lazy {
  CardConfig(
    type = "tile",
    raw =
      buildJsonObject {
        put("type", "tile")
        put("entity", "light.kitchen")
      },
  )
}

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        "light.kitchen" to
          EntityState(
            "light.kitchen",
            "on",
            JsonObject(mapOf("friendly_name" to JsonPrimitive("Kitchen"))),
          ),
      ),
  )
}

private fun params(type: Int, height: Float, horizontal: Float, vertical: Float, corner: Float) =
  WearWidgetParams(
    instanceId = WidgetInstanceId("widgets", 1),
    containerType = type,
    widthDp = 200f,
    heightDp = height,
    horizontalPaddingDp = horizontal,
    verticalPaddingDp = vertical,
    cornerRadiusDp = corner,
  )

private val containers by lazy {
  listOf(
    "small" to params(ContainerInfo.CONTAINER_TYPE_SMALL, 60f, 8f, 8f, 26f),
    "large" to params(ContainerInfo.CONTAINER_TYPE_LARGE, 112f, 8f, 8f, 26f),
    "wide-insets" to params(ContainerInfo.CONTAINER_TYPE_LARGE, 112f, 24f, 8f, 26f),
    "tall-insets" to params(ContainerInfo.CONTAINER_TYPE_LARGE, 112f, 8f, 20f, 26f),
    "square" to params(ContainerInfo.CONTAINER_TYPE_LARGE, 112f, 8f, 8f, 4f),
  )
}
