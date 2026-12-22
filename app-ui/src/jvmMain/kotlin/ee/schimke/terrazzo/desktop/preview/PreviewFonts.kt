package ee.schimke.terrazzo.desktop.preview

import androidx.compose.ui.text.font.FontFamily
import ee.schimke.composeai.rcplayer.compose.RcBundledTypefaceLoader
import ee.schimke.composeai.rcplayer.compose.RcFontFace
import ee.schimke.composeai.rcplayer.compose.RcFontFaces
import ee.schimke.composeai.rcplayer.compose.RcFontVariations
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.ha.rc.HaTypefaceLoader

/**
 * The phone's own face, Roboto, for text that names no family: a desktop's default is another
 * width, and would wrap and cut names the phone shows whole. Families a card style names are the
 * app's.
 */
internal object PreviewTypefaces : RcTypefaceLoader {
  private val roboto =
    RcBundledTypefaceLoader(
      mapOf(
        "default" to
          RcFontFaces(
            listOf("Roboto-Regular" to 400, "Roboto-Bold" to 700).map { (name, weight) ->
              val bytes =
                checkNotNull(
                    PreviewTypefaces::class.java.getResourceAsStream("/wall-fonts/$name.ttf"),
                  )
                  .use { it.readBytes() }
              RcFontFace("preview-$name", bytes, weight = weight)
            },
          ),
      ),
    )

  /** The same face for the preview's own headings. */
  val default: FontFamily = checkNotNull(roboto.typeface("default"))

  override val families: Set<String>
    get() = roboto.families + HaTypefaceLoader.families

  override fun typeface(family: String, variations: RcFontVariations?): FontFamily? =
    roboto.typeface(family, variations) ?: HaTypefaceLoader.typeface(family, variations)
}
