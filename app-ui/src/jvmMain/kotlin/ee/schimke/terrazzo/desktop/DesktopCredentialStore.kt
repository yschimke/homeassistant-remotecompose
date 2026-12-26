package ee.schimke.terrazzo.desktop

import com.github.javakeyring.BackendNotSupportedException
import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Ordinary classes deliberately do not include credentials in a generated toString().
@Serializable internal class DesktopSavedSignIn(val server: String, val refreshToken: String)

internal interface DesktopCredentialStore {
  fun read(): DesktopSavedSignIn?

  fun write(signIn: DesktopSavedSignIn)

  fun clear()
}

/**
 * Never fall back to preferences or a plaintext file when the OS credential store is unavailable.
 */
internal class KeyringDesktopCredentialStore : DesktopCredentialStore {
  private val service = "ee.schimke.terrazzo.desktop.homeassistant"
  private val account = "homeassistant"

  override fun read(): DesktopSavedSignIn? {
    // A computer with no credential store never saved a sign-in, so there is none to restore: a
    // first start there isn't an error. Signing in still says that it can't be saved ([write]).
    val keyring =
      try {
        Keyring.create()
      } catch (_: BackendNotSupportedException) {
        return null
      }
    return keyring.use {
      // Java Keyring reports missing items as PasswordAccessException on macOS and Windows.
      // A locked/unreadable item also returns to sign-in, without deleting or overwriting it.
      val value =
        try {
          it.getPassword(service, account)
        } catch (_: PasswordAccessException) {
          null
        }
      value?.let { saved -> Json.decodeFromString<DesktopSavedSignIn>(saved) }
    }
  }

  override fun write(signIn: DesktopSavedSignIn) {
    Keyring.create().use { it.setPassword(service, account, Json.encodeToString(signIn)) }
  }

  override fun clear() {
    Keyring.create().use { it.deletePassword(service, account) }
  }
}
