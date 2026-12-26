package ee.schimke.terrazzo.wear.sync

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.terrazzo.wear.ui.wearCardLook
import ee.schimke.terrazzo.wearsync.proto.WearSettings
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

val WearAppearanceSyncTest by testSuite {
  robolectricTestSuite<WearAppearanceSyncTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearAppearanceSyncTestContent :
  RobolectricTestSuiteContent({
    test("current settings changes offline restart and reconnect use phone appearance") {
      val first =
        WearSettings(themeStyle = "TerrazzoMushroom", cardStyle = "lcd", updatedAtMs = 100)
      receive(first)
      assertEquals(first, WearOfflineStore(context).readSettings())
      // A new store models a cold process, with no phone connected and no event to wait for.
      assertEquals(
        ThemeStyle.TerrazzoMushroom,
        WearOfflineStore(context).readSettings().wearCardLook().palette,
      )
      assertEquals("lcd", WearOfflineStore(context).readSettings().wearCardLook().style)
      val changed = first.copy(themeStyle = "TerrazzoKiosk", cardStyle = "braun", updatedAtMs = 300)
      receive(changed)
      // A replaced phone / old cached item must not roll back the latest mobile settings.
      receive(first.copy(updatedAtMs = 200))
      assertEquals(changed, WearOfflineStore(context).readSettings())
      assertEquals("braun", WearOfflineStore(context).readSettings().wearCardLook().style)
      val reconnected = changed.copy(cardStyle = "console", updatedAtMs = 400)
      receive(reconnected)
      assertEquals(reconnected, WearOfflineStore(context).readSettings())
      assertTrue(redrawsOnChange(listOf(WearSyncPaths.SETTINGS)))
      assertTrue(redrawsOnChange(listOf(WearSyncPaths.designPath("a"))))
    }

    test("old phones and unknown future settings use mobile defaults") {
      val legacy = decodeProto<WearSettings>(encodeProto(WearSettings()))!!
      assertEquals(ThemeStyle.Material3, legacy.wearCardLook().palette)
      assertEquals("classic", legacy.wearCardLook().style)
      assertEquals(ThemeStyle.Material3, WearSettings(themeStyle = "future").wearCardLook().palette)
    }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private fun receive(settings: WearSettings) {
  WearOfflineStore(context).persistChanged(WearSyncPaths.SETTINGS, encodeProto(settings))
}
