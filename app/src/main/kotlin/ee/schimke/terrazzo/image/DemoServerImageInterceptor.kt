package ee.schimke.terrazzo.image

import coil3.intercept.Interceptor
import coil3.request.ImageResult

/**
 * Sends demo-mode pictures to the demo server ([serverUrl]) once demo mode has started one in this
 * process, so they are downloaded, cached on disk and decoded as a real Home Assistant's are. With
 * no server running (a widget update in a process whose UI never ran demo mode, or a preview),
 * [DemoImageFetcher] still draws them in place.
 */
internal class DemoServerImageInterceptor(private val serverUrl: () -> String?) : Interceptor {
  override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
    val url = chain.request.data.toString()
    val server = serverUrl()
    if (server == null || !DemoImages.isDemoUrl(url)) return chain.proceed()
    val mapped = server + url.removePrefix(ee.schimke.terrazzo.core.session.DemoData.BASE_URL)
    return chain.withRequest(chain.request.newBuilder().data(mapped).build()).proceed()
  }
}
