package ee.schimke.ha.embed

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** What the library needs of the device it runs on. */
class HomePlatform(
  val browser: SignInBrowser,
  val secrets: SecretStore,
  val storage: HomeStorage,
  /** The Home Assistants on this network, as they are found: all of them each time. */
  val nearby: Flow<List<NearbyHome>> = emptyFlow(),
)

/** A Home Assistant that says on the network that it is there. */
data class NearbyHome(val name: String, val address: HomeAddress)

/**
 * This device's, for [app]:
 * - Android: the browser, the Android Keystore, and homes on the network. The app's manifest gives
 *   its redirect address to `SignInRedirectActivity`.
 * - Desktop: the browser with the answer on a loopback port, and the system's credential store.
 * - iOS: a web authentication session, and the keychain.
 * - A web page: the page itself goes to Home Assistant and back, and the browser keeps the sign-in
 *   in the page's own storage, which any script on the page can read.
 */
@Composable expect fun rememberHomePlatform(app: HomeApp): HomePlatform
