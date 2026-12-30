package ee.schimke.terrazzo.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import ee.schimke.composeai.rcplayer.compose.RcOnDemandTypefaceLoader
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.ha.client.design.GoogleCardFonts
import ee.schimke.ha.design.CachedFontFace
import ee.schimke.ha.rc.HaFontLibrary
import ee.schimke.ha.rc.components.HaUberTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * The Google fonts cards name, fetched the first time one does and kept while the app runs. A card
 * draws in the default face until its font arrives, and then again in the font.
 */
internal class GoogleCardFontLoader(
  private val scope: CoroutineScope,
  private val fetch: suspend (family: String) -> List<CachedFontFace> = {
    GoogleCardFonts.faces(it)
  },
) {
  private val faces = mutableMapOf<String, Deferred<List<CachedFontFace>>>()

  /** [base], and any Google font it lacks. */
  fun over(base: RcTypefaceLoader): RcTypefaceLoader =
    RcOnDemandTypefaceLoader(base, scope) { family ->
      val name = googleSpelling(family)
      faces
        .getOrPut(family) { scope.async { fetch(name) } }
        .await()
        // Nothing came, offline say: the next card to name it asks again.
        .ifEmpty {
          faces.remove(family)
          null
        }
        ?.let { HaFontLibrary.newLoader(mapOf(family to it)) }
    }

  companion object {
    /** Google's names are case-sensitive, and a player asks for a family in lower case. */
    fun googleSpelling(family: String): String =
      styleFonts[family.lowercase()]
        ?: family.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }

    private val styleFonts by lazy {
      HaUberTheme.all.mapNotNull { it.googleFont }.associateBy { it.lowercase() }
    }
  }
}

@Composable
internal fun rememberGoogleCardFonts(): GoogleCardFontLoader {
  val scope = rememberCoroutineScope()
  return remember(scope) { GoogleCardFontLoader(scope) }
}
