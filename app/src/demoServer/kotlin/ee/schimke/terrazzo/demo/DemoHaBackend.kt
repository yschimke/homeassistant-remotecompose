package ee.schimke.terrazzo.demo

import android.graphics.Bitmap
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.di.DemoNetwork
import ee.schimke.terrazzo.core.network.HttpEngineFactory
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.core.session.DemoHaServer
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaAccessTokens
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.LiveHaSession
import ee.schimke.terrazzo.core.session.MintedAccessToken
import ee.schimke.terrazzo.image.DemoImages
import java.io.ByteArrayOutputStream
import kotlin.time.Duration.Companion.minutes

/**
 * The benchmark build's demo mode: one [DemoHaServer] on loopback for this process, started by the
 * first demo session, and sessions that read through it with the shared HTTP engine, so they go
 * through the same OkHttp client, WebSocket and JSON parsing a real installation does. Pictures are
 * drawn by [DemoImages] and sent encoded as Home Assistant sends them: camera frames as JPEG,
 * everything else as PNG.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DemoHaBackend(private val httpEngineFactory: HttpEngineFactory) : DemoNetwork {
  private val serverLazy = lazy { DemoHaServer(images = ::image).start() }

  override val url: String?
    get() = if (serverLazy.isInitialized()) serverLazy.value.url else null

  override fun createSession(): HaSession {
    val server = serverLazy.value
    val network =
      LiveHaSession(
        baseUrl = DemoData.BASE_URL,
        tokens =
          HaAccessTokens(
            initialToken = server.initialToken,
            initialLifetime = TOKEN_LIFETIME,
            mint = { MintedAccessToken(server.mintToken(), TOKEN_LIFETIME) },
          ),
        engine = httpEngineFactory.engine,
        endpointUrl = server.url,
      )
    return DemoHaSession(network = network)
  }

  private fun image(pathAndQuery: String): DemoHaServer.DemoImage? {
    val bitmap = DemoImages.render(DemoData.BASE_URL + pathAndQuery) ?: return null
    val camera = pathAndQuery.startsWith(CAMERA_PROXY)
    val bytes =
      ByteArrayOutputStream().use { out ->
        if (camera) bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        else bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
      }
    bitmap.recycle()
    return DemoHaServer.DemoImage(bytes, if (camera) "image/jpeg" else "image/png")
  }

  private companion object {
    val TOKEN_LIFETIME = 30.minutes
    const val CAMERA_PROXY = "/api/camera_proxy/"
    const val JPEG_QUALITY = 85
  }
}
