package ee.schimke.ha.embed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.rememberCoilRcImageLoader
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Loads the pictures cards name: a camera's, a printer's, an album's cover. A card gives a path in
 * Home Assistant or a placeholder for one; [Home.picture] says where that is, and the home's own
 * token goes to the home alone, never on to an address it redirects to.
 */
internal class HomeImages(private val home: Home, private val fetch: RcImageLoader) {
  private val drawn = mutableMapOf<String, ImageBitmap>()

  suspend fun load(bitmap: RcBitmapData, url: String): ImageBitmap? {
    val picture = home.picture(url) ?: return null
    val bytes = picture.bytes
    return if (bytes != null) {
      drawn[url]
        ?: bytes.decodeToImageBitmap().also {
          // Only a camera's latest frame is worth keeping.
          val camera = url.withoutFrame()
          drawn.keys.removeAll { kept -> kept.withoutFrame() == camera }
          drawn[url] = it
          if (drawn.size > MAX_DRAWN) drawn.remove(drawn.keys.first())
        }
    } else {
      picture.url?.let { fetch.load(bitmap.at(it)) }
    }
  }

  fun cached(url: String): ImageBitmap? = drawn[url]

  private companion object {
    const val MAX_DRAWN = 24
  }
}

/** Counts the pictures of one card that are on their way. */
internal class PicturesLoading {
  private val count = MutableStateFlow(0)

  suspend fun awaitNone() {
    count.first { it == 0 }
  }

  suspend fun <T> track(load: suspend () -> T): T {
    count.update { it + 1 }
    try {
      return load()
    } finally {
      count.update { it - 1 }
    }
  }
}

/**
 * One card's loader: [resolve] turns what the card's document names into a URL. A new one asks for
 * the card's pictures again, and the last ones stay until those arrive.
 */
internal class CardImages(
  private val images: HomeImages,
  private val loading: PicturesLoading,
  private val resolve: (String) -> String?,
) : RcImageLoader {
  override suspend fun load(bitmap: RcBitmapData): ImageBitmap? =
    bitmap.name()?.let(resolve)?.let { url -> loading.track { images.load(bitmap, url) } }

  override fun cached(bitmap: RcBitmapData): ImageBitmap? =
    bitmap.name()?.let(resolve)?.let(images::cached)

  private fun RcBitmapData.name(): String? =
    data.takeIf { encoding == RcBitmapData.ENCODING_URL }?.decodeToString()
}

/**
 * A camera's picture as an address of its own for each [frame], since its address only changes when
 * Home Assistant renews its token, every few minutes, and a kept picture would be shown until then.
 */
internal fun String.atFrame(frame: Long): String =
  if (frame == 0L || !startsWith("/api/camera_proxy/")) this
  else "$this${if ('?' in this) '&' else '?'}$FRAME$frame"

/** A camera's address as it was before [atFrame]. */
internal fun String.withoutFrame(): String =
  if (startsWith("/api/camera_proxy/")) substringBefore("&$FRAME").substringBefore("?$FRAME")
  else this

private const val FRAME = "frame="

private fun RcBitmapData.at(url: String): RcBitmapData =
  copy(encoding = RcBitmapData.ENCODING_URL, data = url.encodeToByteArray())

@Composable
internal fun rememberHomeImages(home: Home): HomeImages {
  val http =
    remember(home) {
      HttpClient { followRedirects = false }
        .also { client ->
          client.plugin(HttpSend).intercept { request ->
            home.picture(request.url.buildString())?.bearer?.let {
              request.headers[HttpHeaders.Authorization] = "Bearer $it"
            }
            execute(request)
          }
        }
    }
  DisposableEffect(http) { onDispose { http.close() } }
  val fetch = rememberCoilRcImageLoader(http)
  return remember(home, fetch) { HomeImages(home, fetch) }
}
