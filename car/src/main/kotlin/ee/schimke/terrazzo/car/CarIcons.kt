package ee.schimke.terrazzo.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.LruCache
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.core.graphics.drawable.IconCompat
import ee.schimke.ha.rc.icons.mdi.MdiIcons

/**
 * Home Assistant's icons (`mdi:garage`, else its default bookmark) for a car's templates, which
 * take bitmaps: any of some 7000 can be on a dashboard, too many to ship as drawables. White, for
 * the car to tint.
 */
internal object CarIcons {
  /** The car draws icons in a 128dp box at most; its screens are mostly 160 to 240dpi. */
  private const val SIZE = 144
  private const val VIEWPORT = 24f

  private val drawn = LruCache<String, Bitmap>(64)

  fun icon(name: String, tint: CarColor? = CarColor.DEFAULT): CarIcon =
    CarIcon.Builder(IconCompat.createWithBitmap(bitmap(name)))
      .apply { tint?.let(::setTint) }
      .build()

  fun bitmap(name: String): Bitmap =
    drawn[name]
      ?: draw((MdiIcons.icon(name) ?: MdiIcons.icon("bookmark"))!!.pathData).also {
        drawn.put(name, it)
      }

  private fun draw(pathData: String): Bitmap {
    val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(SIZE / VIEWPORT, SIZE / VIEWPORT)
    canvas.drawPath(
      PathParser().parsePathString(pathData).toPath().asAndroidPath(),
      Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE },
    )
    return bitmap
  }
}
