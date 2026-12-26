package ee.schimke.terrazzo.widget

import android.app.Application
import coil3.ImageLoader
import coil3.request.Options
import coil3.toUri
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.image.DemoImageFetcher
import ee.schimke.terrazzo.image.DemoImages
import ee.schimke.terrazzo.image.HaImageStack
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

/** A widget's server-relative pictures resolve against its own server, never the foreground's. */
val WidgetImagesTargetTest by testSuite {
  robolectricTestSuite<WidgetImagesTargetTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class WidgetImagesTargetTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val stack = HaImageStack(context, LanConnectionPolicy(context), RemoteUrlStore(context))

        val options = Options(context)

        val imageLoader = ImageLoader.Builder(context).build()
      }
    } asContextForEach
      {
        test("real widget keeps its own server while the app is in demo mode") {
          // The foreground session is the demo: the stack's base is the demo host.
          stack.setAuth(DemoData.BASE_URL, null)
          stack.ensureBaseUrl(REAL_BASE)
          // Left relative, the stack would pin the real widget's picture to the demo host, where
          // the demo fetcher answers with a stand-in.
          assertTrue(DemoImages.isDemoUrl(stack.resolveAgainstBase(CAMERA)))

          val resolved = stack.resolveAgainstBase(WidgetImages.target(REAL_BASE, CAMERA))

          assertEquals("$REAL_BASE$CAMERA", resolved)
          assertNull(demoFetcher.create(resolved.toUri(), options, imageLoader))
        }

        test("demo widget keeps the demo server while the app shows a real one") {
          stack.setAuth(REAL_BASE, "token")
          stack.ensureBaseUrl(DemoData.BASE_URL)

          val resolved = stack.resolveAgainstBase(WidgetImages.target(DemoData.BASE_URL, CAMERA))

          assertEquals(DemoData.BASE_URL + CAMERA, resolved)
          assertNotNull(demoFetcher.create(resolved.toUri(), options, imageLoader))
        }

        test("absolute urls pass through") {
          val external = "https://cdn.example.com/cover.png"
          assertEquals(external, WidgetImages.target(REAL_BASE, external))
          assertEquals("$REAL_BASE$CAMERA", WidgetImages.target("$REAL_BASE/", CAMERA))
        }
      }
  })

private const val REAL_BASE = "https://ha.example.com:8123"

private const val CAMERA = "/api/camera_proxy/camera.driveway?token=abc"

private val context: Application
  get() = RuntimeEnvironment.getApplication()

private val demoFetcher by lazy { DemoImageFetcher.Factory() }
