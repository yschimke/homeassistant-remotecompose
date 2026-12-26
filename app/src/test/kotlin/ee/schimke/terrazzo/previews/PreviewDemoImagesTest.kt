package ee.schimke.terrazzo.previews

import android.app.Application
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.rc.image.CoilBitmapLoader
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.image.HaImageStack
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.robolectric.RuntimeEnvironment

/**
 * The screen previews' demo pictures are in memory before the first frame, under the key the card
 * loader's synchronous lookup uses, so a camera tile never depends on an async fetch beating the
 * render's capture.
 */
val PreviewDemoImagesTest by testSuite {
  robolectricTestSuite<PreviewDemoImagesTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class PreviewDemoImagesTestContent :
  RobolectricTestSuiteContent({
    test("every demo picture hits the card loaders first lookup") {
      val stack = HaImageStack(context, LanConnectionPolicy(context), RemoteUrlStore(context))
      val snapshot = DemoData.snapshot(nowMs = 0L)
      val held = prewarmDemoPictures(stack, snapshot)

      // What the dashboard's cards ask for: each entity's server-relative `entity_picture`, which
      // CoilBitmapLoader resolves against the session's base URL.
      val pictures =
        snapshot.states.values
          .mapNotNull { (it.attributes["entity_picture"] as? JsonPrimitive)?.contentOrNull }
          .filter { it.startsWith('/') }
          .toSet()
      assertTrue(pictures.count { it.startsWith("/api/camera_proxy/") } >= 3, "$pictures")
      assertEquals(pictures.size, held.size)

      // Built as CardSlot builds it. A miss would answer with no bytes (and enqueue a fetch).
      val loader =
        CoilBitmapLoader(context, imageLoader = stack.imageLoader, baseUrl = DemoData.BASE_URL)
      for (picture in pictures) {
        val bytes = loader.loadBitmap(picture).use { it.readBytes() }
        assertTrue(bytes.isNotEmpty(), "memory-cache miss for $picture")
      }
    }

    test("leaves pictures off the demo host alone") {
      val snapshot = DemoData.snapshot(nowMs = 0L)
      val urls = demoPictureUrls(snapshot)
      assertTrue(urls.isNotEmpty())
      assertTrue(urls.all { it.startsWith(DemoData.BASE_URL + "/") }, "$urls")
    }
  })

private val context: Application
  get() = RuntimeEnvironment.getApplication()
