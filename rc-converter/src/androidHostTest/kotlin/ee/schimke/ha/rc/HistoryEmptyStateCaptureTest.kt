package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Which cards show the history graph's single "No history in …" empty state: the `history-graph`
 * card does; the `sensor` card, which reuses the same layout for one row, keeps its current value.
 * Checked on the encoded document's text.
 */
@Suppress("RestrictedApi")
val HistoryEmptyStateCaptureTest by testSuite {
  robolectricTestSuite<HistoryEmptyStateCaptureTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

@Suppress("RestrictedApi")
internal class HistoryEmptyStateCaptureTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val registry = defaultRegistry()

        fun documentText(card: CardConfig): String = runBlocking {
          val doc =
            captureCardDocument(
              context = org.robolectric.RuntimeEnvironment.getApplication(),
              widthPx = 720,
              heightPx = 400,
              registry = registry,
              card = card,
              snapshot = snapshot,
              forceRefresh = true,
            )
          String(doc.bytes, Charsets.UTF_8)
        }

        /** The text of [card] captured in a fixed launcher / Wear cell [widthDp] × [heightDp]. */
        fun fixedCellText(
          card: CardConfig,
          widthDp: Int,
          heightDp: Int,
          axis: BreakpointAxis = BreakpointAxis.Width,
        ): String = runBlocking {
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val density = context.resources.displayMetrics.density
          val converter = registry.get(card.type)!!
          val captured =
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
              ProvideCardSizeMode(CardSizeMode.Fixed) {
                ProvideFixedCanvasAxis(axis) { converter.Render(card, snapshot) }
              }
            }
          String(captured.bytes, Charsets.UTF_8)
        }
      }
    } asContextForEach
      {
        /**
         * A Wear small slot (184 dp wide after padding, over the identity threshold, too short for
         * a title over a sentence) uses the short "No history", never the full sentence.
         */
        test("a wear slot uses the short empty state") {
          val text = fixedCellText(historyGraph("Temperature"), 184, 44, BreakpointAxis.Height)
          assertTrue("No history" in text, "the Wear slot shows the short empty state")
          assertFalse("No history in the" in text, "the Wear slot never shows the full sentence")
        }

        /**
         * A launcher widget gates on width at runtime, so its document carries both tiers: the
         * narrow identity tier's short "No history", and the wide tier's full empty state, which
         * has room in a launcher cell (the one-line Wear form would leave most of a large widget
         * blank).
         */
        test("a launcher widget keeps the full empty state") {
          val text = fixedCellText(historyGraph("Temperature"), 288, 252)
          assertTrue(
            "No history in the last 24 hours" in text,
            "the wide tier keeps the full sentence",
          )
          assertTrue("No history" in text.replace("No history in the last 24 hours", ""))
        }

        test("a sensor with no history keeps its value") {
          val text =
            documentText(
              CardConfig(
                type = "sensor",
                raw =
                  buildJsonObject {
                    put("type", "sensor")
                    put("entity", "sensor.temp")
                  },
              ),
            )
          assertTrue("21.5" in text, "the sensor's current value is in the document")
          assertFalse("No history" in text, "a sensor card never shows the history empty state")
        }

        test("a history graph with no history shows one empty state") {
          val text =
            documentText(
              CardConfig(
                type = "history-graph",
                raw =
                  buildJsonObject {
                    put("type", "history-graph")
                    put("hours_to_show", 48)
                    putJsonArray("entities") { add("sensor.temp") }
                  },
              ),
            )
          assertTrue("No history in the last 2 days" in text)
        }
      }
  })

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        "sensor.temp" to
          EntityState(
            "sensor.temp",
            "21.5",
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Living room"),
                "unit_of_measurement" to JsonPrimitive("°C"),
                "device_class" to JsonPrimitive("temperature"),
              ),
            ),
          ),
      ),
  )
}

private fun historyGraph(title: String?) =
  CardConfig(
    type = "history-graph",
    raw =
      buildJsonObject {
        put("type", "history-graph")
        title?.let { put("title", it) }
        put("hours_to_show", 24)
        putJsonArray("entities") { add("sensor.temp") }
      },
  )
