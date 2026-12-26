package ee.schimke.ha.embed

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Text encrypted by a key that stays in the Android Keystore. What it writes is no use on another
 * phone: restored from a backup there, it reads as nothing, and the app asks to sign in.
 */
class KeystoreSecretStore(context: Context, private val name: String) : SecretStore {
  private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

  override suspend fun read(name: String): String? =
    withContext(Dispatchers.IO) {
      val kept = preferences.getString(name, null) ?: return@withContext null
      try {
        val bytes = Base64.decode(kept, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(name.encodeToByteArray())
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
      } catch (_: GeneralSecurityException) {
        null
      } catch (_: IllegalArgumentException) {
        null
      }
    }

  override suspend fun write(name: String, value: String?) {
    withContext(Dispatchers.IO) {
      val editor = preferences.edit()
      if (value == null) editor.remove(name)
      else {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(name.encodeToByteArray())
        val bytes = cipher.iv + cipher.doFinal(value.encodeToByteArray())
        editor.putString(name, Base64.encodeToString(bytes, Base64.NO_WRAP))
      }
      // On disk before this returns: the browser opens next, and the system may end the app.
      editor.commit()
    }
  }

  @Synchronized
  private fun key(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getKey(name, null) as? SecretKey)?.let {
      return it
    }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
      .apply {
        init(
          KeyGenParameterSpec.Builder(
              name,
              KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build(),
        )
      }
      .generateKey()
  }

  private companion object {
    const val KEYSTORE = "AndroidKeyStore"
    const val CIPHER = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
    const val TAG_BITS = 128
  }
}
