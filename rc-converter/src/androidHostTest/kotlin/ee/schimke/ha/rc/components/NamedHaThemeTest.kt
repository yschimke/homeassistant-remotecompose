package ee.schimke.ha.rc.components

import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.ha.rc.androidX
import ee.schimke.ha.rc.captureRemoteDocument
import java.io.ByteArrayInputStream
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * [ProvideNamedHaTheme] carries an HA palette as Remote Material 3's named `WearM3.<role>` colours,
 * which is what lets the preview server re-theme a published sticker. This pins that the names
 * reach the document.
 */
val NamedHaThemeTest by testSuite {
  robolectricTestSuite<NamedHaThemeTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class NamedHaThemeTestContent :
  RobolectricTestSuiteContent({
    test("named theme writes ha roles as named wear M3 colors") {
      val haTheme = HaTheme.Light.asNamedRemote()
      val bytes = runBlocking {
        captureRemoteDocument(RemoteCreationDisplayInfo(100, 100, 160), androidX) {
          RemoteBox(RemoteModifier.fillMaxSize().background(haTheme.cardBackground)) {
            RemoteBox(RemoteModifier.fillMaxSize().background(haTheme.primaryText))
          }
        }
      }
      val document =
        CoreDocument().apply {
          initFromBuffer(RemoteComposeBuffer.fromInputStream(ByteArrayInputStream(bytes)))
        }
      val names = requireNotNull(document.namedColors).filterNotNull()

      for (role in listOf("WearM3.surfaceContainerHigh", "WearM3.onSurface")) {
        assertTrue(names.any { it.endsWith(role) }, "Expected $role in $names")
      }
    }
  })
