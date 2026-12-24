package ee.schimke.terrazzo.car

import android.security.keystore.KeyGenParameterSpec
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Date
import java.util.Enumeration
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Robolectric has no AndroidKeyStore: enough of one for the app's sign-ins to be kept. */
internal object InMemoryAndroidKeyStore {
  val keys = ConcurrentHashMap<String, SecretKey>()

  fun install() {
    keys.clear()
    if (Security.getProvider("AndroidKeyStore") != null) return
    Security.addProvider(
      object : Provider("AndroidKeyStore", 1.0, "In-memory AndroidKeyStore for Robolectric") {
        init {
          put("KeyStore.AndroidKeyStore", StoreSpi::class.java.name)
          put("KeyGenerator.AES", AesGeneratorSpi::class.java.name)
        }
      },
    )
  }

  class StoreSpi : KeyStoreSpi() {
    override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]

    override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null

    override fun engineGetCertificate(alias: String): Certificate? = null

    override fun engineGetCreationDate(alias: String): Date? = keys[alias]?.let { Date() }

    override fun engineSetKeyEntry(
      alias: String,
      key: Key,
      password: CharArray?,
      chain: Array<Certificate>?,
    ) {
      keys[alias] = key as SecretKey
    }

    override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<Certificate>?) = Unit

    override fun engineSetCertificateEntry(alias: String, cert: Certificate) = Unit

    override fun engineDeleteEntry(alias: String) {
      keys.remove(alias)
    }

    override fun engineAliases(): Enumeration<String> = keys.keys()

    override fun engineContainsAlias(alias: String): Boolean = keys.containsKey(alias)

    override fun engineSize(): Int = keys.size

    override fun engineIsKeyEntry(alias: String): Boolean = keys.containsKey(alias)

    override fun engineIsCertificateEntry(alias: String): Boolean = false

    override fun engineGetCertificateAlias(cert: Certificate): String? = null

    override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit

    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
  }

  class AesGeneratorSpi : KeyGeneratorSpi() {
    private var alias: String = "default"
    private var keyBits: Int = 256
    private var random: SecureRandom = SecureRandom()

    override fun engineInit(random: SecureRandom) {
      this.random = random
    }

    override fun engineInit(params: AlgorithmParameterSpec, random: SecureRandom?) {
      if (random != null) this.random = random
      if (params is KeyGenParameterSpec) {
        alias = params.keystoreAlias
        if (params.keySize > 0) keyBits = params.keySize
      }
    }

    override fun engineInit(keysize: Int, random: SecureRandom?) {
      if (keysize > 0) keyBits = keysize
      if (random != null) this.random = random
    }

    override fun engineGenerateKey(): SecretKey {
      val bytes = ByteArray(keyBits / 8).also(random::nextBytes)
      return SecretKeySpec(bytes, "AES").also { keys[alias] = it }
    }
  }
}
