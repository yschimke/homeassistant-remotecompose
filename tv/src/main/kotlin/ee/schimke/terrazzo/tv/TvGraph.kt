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
import ee.schimke.terrazzo.core.network.RemoteUrlInterceptor
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.image.DemoImageFetcher
import ee.schimke.terrazzo.image.HaBearerAuthInterceptor
import ee.schimke.terrazzo.tv.data.TvPrefs
import okio.Path.Companion.toOkioPath

/** What the TV app holds for its whole process: the phone's session, sign-in and cache classes. */
class TvGraph(context: Context) {
  private val app = context.applicationContext
  val prefs = TvPrefs(app)
  val policy = LanConnectionPolicy(app)
  private val remoteUrls = RemoteUrlStore(app)
  private val engines = HttpEngineFactory(policy, remoteUrls)
  val engine
    get() = engines.engine

  val auth = HaAuthService(app, engines)
  // A TV's sign-in isn't carried to the next TV: scanning the code again is quicker.
  val tokens = TokenVault(app, RestoreKeyEscrow.Disabled)
  val cache = OfflineCache(app)
  val sessions = HaSessionFactory(cache, engines, tokens, auth)

  /** The home on show, whose sign-in its own pictures are asked for with. */
  @Volatile var pictureSession: HaSession? = null

  private val pictures = lazy {
    val client =
      SharedOkHttpClient.client
        .newBuilder()
        // In the phone's order: the token goes on by the home's own address, before a request made
        // away from home is sent to its public one.
        .addInterceptor(
          HaBearerAuthInterceptor({ pictureSession?.baseUrl }, { pictureSession?.accessToken }),
        )
        .addInterceptor(RemoteUrlInterceptor(policy, remoteUrls))
        .addInterceptor(LanConnectionPolicyInterceptor(policy))
        .build()
    ImageLoader.Builder(app)
      .components {
        // Answers only for the demo home's addresses.
        add(DemoImageFetcher.Factory())
        add(OkHttpNetworkFetcherFactory(callFactory = { client }))
      }
      .diskCache(pictureFiles)
      .build()
  }

  private val pictureFiles by lazy {
    DiskCache.Builder()
      .directory(app.noBackupFilesDir.resolve("terrazzo/images").toOkioPath())
      .maxSizeBytes(50L * 1024 * 1024)
      .build()
  }

  /** Cards' pictures. */
  val images: ImageLoader by pictures

  /** Forgets every picture, so the next home on this TV can't show the last one's cameras. */
  fun clearPictures() {
    if (pictures.isInitialized()) images.memoryCache?.clear()
    pictureFiles.clear()
  }
}
