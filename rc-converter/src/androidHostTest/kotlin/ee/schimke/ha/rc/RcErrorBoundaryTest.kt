package ee.schimke.ha.rc

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.shared.RcDisabledDocuments
import ee.schimke.terrazzo.shared.RcErrorBoundary
import ee.schimke.terrazzo.shared.rcDocumentKey
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A player that throws disables its document and shows the atomic-symbol warning in its place,
 * while the rest of the screen keeps drawing.
 */
val RcErrorBoundaryTest by testSuite {
  robolectricTestSuite<RcErrorBoundaryTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class RcErrorBoundaryTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createAndroidComposeRule<ComponentActivity>())

        fun cleanUp() = RcDisabledDocuments.clear()
      }
    } closeWith
      {
        cleanUp()
      } asContextForEach
      {
        test("a player that throws while measuring is disabled") {
          compose.setContent {
            Column {
              RcErrorBoundary(bytes) { Layout({}) { _, _ -> error("measure failed") } }
              BasicText("the rest of the screen")
            }
          }
          compose.waitForIdle()
          assertEquals("IllegalStateException: measure failed", RcDisabledDocuments.reason(key))
          compose.onNodeWithText("Card disabled after an error").assertExists()
          compose
            .onNodeWithContentDescription("Card disabled after an error", substring = true)
            .assertExists()
          compose.onNodeWithText("the rest of the screen").assertExists()
        }

        test("a player that throws while drawing is disabled") {
          compose.setContent {
            RcErrorBoundary(bytes) {
              Box(Modifier.size(20.dp).drawBehind { throw IllegalArgumentException("draw failed") })
            }
          }
          // Robolectric draws only when asked: capturing a frame runs the draw pass that throws.
          compose.onRoot().captureToImage()
          compose.waitForIdle()
          assertEquals("IllegalArgumentException: draw failed", RcDisabledDocuments.reason(key))
          compose.onNodeWithText("Card disabled after an error").assertExists()
        }

        test("a host callback that throws disables the document") {
          val callback = mutableStateOf<(() -> Unit)?>(null)
          compose.setContent {
            RcErrorBoundary(bytes) { fail ->
              callback.value = { runCatching { error("action failed") }.onFailure(fail) }
              Box(Modifier.size(20.dp))
            }
          }
          compose.waitForIdle()
          assertNull(RcDisabledDocuments.reason(key))
          compose.runOnIdle { callback.value!!.invoke() }
          compose.waitForIdle()
          assertNotNull(RcDisabledDocuments.reason(key))
          compose.onNodeWithText("Card disabled after an error").assertExists()
        }

        test("every player of a disabled document shows the warning") {
          RcDisabledDocuments.disable(key, IllegalStateException("earlier"))
          compose.setContent {
            Column {
              RcErrorBoundary(bytes) { BasicText("playing") }
              RcErrorBoundary(byteArrayOf(9)) { BasicText("another document") }
            }
          }
          compose.onNodeWithText("playing").assertDoesNotExist()
          compose.onNodeWithText("another document").assertExists()
        }

        test("a cancellation handed to the boundary is rethrown not swallowed") {
          var fail: ((Throwable) -> Unit)? = null
          compose.setContent {
            RcErrorBoundary(bytes) {
              fail = it
              Box(Modifier.size(20.dp))
            }
          }
          compose.waitForIdle()
          assertFailsWith<CancellationException> { fail!!(CancellationException("stopped")) }
          assertNull(RcDisabledDocuments.reason(key))
        }

        test("documents sharing a length and content hash have different keys") {
          val a = byteArrayOf(0, 31)
          val b = byteArrayOf(1, 0)
          assertEquals(a.contentHashCode(), b.contentHashCode())
          assertNotEquals(rcDocumentKey(a), rcDocumentKey(b))
        }

        test("the document composing is in flight only while it composes") {
          var seen: String? = null
          compose.setContent { RcErrorBoundary(bytes) { seen = RcDisabledDocuments.inFlight() } }
          compose.waitForIdle()
          assertEquals(key, seen)
          assertNull(RcDisabledDocuments.inFlight())
        }
      }
  })

private val bytes = byteArrayOf(1, 2, 3)

private val key = rcDocumentKey(bytes)
