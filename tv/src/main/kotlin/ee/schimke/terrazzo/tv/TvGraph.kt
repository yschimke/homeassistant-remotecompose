package ee.schimke.terrazzo.tv

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import ee.schimke.ha.client.SharedOkHttpClient
import ee.schimke.terrazzo.core.auth.HaAuthService
import ee.schimke.terrazzo.core.auth.RestoreKeyEscrow
import ee.schimke.terrazzo.core.auth.TokenVault
import ee.schimke.terrazzo.core.cache.OfflineCache
import ee.schimke.terrazzo.core.di.HaSessionFactory
import ee.schimke.terrazzo.core.network.HttpEngineFactory
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.LanConnectionPolicyInterceptor
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.image.DemoImageFetcher
import ee.schimke.terrazzo.tv.data.TvPrefs
import okio.Path.Companion.toOkioPath

/** What the TV app holds for its whole process: the phone's session, sign-in and cache classes. */
class TvGraph(context: Context) {
  private val app = context.applicationContext
  val prefs = TvPrefs(app)
  val policy = LanConnectionPolicy(app)
  private val engines = HttpEngineFactory(policy, RemoteUrlStore(app))
  val engine
    get() = engines.engine

  val auth = HaAuthService(app, engines)
  // A TV's sign-in isn't carried to the next TV: scanning the code again is quicker.
  val tokens = TokenVault(app, RestoreKeyEscrow.Disabled)
  val cache = OfflineCache(app)
  val sessions = HaSessionFactory(cache, engines, tokens, auth)

  /**
   * Cards' pictures. A signed `entity_picture` or `camera_proxy` URL carries its own token, so
   * nothing here adds the session's.
   */
  val images: ImageLoader by lazy {
    val client =
      SharedOkHttpClient.client
        .newBuilder()
        .addInterceptor(LanConnectionPolicyInterceptor(policy))
        .build()
    ImageLoader.Builder(app)
      .components {
        // Answers only for the demo home's addresses.
        add(DemoImageFetcher.Factory())
        add(OkHttpNetworkFetcherFactory(callFactory = { client }))
      }
      .diskCache {
        DiskCache.Builder()
          .directory(app.noBackupFilesDir.resolve("terrazzo/images").toOkioPath())
          .maxSizeBytes(50L * 1024 * 1024)
          .build()
      }
      .build()
  }
}
