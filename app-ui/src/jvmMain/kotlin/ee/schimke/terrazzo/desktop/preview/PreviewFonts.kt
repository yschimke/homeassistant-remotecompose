package ee.schimke.terrazzo.desktop.preview

import androidx.compose.ui.text.font.FontFamily
import ee.schimke.composeai.rcplayer.compose.RcBundledTypefaceLoader
import ee.schimke.composeai.rcplayer.compose.RcFontFace
import ee.schimke.composeai.rcplayer.compose.RcFontFaces
import ee.schimke.composeai.rcplayer.compose.RcFontVariations
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.composeai.rcplayer.compose.rcDownloadableFontRequests
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.ha.client.design.GoogleCardFonts
import ee.schimke.ha.rc.HaFontLibrary
import ee.schimke.ha.rc.HaTypefaceLoader
import java.util.concurrent.ConcurrentHashMap

/**
 * The phone's own face, Roboto, for text that names no family: a desktop's default is another
 * width, and would wrap and cut names the phone shows whole. Families a card style names are the
 * app's, and its Google font is there once [load] has fetched it.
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

  /** Each Google font asked for, by its lower-case name: empty when it couldn't be fetched. */
  private val google = ConcurrentHashMap<String, RcTypefaceLoader>()

  /** Fetches the Google fonts [document] names, each once, so that it draws in them. */
  suspend fun load(document: RcDocument) {
    for (family in rcDownloadableFontRequests(document).map { it.family }.distinct()) {
      val key = family.lowercase()
      if (google.containsKey(key)) continue
      val faces = GoogleCardFonts.faces(family)
      if (faces.isEmpty()) System.err.println("couldn't download $family: drawn in Roboto instead")
      google[key] =
        HaFontLibrary.newLoader(if (faces.isEmpty()) emptyMap() else mapOf(key to faces))
    }
  }

  override val families: Set<String>
    get() = roboto.families + HaTypefaceLoader.families + google.values.flatMap { it.families }

  override fun typeface(family: String, variations: RcFontVariations?): FontFamily? =
    roboto.typeface(family, variations)
      ?: HaTypefaceLoader.typeface(family, variations)
      ?: google[family.lowercase()]?.typeface(family.lowercase(), variations)
}
