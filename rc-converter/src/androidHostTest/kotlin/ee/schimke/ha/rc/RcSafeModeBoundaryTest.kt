package ee.schimke.ha.rc

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcVersion
import ee.schimke.terrazzo.shared.RcDisabledDocuments
import ee.schimke.terrazzo.shared.RcErrorBoundary
import ee.schimke.terrazzo.shared.RcSafeMode
import ee.schimke.terrazzo.shared.rcDocumentKey
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** In safe mode a document plays only after it has passed the player's runtime off-screen. */
val RcSafeModeBoundaryTest by testSuite {
  robolectricTestSuite<RcSafeModeBoundaryTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class RcSafeModeBoundaryTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
          val compose = rule(createAndroidComposeRule<ComponentActivity>())

          fun safeMode() = run { RcSafeMode.active = true }

          fun cleanUp() {
            RcSafeMode.clear()
            RcDisabledDocuments.clear()
          }
        }
        .apply { safeMode() }
    } closeWith
      {
        cleanUp()
      } asContextForEach
      {
        test("a document that passes plays once checked") {
          compose.setContent { RcErrorBoundary(good) { BasicText("playing") } }
          compose.waitUntil(5_000) { RcSafeMode.passed(rcDocumentKey(good)) }
          compose.onNodeWithText("playing").assertExists()
        }

        test("a document that fails the check is disabled without playing") {
          val bad = byteArrayOf(1, 2, 3)
          var played = false
          compose.setContent {
            RcErrorBoundary(bad) {
              played = true
              BasicText("playing")
            }
          }
          compose.waitUntil(5_000) { RcDisabledDocuments.reason(rcDocumentKey(bad)) != null }
          assertNotNull(RcDisabledDocuments.reason(rcDocumentKey(bad)))
          compose.onNodeWithText("Card disabled after an error").assertExists()
          assertTrue(!played, "a document that fails the check never plays")
        }

        test("outside safe mode a document plays at once") {
          RcSafeMode.active = false
          compose.setContent { RcErrorBoundary(good) { BasicText("playing") } }
          compose.onNodeWithText("playing").assertExists()
        }
      }
  })

private val good by lazy {
  RcDocumentCodec.encode(
    RcDocument(
      RcHeader(RcVersion(1, 0, 0)),
      listOf(RcNamedVariable(42, RcNamedVariable.STRING_TYPE, "USER:light.s0.state")),
    ),
  )
}
