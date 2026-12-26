package ee.schimke.ha.embed

/**
 * Where the library keeps what it may lose: templates and card designs, so an app opens on them
 * before the network answers. Nothing from the home is written here.
 */
interface HomeStorage {
  suspend fun read(name: String): ByteArray?

  suspend fun write(name: String, bytes: ByteArray)
}

/**
 * Where the library keeps the sign-in: encrypted by a key the operating system holds, or in its own
 * credential store. Text by [name][read]; writing null removes it.
 */
interface SecretStore {
  suspend fun read(name: String): String?

  suspend fun write(name: String, value: String?)
}

/** Keeps nothing past the process: for tests, and for a host with nowhere to keep a secret. */
class InMemorySecretStore : SecretStore {
  private val values = mutableMapOf<String, String>()

  override suspend fun read(name: String): String? = values[name]

  override suspend fun write(name: String, value: String?) {
    if (value == null) values.remove(name) else values[name] = value
  }
}

class InMemoryHomeStorage : HomeStorage {
  private val values = mutableMapOf<String, ByteArray>()

  override suspend fun read(name: String): ByteArray? = values[name]

  override suspend fun write(name: String, bytes: ByteArray) {
    values[name] = bytes
  }
}
