package ee.schimke.terrazzo.wear.widget

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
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
import ee.schimke.composeai.rcplayer.edit.validateFor
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.HaRcComposePlayer
import ee.schimke.ha.rc.LauncherDesigns
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.converterFor
import ee.schimke.ha.rc.framedDesignProperties
import ee.schimke.ha.rc.framedDesignTemplate
import ee.schimke.terrazzo.wear.ui.terrazzoWearColorScheme
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.robolectric.RuntimeEnvironment

/**
 * A slot whose card has a design server Wear design (synced by the phone) bakes that design for its
 * container, Small or Large, instead of capturing the card's own; without one, or with one that
 * can't be baked, it draws as before.
 */
val SlotWidgetServerDesignTest by testSuite {
  robolectricTestSuite<SlotWidgetServerDesignTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class SlotWidgetServerDesignTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val registry = defaultRegistry()

        /**
         * A Wear design for [card] standing in for the server's: its template in another card
         * style, so a widget baked from it differs from one baked from the card's own.
         */
        fun serverDesign(params: WearWidgetParams, cardStyle: HaUberTheme): ByteArray {
          val design = CardDesignTemplates.designCard(card, snapshot, registry)
          val converter = requireNotNull(registry.converterFor(design.type))
          val input =
            requireNotNull(
              converter.framedDesignTemplate(
                requireNotNull(converter.framedDesignProperties(design, snapshot)),
              ),
            )
          return runBlocking {
            slotDocument(
                registry,
                colors,
                input.card,
                input.snapshot,
                template = true,
                cardStyle = cardStyle,
              )
              .captureRawContent(RuntimeEnvironment.getApplication(), params, false)
              .rcDocument
          }
        }

        fun capture(
          params: WearWidgetParams,
          cardStyle: HaUberTheme = HaUberTheme.Classic,
          wearDesign: (String) -> ByteArray? = { null },
        ): ByteArray = runBlocking {
          slotWidgetData(
              registry,
              colors,
              style,
              card,
              snapshot,
              cardStyle,
              wearDesign = wearDesign,
            )
            .captureRawContent(RuntimeEnvironment.getApplication(), params, false)
            .rcDocument
        }

        /**
         * [card]'s template exported with `hostFrame: device`: its container frame named, not
         * baked.
         */
        fun hostFramedDesign(params: WearWidgetParams): ByteArray {
          val design = CardDesignTemplates.designCard(card, snapshot, registry)
          val converter = requireNotNull(registry.converterFor(design.type))
          val input =
            requireNotNull(
              converter.framedDesignTemplate(
                requireNotNull(converter.framedDesignProperties(design, snapshot)),
              ),
            )
          return runBlocking {
            HostFramedWearWidgetDocument.capture(RuntimeEnvironment.getApplication(), params) {
              SlotContent(
                registry,
                colors,
                input.card,
                input.snapshot,
                template = true,
                cardStyle = HaUberTheme.Classic,
              )
            }
          }
        }
      }
    } asContextForEach
      {
        test("each container bakes the servers design for it") {
          for ((params, container) in
            listOf(small to DesignKey.WEAR_SMALL, large to DesignKey.WEAR_LARGE)) {
            val design = serverDesign(params, lcd)
            // A Wear design fixture for the design server's tests.
            File("build/wear-designs")
              .apply { mkdirs() }
              .resolve("tile-light-$container.rc")
              .writeBytes(design)
            val asked = mutableListOf<String>()
            val baked =
              capture(params) {
                asked += it
                design.takeIf { _ -> it == container }
              }
            assertEquals(listOf(container), asked)
            val own = capture(params)
            assertFalse(
              baked.contentEquals(own),
              "$container: the server's design, not the card's own",
            )
            // The server's design, baked with the card's values: nothing of the card's own capture.
            val designCard = CardDesignTemplates.designCard(card, snapshot, registry)
            assertContentEquals(
              LauncherDesigns.bakeValues(
                design,
                CardDesignTemplates.playback(designCard, design, registry),
                snapshot,
              ),
              baked,
            )
            assertTrue("Kitchen" in String(baked, Charsets.ISO_8859_1), "the values are baked in")
            assertEquals(
              emptyList(),
              RcDocumentCodec.decode(baked, RcWireLimits())
                .validateFor(RcTargetProfiles.WEAR_WIDGETS),
            )
            val clipped =
              kotlin.test.assertNotNull(
                WearWidgetTemplate.clipFrame(RuntimeEnvironment.getApplication(), baked, params),
                "$container: the exported widget has a clip-capable root",
              )
            assertEquals(
              emptyList(),
              RcDocumentCodec.decode(clipped, RcWireLimits())
                .validateFor(RcTargetProfiles.WEAR_WIDGETS),
            )
          }
        }

        test("only a design that names its frame is a template") {
          assertTrue(WearWidgetTemplate.namesFrame(hostFramedDesign(large)))
          assertFalse(WearWidgetTemplate.namesFrame(serverDesign(large, lcd)))
          assertFalse(WearWidgetTemplate.namesFrame(byteArrayOf(1, 2, 3)))
        }

        test("a design that names its frame takes this widgets container") {
          // One design, captured for the Pixel Watch squircle (as an export is), served to
          // Samsung's round host, against the same design captured for the round host itself.
          val squircleCapture = hostFramedDesign(large)
          val roundCapture = hostFramedDesign(roundLarge)
          val onRound =
            capture(roundLarge) { squircleCapture.takeIf { _ -> it == DesignKey.WEAR_LARGE } }
          val roundOwn =
            capture(roundLarge) { roundCapture.takeIf { _ -> it == DesignKey.WEAR_LARGE } }
          // What it played as before: baked as it is, its squircle frame kept.
          val asCaptured =
            LauncherDesigns.bakeValues(
              squircleCapture,
              CardDesignTemplates.playback(
                CardDesignTemplates.designCard(card, snapshot, registry),
                squircleCapture,
                registry,
              ),
              snapshot,
            )!!
          var shown by mutableStateOf(onRound)
          compose.setContent {
            val frame =
              Modifier.size(
                (roundLarge.widthDp + 2 * roundLarge.horizontalPaddingDp).dp,
                (roundLarge.heightDp + 2 * roundLarge.verticalPaddingDp).dp,
              )
            Box(frame.testTag("widget")) {
              key(shown) {
                HaRcComposePlayer(
                  documentBytes = shown,
                  modifier = frame,
                  onIncomplete = { error("a baked Wear design must play: $it") },
                )
              }
            }
          }
          fun pixels(bytes: ByteArray): PixelMap {
            compose.runOnIdle { shown = bytes }
            compose.waitForIdle()
            return compose.onNodeWithTag("widget").captureToImage().toPixelMap()
          }
          fun differing(a: PixelMap, b: PixelMap): Int {
            var count = 0
            for (y in 0 until a.height) for (x in 0 until a.width) if (a[x, y] != b[x, y]) count++
            return count
          }
          val expected = pixels(roundOwn)
          val total = expected.width * expected.height
          val framed = differing(expected, pixels(onRound))
          // Text adapted from CORE_TEXT may antialias a few edge pixels differently.
          assertTrue(framed * 100 < total, "takes the round host's frame: $framed of $total differ")
          val kept = differing(expected, pixels(asCaptured))
          assertTrue(kept > framed, "the squircle frame as captured differs more: $kept vs $framed")
        }

        test("a design that cannot be baked falls back to the cards own") {
          val own = capture(large)
          assertContentEquals(own, capture(large) { byteArrayOf(1, 2, 3) })
          assertContentEquals(own, capture(large) { null })
        }
      }
  })

private val style by lazy { ThemeStyle.entries.first() }

private val colors = wearWidgetColors(terrazzoWearColorScheme(style))

private fun params(containerType: Int, heightDp: Float) =
  WearWidgetParams(
    instanceId = WidgetInstanceId("widgets", 1),
    containerType = containerType,
    widthDp = 200f,
    heightDp = heightDp,
    verticalPaddingDp = 8f,
    horizontalPaddingDp = 8f,
    cornerRadiusDp = 26f,
  )

private val small by lazy { params(ContainerInfo.CONTAINER_TYPE_SMALL, 60f) }

private val large by lazy { params(ContainerInfo.CONTAINER_TYPE_LARGE, 112f) }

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

private val lcd by lazy { HaUberTheme.byId("lcd") }

/** Samsung's round host's Large container: a stadium, narrower and taller than the squircle. */
private val roundLarge by lazy {
  WearWidgetParams(
    instanceId = WidgetInstanceId("widgets", 1),
    containerType = ContainerInfo.CONTAINER_TYPE_LARGE,
    widthDp = 160f,
    heightDp = 136f,
    verticalPaddingDp = 16f,
    horizontalPaddingDp = 35f,
    cornerRadiusDp = 999f,
  )
}
