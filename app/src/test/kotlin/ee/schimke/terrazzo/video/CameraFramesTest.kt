package ee.schimke.terrazzo.video

import android.graphics.Bitmap
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraFramesTest {
  private val frames = CameraFrames(Files.createTempDirectory("frames").toFile())

  @Test
  fun keepsTheLastFrameOfEachHomesCameraAndWhenItWasTaken() {
    frames.put(HOME, "camera.door", bitmap(4), takenAtMs = 1_000_000)
    frames.put(HOME, "camera.door", bitmap(8), takenAtMs = 2_000_000)

    val frame = assertNotNull(frames.get(HOME, "camera.door"))
    assertEquals(8, frame.bitmap.width)
    assertEquals(2_000_000, frame.takenAtMs)
    assertEquals(2_000_000, frames.takenAtMs("$HOME/", "camera.door"))
    assertNull(frames.get("http://other", "camera.door"))
    assertNull(frames.takenAtMs(HOME, "camera.garden"))
  }

  @Test
  fun signingOutForgetsThem() {
    frames.put(HOME, "camera.door", bitmap(4), takenAtMs = 1_000_000)
    frames.clear()
    assertNull(frames.get(HOME, "camera.door"))
  }

  private fun bitmap(size: Int) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)

  private companion object {
    const val HOME = "http://home"
  }
}
