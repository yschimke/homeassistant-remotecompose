package ee.schimke.terrazzo.wear.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.EntityValue
import ee.schimke.terrazzo.wearsync.proto.PinnedCardSet
import ee.schimke.terrazzo.wearsync.proto.PinnedSectionSet
import ee.schimke.terrazzo.wearsync.proto.WearSettings
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * No text is cut off at the default font size, on a small and a large round watch: Google Play
 * rejects a Wear app for it. A screen's own text stays inside the round edge as the screen opens,
 * and a card draws its whole value.
 */
val WearCutOffTextTest by testSuite {
  for ((name, size) in listOf("small" to 192, "large" to 227)) {
    robolectricTestSuite<WearCutOffTextTestContent>(
      "$name round watch",
      testConfig =
        TestConfig.robolectric {
          sdk = 35
          qualifiers = "w${size}dp-h${size}dp-small-notlong-round-watch-xhdpi"
        },
    )
  }
}

internal class WearCutOffTextTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        fun show(content: @Composable () -> Unit) {
          compose.setContent {
            MaterialTheme {
              Box(
                Modifier.fillMaxSize()
                  .background(MaterialTheme.colorScheme.background)
                  .testTag("screen"),
              ) {
                content()
              }
            }
          }
          compose.waitForIdle()
        }

        /** Every line of text over the middle 70 % of the screen's height is inside its circle. */
        fun assertTextInsideCircle() {
          val screen = compose.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot
          val radius = screen.width / 2
          var checked = 0
          val cut = mutableListOf<String>()
          compose
            .onAllNodes(
              SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
              useUnmergedTree = true,
            )
            .fetchSemanticsNodes()
            .forEach { node ->
              val layouts = mutableListOf<TextLayoutResult>()
              node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
              val layout = layouts.firstOrNull() ?: return@forEach
              val text = layout.layoutInput.text.text
              for (line in 0 until layout.lineCount) {
                val y =
                  node.positionInRoot.y + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2
                if (y < screen.height * 0.15f || y > screen.height * 0.85f) continue
                checked++
                val ends = listOf(layout.getLineLeft(line), layout.getLineRight(line))
                if (ends.any { hypot(node.positionInRoot.x + it - radius, y - radius) > radius }) {
                  cut += text.substring(layout.getLineStart(line), layout.getLineEnd(line))
                }
                if (layout.isLineEllipsized(line)) cut += "$text (ellipsis)"
              }
            }
          assertTrue(checked > 0, "no text found")
          assertEquals(emptyList(), cut, "lines cut off by the round edge")
        }

        fun screenshot(): Bitmap {
          compose.waitForIdle()
          return compose.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
        }
      }
    } asContextForEach
      {
        test("the first screen with nothing pinned") {
          show {
            WearTopLevelScreen(
              WearSettings(),
              PinnedCardSet(),
              PinnedSectionSet(),
              WearValues(),
              {},
              {},
              {},
              onOpenOnPhone = {},
            )
          }
          assertTextInsideCircle()
        }

        test("the empty dashboards list") {
          show { WearDashboardsScreen(emptyList(), {}, {}) }
          assertTextInsideCircle()
        }

        test("the widgets screen") {
          show { WearWidgetsContent(emptyList(), onOpenOnPhone = {}) }
          assertTextInsideCircle()
        }

        test("settings and the bug report") {
          show { WearSettingsScreen(WearSettings()) }
          assertTextInsideCircle()
          compose.onNode(hasScrollAction()).performScrollToNode(hasText("Report a bug"))
          compose.onNodeWithText("Report a bug").performClick()
          compose.waitForIdle()
          compose.onNodeWithText("PUBLIC issue").assertExists()
          assertTextInsideCircle()
        }

        test("a cards details") {
          show {
            WearCardDetailsScreen(
              card("tile", ENTITY),
              WearValues(),
              loadHistory = { null },
            )
          }
          assertTextInsideCircle()
        }

        for ((type, value) in Readings.all) {
          for (fullScreen in listOf(false, true)) {
            test(
              "a $type card draws all of ${value.state} ${value.unit}, full screen $fullScreen",
            ) {
              val values = WearValues(mapOf(ENTITY to value))
              show {
                ScreenScaffold { padding ->
                  Box(
                    Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                  ) {
                    WearRemoteCard(card(type, ENTITY), values, fullScreen = fullScreen)
                  }
                }
              }
              assertTextInsideCircle()
              val whole = screenshot()
              if (value.unit.isEmpty()) return@test
              // Cut short, both would read the same ("41…").
              compose.runOnIdle {
                values.update(mapOf(ENTITY to value.copy(unit = value.unit.dropLast(1) + "X")))
              }
              assertFalse(whole.sameAs(screenshot()), "the end of the value is not drawn")
            }
          }
        }
      }
  })

private const val ENTITY = "sensor.reading"

/** In an object: the tests are registered inside Robolectric's sandbox, from these. */
private object Readings {
  val all =
    listOf(
      "sensor" to EntityValue("412", "Power", "W", "power"),
      "sensor" to EntityValue("1234", "Power", "W", "power"),
      "sensor" to EntityValue("-12.4", "Outside", "°C", "temperature", displayPrecision = 1),
      "entity" to EntityValue("1013.2", "Pressure", "hPa", "pressure"),
      "tile" to EntityValue("unavailable", "Living room"),
      "entity" to EntityValue("unavailable", "Outside"),
      "tile" to EntityValue("1013.2", "Pressure", "hPa", "pressure"),
      "gauge" to EntityValue("1013.2", "Pressure", "hPa", "pressure"),
    )
}

private fun card(type: String, entity: String = "") =
  CardSummary(
    type = type,
    primaryEntityId = entity,
    rawJson = """{"type":"$type","entity":"$entity"}""",
  )
