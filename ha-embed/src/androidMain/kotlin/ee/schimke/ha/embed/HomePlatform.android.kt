package ee.schimke.ha.embed

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

@Composable
actual fun rememberHomePlatform(app: HomeApp): HomePlatform {
  val context = LocalContext.current
  val network = remember(context) { LocalNetworkAccess(context.applicationContext) }
  network.ask =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        network.answered()
      }
      .let { launcher -> { launcher.launch(it) } }
  return remember(app, context) {
    HomePlatform(
      browser = SystemBrowser(context, network::request),
      secrets = KeystoreSecretStore(context, "home-assistant-${app.id}"),
      storage = FileHomeStorage(File(context.noBackupFilesDir, "home-assistant-embed/${app.id}")),
      nearby =
        flow {
          network.request()
          emitAll(nearbyHomes(context))
        },
    )
  }
}

/**
 * From Android 17 an app has to be allowed to reach other devices on the network, a Home Assistant
 * among them. Asked when a person is about to connect one, if the app's manifest names the
 * permission.
 */
internal class LocalNetworkAccess(private val context: Context) {
  var ask: ((String) -> Unit)? = null
  private var waiting: CompletableDeferred<Unit>? = null

  suspend fun request() {
    if (Build.VERSION.SDK_INT < ANDROID_17 || !declared()) return
    if (context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED) return
    val answer =
      waiting
        ?: CompletableDeferred<Unit>().also {
          waiting = it
          (ask ?: return)(PERMISSION)
        }
    answer.await()
  }

  /** Allowed or not: without it a home at a public address still works. */
  fun answered() {
    waiting?.complete(Unit)
    waiting = null
  }

  private fun declared(): Boolean =
    context.packageManager
      .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
      .requestedPermissions
      .orEmpty()
      .contains(PERMISSION)

  private companion object {
    const val ANDROID_17 = 37
    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK
  }
}
