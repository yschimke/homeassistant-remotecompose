package ee.schimke.terrazzo.desktop

import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.core.session.DemoHaServer
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.random.Random

/**
 * The pictures the desktop's demo home serves, drawn so the app carries none: a garden for a
 * camera, a printer's plate for a print's picture, an initial for a person's. The phone draws its
 * own, in more detail, with Android's canvas. The same path draws the same picture.
 */
internal object DesktopDemoImages {
  fun image(pathAndQuery: String): DemoHaServer.DemoImage? {
    val segments = pathAndQuery.substringBefore('?').split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return null
    val name = segments.last()
    val kind = segments.getOrNull(1)
    val picture =
      when {
        kind == "camera_proxy" && !PRINTER.containsMatchIn(name) ->
          draw(640, 360) {
            garden(Random(name.hashCode()))
            caption(name, frame(pathAndQuery))
          }
        kind == "camera_proxy" ->
          draw(640, 360) {
            plate(640, 360, Random(name.hashCode()))
            caption(name, frame(pathAndQuery))
          }
        kind == "image_proxy" -> draw(512, 512) { plate(512, 512, Random(name.hashCode())) }
        else -> draw(256, 256) { initial(name) }
      }
    val bytes = ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray()
    return DemoHaServer.DemoImage(bytes, "image/png")
  }

  private fun draw(width: Int, height: Int, content: Graphics2D.() -> Unit): BufferedImage {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    graphics.content()
    graphics.dispose()
    return image
  }

  private fun frame(pathAndQuery: String): Long =
    pathAndQuery
      .substringAfter('?', "")
      .split('&')
      .firstOrNull { it.startsWith("frame=") }
      ?.substringAfter('=')
      ?.toLongOrNull() ?: 0L

  private fun Graphics2D.garden(random: Random) {
    val horizon = 130 + random.nextInt(30)
    paint = GradientPaint(0f, 0f, Color(0x6F9FD0), 0f, horizon.toFloat(), Color(0xC9DDEB))
    fillRect(0, 0, 640, horizon)
    color = Color(0x2F4A2C)
    for (x in -20..660 step 34) {
      val size = 50 + random.nextInt(50)
      fillOval(x - size / 2, horizon - size * 2 / 3, size, size)
    }
    paint = GradientPaint(0f, horizon.toFloat(), Color(0x5C8A3E), 0f, 360f, Color(0x3E6B2A))
    fillRect(0, horizon, 640, 360 - horizon)
    val path = 260 + random.nextInt(120)
    color = Color(0xB9AE9C)
    fillPolygon(
      Polygon(
        intArrayOf(path - 12, path + 12, path + 150, path - 70),
        intArrayOf(horizon, horizon, 360, 360),
        4,
      ),
    )
    color = HOUSES[random.nextInt(HOUSES.size)]
    fillPolygon(Polygon(intArrayOf(520, 640, 640, 480), intArrayOf(0, 0, 360, 360), 4))
    color = Color(0x3D5A80)
    fillRect(550, 100, 60, 110)
  }

  private fun Graphics2D.plate(width: Int, height: Int, random: Random) {
    paint = GradientPaint(0f, 0f, Color(0x6E6152), 0f, height.toFloat(), Color(0x1A1A1A))
    fillRect(0, 0, width, height)
    val back = height * 6 / 10
    val front = height * 9 / 10
    color = Color(0x2A2724)
    fillPolygon(
      Polygon(
        intArrayOf(width * 2 / 10, width * 8 / 10, width * 95 / 100, width * 5 / 100),
        intArrayOf(back, back, front, front),
        4,
      ),
    )
    val filament = FILAMENTS[random.nextInt(FILAMENTS.size)]
    val tall = height * (20 + random.nextInt(20)) / 100
    val wide = width / 6
    val left = (width - wide) / 2
    val foot = height * 78 / 100
    paint =
      GradientPaint(left.toFloat(), 0f, filament, (left + wide).toFloat(), 0f, filament.darker())
    fillOval(left, foot - 10, wide, 20)
    fillRect(left, foot - tall, wide, tall)
    color = filament.brighter()
    fillOval(left, foot - tall - 10, wide, 20)
  }

  /** A camera's own display: when the frame was taken, and by which camera. */
  private fun Graphics2D.caption(entityId: String, frame: Long) {
    font = Font(Font.MONOSPACED, Font.PLAIN, 20)
    val time =
      Instant.ofEpochMilli(frame * DemoData.CAMERA_FRAME_MILLIS)
        .atZone(ZoneId.systemDefault())
        .format(TIME)
    val label =
      entityId
        .substringAfter('.')
        .replace(CHANNEL, "")
        .removeSuffix("_camera")
        .replace('_', ' ')
        .uppercase(Locale.ROOT)
    val right = 624 - fontMetrics.stringWidth(label)
    for ((shade, by) in listOf(Color.BLACK to 1, Color.WHITE to 0)) {
      color = shade
      drawString(time, 16 + by, 32 + by)
      drawString(label, right + by, 344 + by)
    }
  }

  private fun Graphics2D.initial(name: String) {
    color = FILAMENTS[Math.floorMod(name.hashCode(), FILAMENTS.size)].darker()
    fillOval(0, 0, 256, 256)
    color = Color.WHITE
    font = Font(Font.SANS_SERIF, Font.BOLD, 128)
    val letter = (name.firstOrNull { it.isLetter() } ?: '?').uppercase()
    drawString(letter, (256 - fontMetrics.stringWidth(letter)) / 2, 174)
  }

  private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm:ss", Locale.ROOT)
  private val CHANNEL = Regex("_(ultra_)?(high|low|medium)_resolution_channel$")
  private val PRINTER = Regex("(^|[._])(a1|a1mini|p1s|p1p|p2s|x1|x1c)(_|$)|bambu|printer|prusa")
  private val HOUSES = listOf(Color(0xD8CFC0), Color(0xB7C2C9), Color(0xC9A98B), Color(0xE6E1D6))
  private val FILAMENTS = listOf(Color(0xF26B1D), Color(0x1E6FD9), Color(0x2FA84F), Color(0xD7263D))
}
