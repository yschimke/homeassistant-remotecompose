package ee.schimke.ha.rc

import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.Operations
import androidx.compose.remote.core.RemoteComposeBuffer
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

val WidgetProfileTest by testSuite {
  robolectricTestSuite<WidgetProfileTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WidgetProfileTestContent :
  RobolectricTestSuiteContent({
    test("widget header is accepted by android16 wire version") {
      for (profile in listOf(widgetsProfile, systemThemedWidgetsProfile)) {
        val bytes = emptyDocument(profile)
        val document =
          CoreDocument().apply {
            initFromBuffer(
              RemoteComposeBuffer.fromInputStream(platformWidgetDocument(bytes).inputStream()),
            )
          }
        assertTrue(document.canBeDisplayed(1, 0, 0L))
      }
    }

    test("launcher profiles exclude experimental flow layout") {
      for (profile in listOf(widgetsProfile, systemThemedWidgetsProfile)) {
        assertFalse(Operations.LAYOUT_FLOW in profile.supportedOperations)
      }
    }

    test("android16 profile excludes color theme") {
      assertFalse(Operations.COLOR_THEME in widgetsProfile.supportedOperations)
    }

    test("system themed profile includes color theme") {
      assertTrue(Operations.COLOR_THEME in systemThemedWidgetsProfile.supportedOperations)
    }

    test("only the android16 document drops to wire version10") {
      // Header layout: the HEADER opcode, then the major and minor version as ints.
      fun minor(bytes: ByteArray) = java.nio.ByteBuffer.wrap(bytes, 5, 4).int
      val android16 = emptyDocument(widgetsProfile)
      assertTrue(minor(platformWidgetDocument(android16)) == 0)
      // An API 37 host reads 1.0 as document level 6, whose table has no ColorTheme (196).
      val themed = emptyDocument(systemThemedWidgetsProfile)
      assertTrue(minor(platformWidgetDocument(themed, android16Wire = false)) == 1)
    }
  })

private fun emptyDocument(profile: CaptureProfile): ByteArray = runBlocking {
  captureRemoteDocument(RemoteCreationDisplayInfo(100, 100, 160), profile) {}
}
