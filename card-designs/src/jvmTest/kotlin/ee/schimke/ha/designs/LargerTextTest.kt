package ee.schimke.ha.designs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CommonCaptureHost
import java.io.File
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat

/** Designs on a device whose text is larger: no line is cut off by the box it is in. */
val LargerTextTest by testSuite {
  testFixture { CommonCaptureHost(LibraryCaptureProfile.OPERATIONS) } asParameterForEach
    {
      for (scale in listOf(1.33f, 2f)) {
        test("the round thermostat's name is whole at a font scale of $scale") { host ->
          val round =
            DevicePackLibrary.published.first { it.designId == "thermostat-controls-round" }
          val bytes =
            DevicePackLibrary.capture(host, DevicePackLibrary.keys(round).first(), round).bytes
          val plain = nameHeight(bytes, 1f)
          val larger = nameHeight(bytes, scale)
          assertTrue(larger >= plain * scale * WHOLE, "$larger px high, and $plain at 1")
        }

        test("it is whole with a font scale of $scale written in, as a wall panel gets it") { host
          ->
          val round =
            DevicePackLibrary.published.first { it.designId == "thermostat-controls-round" }
          val bytes =
            DevicePackLibrary.capture(host, DevicePackLibrary.keys(round).first(), round).bytes
          val written = CardDesignTemplates.forDisplay(bytes, DENSITY, scale)
          val plain = nameHeight(bytes, 1f)
          val larger = nameHeight(written, 1f)
          assertTrue(larger >= plain * scale * WHOLE, "$larger px high, and $plain at 1")
        }
      }
    }
}

/**
 * Whole pixels and the machine's font take some of it. A name that lost its tails is at 0.81 or
 * less.
 */
private const val WHOLE = 0.88f

private const val WIDTH = 264
private const val HEIGHT = 300
private const val DENSITY = 2f

/** How high the line under the keys is drawn, from its tallest letter to the lowest tail. */
private fun nameHeight(bytes: ByteArray, fontScale: Float): Int {
  val image =
    ImageComposeScene(
        (WIDTH * DENSITY).toInt(),
        (HEIGHT * DENSITY).toInt(),
        Density(DENSITY, fontScale),
      ) {
        Box(Modifier.width(WIDTH.dp)) {
          RcComposePlayer(bytes, namedValues = mutableStateMapOf<String, RcNamedValue>())
        }
      }
      .use { scene ->
        scene.render()
        scene.render(2_000_000_000L)
      }
  val out = File("build/larger-text").also { it.mkdirs() }
  File(out, "thermostat-round-$fontScale.png")
    .writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
  val bitmap = Bitmap.makeFromImage(image)
  val ground = bitmap.getColor(bitmap.width / 2, (8 * DENSITY).toInt())
  fun isInk(y: Int) =
    (bitmap.width / 4 until bitmap.width * 3 / 4).any {
      kotlin.math.abs(Color.getG(bitmap.getColor(it, y)) - Color.getG(ground)) > 60
    }
  // Above the card's edge.
  val last = ((HEIGHT - 16) * DENSITY).toInt().downTo(0).first(::isInk)
  return (last downTo 0).takeWhile(::isInk).size
}
