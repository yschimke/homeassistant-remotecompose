package ee.schimke.ha.rc

import androidx.compose.runtime.CompositionLocalProvider
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The entities card's Fixed-mode size tiers: every tier is a list of rows, and the rows register
 * the live `<entity>.is_on` booleans a design-template bake fills in. Pixel parity between baked
 * and direct widgets is in `LauncherDesignsTest` and the Wear module's `SlotWidgetDesignTest`.
 */
@Suppress("RestrictedApi")
val EntitiesSizeTiersTest by testSuite {
  robolectricTestSuite<EntitiesSizeTiersTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

@Suppress("RestrictedApi")
internal class EntitiesSizeTiersTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val registry = defaultRegistry()

        /**
         * [card] captured in a fixed [widthDp] × [heightDp] cell. With [captureSize] the gate
         * selects its tier at capture time, as a launcher capture does; without it every tier is
         * recorded.
         */
        fun capture(
          widthDp: Int,
          heightDp: Int,
          axis: BreakpointAxis,
          captureSize: Boolean = false,
        ): ByteArray = runBlocking {
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val density = context.resources.displayMetrics.density
          val converter = registry.get(card.type)!!
          captureSingleRemoteDocument(
              context = context,
              creationDisplayInfo =
                RemoteCreationDisplayInfo(
                  (widthDp * density).toInt(),
                  (heightDp * density).toInt(),
                  context.resources.configuration.densityDpi,
                ),
              profile = androidX,
            ) {
              CompositionLocalProvider(
                LocalWidgetCaptureSizeDp provides
                  (if (captureSize) WidgetCaptureSizeDp(widthDp, heightDp) else null),
              ) {
                ProvideCardSizeMode(CardSizeMode.Fixed) {
                  ProvideFixedCanvasAxis(axis) { converter.Render(card, snapshot) }
                }
              }
            }
            .bytes
        }
      }
    } asContextForEach
      {
        /**
         * A launcher capture records only the tier its size selects, so both the dense list and the
         * expanded rows register the live `<entity>.is_on` booleans a design-template bake fills
         * in.
         */
        test("each launcher tier registers the on off bindings for the bake") {
          val dense = capture(216, 168, BreakpointAxis.Width, captureSize = true)
          assertTrue(names(dense).any { it.endsWith("light.lamp.is_on") }, "dense: ${names(dense)}")
          assertRows(dense, allRows, "the 3x2 widget")

          val expanded = capture(288, 252, BreakpointAxis.Width, captureSize = true)
          assertTrue(
            names(expanded).any { it.endsWith("light.lamp.is_on") },
            "expanded: ${names(expanded)}",
          )
          assertRows(expanded, allRows, "the 4x3 widget")
        }

        /** Recording both launcher tiers (no capture size), every row is still in the document. */
        test("an unsized launcher capture keeps every row") {
          assertRows(
            capture(288, 252, BreakpointAxis.Width),
            allRows,
            "the unsized launcher widget",
          )
        }

        /**
         * A launcher widget too short for every row expanded keeps the dense list, whatever its
         * width.
         */
        test("a short wide launcher keeps the dense list") {
          val bytes = capture(360, 168, BreakpointAxis.Width, captureSize = true)
          assertRows(bytes, allRows, "the 5x2 widget")
          assertTrue(
            names(bytes).any { it.endsWith("light.lamp.is_on") },
            "dense rows: ${names(bytes)}",
          )
        }

        /**
         * Both Wear tiers are lists of rows sharing one set of live `<entity>.is_on` looks, so a
         * baked Wear template shows each entity's real state.
         */
        test("wear tiers are row lists with shared on off bindings") {
          val bytes = capture(184, 96, BreakpointAxis.Height)
          assertTrue(names(bytes).any { it.endsWith("light.lamp.is_on") }, "wear: ${names(bytes)}")
          assertRows(bytes, listOf("Living Room", "Office lamp", "Coffee maker"), "the Wear slot")
          assertTrue(
            "Downstairs" in String(bytes, Charsets.UTF_8),
            "the large Wear slot keeps the title",
          )
        }
      }
  })

private fun entity(id: String, state: String, name: String) =
  EntityState(id, state, JsonObject(mapOf("friendly_name" to JsonPrimitive(name))))

private val snapshot by lazy {
  HaSnapshot(
    states =
      listOf(
          entity("sensor.temp", "21.5", "Living Room"),
          entity("light.lamp", "on", "Office lamp"),
          entity("switch.coffee", "off", "Coffee maker"),
          entity("lock.door", "locked", "Front door"),
        )
        .associateBy { it.entityId },
  )
}

private val card by lazy {
  CardConfig(
    type = "entities",
    raw =
      buildJsonObject {
        put("type", "entities")
        put("title", "Downstairs")
        putJsonArray("entities") {
          add("sensor.temp")
          add("light.lamp")
          add("switch.coffee")
          add("lock.door")
        }
      },
  )
}

private fun names(bytes: ByteArray): List<String> =
  RcDocumentCodec.decode(bytes, RcWireLimits()).namedVariables.map { it.name }

private fun assertRows(bytes: ByteArray, rows: List<String>, where: String) {
  val text = String(bytes, Charsets.UTF_8)
  for (row in rows) assertTrue(row in text, "$where keeps the $row row")
}

private val allRows = listOf("Living Room", "Office lamp", "Coffee maker", "Front door")
