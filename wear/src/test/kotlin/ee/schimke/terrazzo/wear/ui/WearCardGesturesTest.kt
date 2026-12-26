package ee.schimke.terrazzo.wear.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import kotlin.test.assertEquals

/**
 * A card's open gestures ([wearCardGestures]) around a button of its own, as the player draws one:
 * a Compose `clickable`, which consumes the press.
 */
val WearCardGesturesTest by testSuite {
  robolectricTestSuite<WearCardGesturesTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w240dp-h240dp-mdpi"
      },
  )
}

internal class WearCardGesturesTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        var clicks = 0

        var longPresses = 0

        var unhandled = 0

        fun setCard() {
          compose.setContent {
            Box(
              Modifier.size(200.dp, 100.dp)
                .testTag("card")
                .wearCardGestures(
                  onLongPress = { longPresses++ },
                  onUnhandledTap = { unhandled++ },
                ),
            ) {
              Box(
                Modifier.align(Alignment.CenterStart).size(60.dp).testTag("button").clickable {
                  clicks++
                },
              )
            }
          }
        }
      }
    } asContextForEach
      {
        test("a tap on the cards button runs it and nothing else") {
          setCard()
          compose.onNodeWithTag("button").performClick()
          compose.waitForIdle()
          assertEquals(listOf(1, 0, 0), listOf(clicks, longPresses, unhandled))
        }

        test("a tap outside the button is unhandled") {
          setCard()
          // The right end of the card: no button there.
          compose.onNodeWithTag("card").performTouchInput { click(Offset(right - 10f, centerY)) }
          compose.waitForIdle()
          assertEquals(listOf(0, 0, 1), listOf(clicks, longPresses, unhandled))
        }

        test("a long press on the button opens the card without clicking it") {
          setCard()
          compose.onNodeWithTag("button").performTouchInput { longClick() }
          compose.waitForIdle()
          assertEquals(listOf(0, 1, 0), listOf(clicks, longPresses, unhandled))
        }

        test("a long press outside the button opens the card") {
          setCard()
          compose.onNodeWithTag("card").performTouchInput {
            longClick(Offset(right - 10f, centerY))
          }
          compose.waitForIdle()
          assertEquals(listOf(0, 1, 0), listOf(clicks, longPresses, unhandled))
        }

        test("a scaled frame takes taps where it draws them") {
          compose.setContent {
            Box(Modifier.testTag("frame").scaledFrame(100.dp, 50.dp, 2f)) {
              // The right half of the unscaled frame: drawn from x = 100 dp to 200 dp once scaled.
              Box(Modifier.align(Alignment.CenterEnd).size(50.dp).clickable { clicks++ })
            }
          }
          // A tap on the scaled frame's right half, beyond the unscaled frame's 100 dp width.
          compose.onNodeWithTag("frame").performTouchInput { click(Offset(right - 20f, centerY)) }
          compose.waitForIdle()
          assertEquals(1, clicks)
          // The left half, under no button.
          compose.onNodeWithTag("frame").performTouchInput { click(Offset(left + 20f, centerY)) }
          compose.waitForIdle()
          assertEquals(1, clicks)
        }
      }
  })
