@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package ee.schimke.ha.samples

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.embed.HomeController
import ee.schimke.ha.embed.HomePlatform
import ee.schimke.ha.embed.InMemoryHomeStorage
import ee.schimke.ha.embed.InMemorySecretStore
import ee.schimke.ha.embed.SignInBrowser
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import java.io.File
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Where pictures of the samples go, or null to only check them: `-Dsamples.pictures=<dir>`. */
private val pictures = System.getProperty("samples.pictures")?.let(::File)

val SamplesTest by testSuite {
  for (sample in samples) {
    test("${sample.app.name}'s made-up home fills its template") {
      val plan = controller(sample).plans(sample.preview()).first()
      assertFalse(plan.isEmpty)
    }
    for (dark in listOf(false, true)) {
      test("${sample.app.name} draws ${if (dark) "dark" else "light"} with no server") {
        val controller = controller(sample).apply { preview(sample.preview()) }
        // A phone at twice the pixels.
        runDesktopComposeUiTest(824, 1832) {
          setContent {
            androidx.compose.runtime.CompositionLocalProvider(
              androidx.compose.ui.platform.LocalDensity provides
                androidx.compose.ui.unit.Density(2f),
            ) {
              SampleScreen(sample, dark, controller)
            }
          }
          // Cards are captured off the main thread; each arrives as it is ready.
          repeat(40) {
            Thread.sleep(100)
            waitForIdle()
          }
          val image = Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap())
          pictures?.let {
            it.mkdirs()
            val name = "${sample.app.id}-${if (dark) "dark" else "light"}.png"
            File(it, name).writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
          }
        }
      }
    }
  }
}

/** A sample with nothing behind it: no network, no browser. */
internal fun controller(sample: Sample) =
  HomeController(
    sample.app,
    HomePlatform(
      object : SignInBrowser {
        override suspend fun authorize(url: String, redirectUri: String): String? = null
      },
      InMemorySecretStore(),
      InMemoryHomeStorage(),
    ),
    HttpClient(MockEngine { respondError(HttpStatusCode.ServiceUnavailable) }),
  )
