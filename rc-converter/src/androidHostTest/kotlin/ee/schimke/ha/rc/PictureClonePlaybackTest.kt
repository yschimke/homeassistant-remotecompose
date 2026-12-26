package ee.schimke.ha.rc

import androidx.compose.remote.player.core.platform.BitmapLoader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.ha.rc.components.RemoteHaImageUrl
import ee.schimke.ha.rc.components.enableRemoteImageUrls
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * A template card's new picture is a clone of the same bytes ([cloneForPlayer]) played in the
 * card's one player: it must still fetch its picture again, or a camera card keeps its first frame.
 */
val PictureClonePlaybackTest by testSuite {
  robolectricTestSuite<PictureClonePlaybackTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class PictureClonePlaybackTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        test("a picture clone fetches its picture again in the same player") {
          enableRemoteImageUrls()
          val context = ApplicationProvider.getApplicationContext<android.content.Context>()
          val template = runBlocking {
            captureSingleRemoteDocument(context = context, profile = androidXExperimental) {
                RemoteHaImageUrl(
                  url = "rc-slot://picture",
                  contentDescription = "camera".rs,
                  modifier = RemoteModifier.size(64.rdp),
                )
              }
              .bytes
          }
          val loader = CountingLoader()
          var bytes by mutableStateOf(template)

          compose.setContent {
            HaRcComposePlayer(
              documentBytes = bytes,
              bitmapLoader = loader,
              onIncomplete = { error("the document plays in the Compose player: $it") },
            )
          }
          compose.waitForIdle()
          assertEquals(1, loader.loads.get())

          // The next frame: the same template, cloned for its new picture.
          bytes = cloneForPlayer(template)
          compose.waitForIdle()
          assertEquals(2, loader.loads.get())
        }

        test("a new image epoch fetches the pictures again for the same document") {
          enableRemoteImageUrls()
          val context = ApplicationProvider.getApplicationContext<android.content.Context>()
          val document = runBlocking {
            captureSingleRemoteDocument(context = context, profile = androidXExperimental) {
                RemoteHaImageUrl(
                  url = "rc-entity-picture://camera.front",
                  contentDescription = "camera".rs,
                  modifier = RemoteModifier.size(64.rdp),
                )
              }
              .bytes
          }
          val loader = CountingLoader()
          var epoch by mutableStateOf("frame=1")

          compose.setContent {
            HaRcComposePlayer(
              documentBytes = document,
              bitmapLoader = loader,
              imageEpoch = epoch,
              onIncomplete = { error("the document plays in the Compose player: $it") },
            )
          }
          compose.waitForIdle()
          assertEquals(1, loader.loads.get())

          // The camera's next frame: the same bytes, a new picture behind the same placeholder.
          epoch = "frame=2"
          compose.waitForIdle()
          assertEquals(2, loader.loads.get())
        }
      }
  })

private class CountingLoader : BitmapLoader, RcImageLoader {
  val loads = AtomicInteger()
  private val image =
    android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
      .asImageBitmap()

  override fun loadBitmap(name: String): InputStream = error("the Compose player loads")

  override suspend fun load(bitmap: RcBitmapData): ImageBitmap {
    loads.incrementAndGet()
    return image
  }
}
