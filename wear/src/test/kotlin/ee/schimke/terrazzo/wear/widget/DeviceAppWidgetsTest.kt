package ee.schimke.terrazzo.wear.widget

import android.content.pm.PackageManager
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.wear.sync.WearOfflineStore
import ee.schimke.terrazzo.wear.sync.persistChanged
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.WearDeviceApp
import ee.schimke.terrazzo.wearsync.proto.WearDeviceApps
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.robolectric.RuntimeEnvironment

/** The device apps' widgets follow what the phone says is turned on. */
val DeviceAppWidgetsTest by testSuite {
  robolectricTestSuite<DeviceAppWidgetsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class DeviceAppWidgetsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val app = RuntimeEnvironment.getApplication()

        init {
          File(app.filesDir, "terrazzo/wear").deleteRecursively()
        }

        val store = WearOfflineStore(app)

        /** The device apps' widgets the watch's widget list offers. */
        fun listed(): Set<String> {
          val on =
            app.packageManager
              .getPackageInfo(app.packageName, PackageManager.GET_SERVICES)
              .services
              .orEmpty()
              .map { it.name }
          return DEVICE_APP_WIDGETS.filter { it.service.name in on }.map { it.id }.toSet()
        }

        fun send(atMs: Long, vararg ids: String) {
          val apps = WearDeviceApps(ids.map { WearDeviceApp(it, it, card(it)) }, atMs)
          store.persistChanged(WearSyncPaths.DEVICE_APPS, encodeProto(apps))
          enableDeviceAppWidgets(app, store.readDeviceApps())
        }

        fun card(id: String) = CardSummary(type = "tile", title = id, rawJson = "{}")
      }
    } asContextForEach
      {
        test("a widget is listed only while the phone has its app turned on") {
          assertEquals(emptySet(), listed())
          send(1, "wled", "now-playing")
          assertEquals(setOf("wled", "now-playing"), listed())
          send(2, "now-playing")
          assertEquals(setOf("now-playing"), listed())
          // An older item, from a phone used before.
          send(1, "wled")
          assertEquals(setOf("now-playing"), listed())
          send(3)
          assertEquals(emptySet(), listed())
        }

        test("a widget shows the card the phone sent for it") {
          assertNull(WledWidget().chosenCard(app, store, 1))
          send(1, "wled")
          val shown = WledWidget().chosenCard(app, store, 1)
          assertEquals(card("wled"), shown?.card)
          assertEquals("wled", deviceAppOf(shown!!.cardKey, store.readDeviceApps())?.id)
          assertNull(FrontDoorWidget().chosenCard(app, store, 1))
        }

        test("every app has a widget in the manifest") {
          send(1, *DEVICE_APP_WIDGETS.map { it.id }.toTypedArray())
          assertEquals(DEVICE_APP_WIDGETS.map { it.id }.toSet(), listed())
          assertEquals(DEVICE_APP_WIDGETS.map { it.id }, deviceAppWidgets().map { it.appId })
        }
      }
  })
