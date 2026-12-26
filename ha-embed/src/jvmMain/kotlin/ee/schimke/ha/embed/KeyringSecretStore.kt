package ee.schimke.ha.embed

import com.github.javakeyring.BackendNotSupportedException
import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The system's own credential store: Keychain, Credential Manager or the Secret Service. On a
 * machine with none, a sign-in lasts until the app closes: it is never written to a plain file.
 */
class KeyringSecretStore(
  private val service: String,
  private val log: (String) -> Unit = {},
) : SecretStore {
  private val fallback = InMemorySecretStore()

  override suspend fun read(name: String): String? =
    withContext(Dispatchers.IO) {
      open()?.use { keyring ->
        try {
          keyring.getPassword(service, name)
        } catch (_: PasswordAccessException) {
          // What macOS and Windows say of one that isn't there.
          null
        }
      }
    } ?: fallback.read(name)

  override suspend fun write(name: String, value: String?) {
    val kept =
      withContext(Dispatchers.IO) {
        open()?.use { keyring ->
          try {
            if (value == null) keyring.deletePassword(service, name)
            else keyring.setPassword(service, name, value)
            true
          } catch (e: PasswordAccessException) {
            if (value != null) log("the credential store refused: ${e.message}")
            value == null
          }
        } ?: false
      }
    // Never both: an old one left in memory would outlive a sign-out.
    fallback.write(name, value.takeUnless { kept })
  }

  private fun open(): Keyring? =
    try {
      Keyring.create()
    } catch (e: BackendNotSupportedException) {
      log("this machine has no credential store: ${e.message}")
      null
    }
}
