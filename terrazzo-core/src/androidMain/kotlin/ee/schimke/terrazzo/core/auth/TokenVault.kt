package ee.schimke.terrazzo.core.auth

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.terrazzo.core.di.AppScope
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Persists each HA instance's refresh token, encrypted, and carries them all to a new phone
 * (zero-tap sign-in restoration, issue #1595).
 *
 * - **On this device** the tokens are AES-256-GCM ciphertext under an AndroidKeyStore key
 *   ([KEY_ALIAS], hardware-backed on most phones), in `noBackupFilesDir` ([TOKENS_FILE_NAME]). That
 *   is never backed up or transferred, and the Keystore key never leaves the device.
 * - **For a new phone** they are escrowed in Credential Manager's Restore Credentials
 *   ([RestoreKeyEscrow]): the restore key's `largeBlob`, which Play services backs up end-to-end
 *   encrypted (or moves device to device) apart from the app's backup. Every change to the tokens
 *   rewrites it; signing out of everything deletes it.
 *
 * On a restored phone the app's backup brings back which instance it used, but no tokens. The first
 * read that finds none recovers them from the escrow, once per install
 * ([RESTORE_CHECKED_FILE_NAME]), and stores them under this device's Keystore, so the app is signed
 * in to every instance with no taps. With nothing escrowed (no Play services or one older than
 * 26.43, or the app was uninstalled, which deletes its restore key) the user signs in again, with
 * the restored instance and dashboards kept.
 *
 * A restored sign-in is only taken on a phone with a screen lock
 * ([KeyguardManager.isDeviceSecure]): restoring needs no user verification, so without a lock,
 * whoever holds the phone would control the home. Without one, the escrow stays unread (setup may
 * add the lock later), and Home Assistant's own sign-in is the step-up; signing in or out there
 * settles it, without the old phone's instances.
 *
 * The restored refresh token is the old phone's own: Home Assistant can't rotate one, so both
 * phones share that session until one signs out.
 *
 * Access token: short-lived, kept in memory only. Refresh token: long-lived, encrypted here, used
 * to mint fresh access tokens via [HaAuthService].
 *
 * One slot per HA instance (keyed by `instanceId`), so a user with multiple HA installs gets
 * independent credentials; all of them restore together.
 */
@SingleIn(AppScope::class)
class TokenVault(
  private val context: Context,
  private val escrow: RestoreKeyEscrow,
  private val deviceSecure: () -> Boolean = { context.isDeviceSecure() },
) {

  @Inject constructor(context: Context) : this(context, CredentialManagerRestoreKeyEscrow(context))

  private val mutex = Mutex()
  private val json = Json { ignoreUnknownKeys = true }
  private val random = SecureRandom()

  /** Whether this process already retried an escrow that hadn't succeeded ([escrowedFile]). */
  private var escrowRetried = false

  /** Whether this process already retried a failed escrow deletion ([clearPendingFile]). */
  private var clearRetried = false

  private val noBackupDir: File
    get() = context.applicationContext.noBackupFilesDir

  private val tokensFile: File
    get() = File(noBackupDir, TOKENS_FILE_NAME)

  /** Present once the current tokens are escrowed; missing means an escrow is owed. */
  private val escrowedFile: File
    get() = File(noBackupDir, ESCROWED_FILE_NAME)

  /** Present while the escrow of a signed-out user still has to be deleted. */
  private val clearPendingFile: File
    get() = File(noBackupDir, CLEAR_PENDING_FILE_NAME)

  /** Present once this install looked in the escrow for a restored sign-in. */
  private val restoreCheckedFile: File
    get() = File(noBackupDir, RESTORE_CHECKED_FILE_NAME)

  suspend fun put(instanceId: String, refreshToken: String): Unit = locked {
    // A sign-in on a restored phone before any read: bring the restored instances in first, or the
    // escrow below would replace them with this one alone.
    restoreLocked(signingIn = true)
    val (iv, ciphertext) = seal(instanceId, refreshToken.toByteArray(Charsets.UTF_8))
    updateLocked(removed = { it.remove(instanceId) }) { entries ->
      val current = entries[instanceId] ?: VaultEntry()
      entries[instanceId] = current.copy(ciphertext = ciphertext.base64(), iv = iv.base64())
    }
    escrowLocked()
  }

  /**
   * The refresh token stored for [instanceId], or null when there is none, so the caller signs in
   * again.
   *
   * On a restored phone this is where the escrowed tokens are recovered (see the class doc). A
   * token that can't be decrypted (a Keystore key the OS dropped) reads as null and its slot is
   * cleared ([isUnreadableCiphertext]).
   */
  suspend fun get(instanceId: String): String? = locked {
    var entry = readLocked().entries[instanceId]
    if (entry?.ciphertext == null && restoreLocked().isNotEmpty()) {
      entry = readLocked().entries[instanceId]
    }
    val ciphertext = entry?.ciphertext ?: return@locked null
    val iv = entry.iv ?: return@locked null
    try {
      open(instanceId, iv.fromBase64(), ciphertext.fromBase64()).toString(Charsets.UTF_8).also {
        // A signed-in read whose tokens aren't escrowed yet (it failed at sign-in, or they were
        // just
        // restored) escrows them, once per process, so a token that is never rotated still reaches
        // the next phone.
        if (!escrowRetried && !escrowedFile.exists()) {
          escrowRetried = true
          escrowLocked()
        }
      }
    } catch (e: Exception) {
      if (!e.isUnreadableCiphertext()) throw e
      Log.w(TAG, "Stored refresh token can't be decrypted on this install; signing in again", e)
      clearLocked(instanceId)
      null
    }
  }

  suspend fun clear(instanceId: String): Unit = locked { clearLocked(instanceId) }

  /**
   * Recovers the escrowed tokens now, rather than on the first read: for the restore's
   * `BackupAgent.onRestoreFinished`, so a restored phone is signed in before the app is first
   * opened. The instances restored: none when this install already looked.
   */
  suspend fun restore(): Set<String> = locked { restoreLocked() }

  /**
   * Records the OAuth `client_id` [instanceId]'s refresh token was issued to, when it isn't the
   * app's own ([HaAuthService.CLIENT_ID]): a password sign-in ([HaAuthService.passwordLogin]) signs
   * in as the server's own frontend. Home Assistant only refreshes a token for the client it was
   * issued to, so it is escrowed with the token. Not a secret, so kept in the clear.
   */
  suspend fun putClientId(instanceId: String, clientId: String): Unit = locked {
    updateLocked { entries ->
      val current = entries[instanceId] ?: VaultEntry()
      entries[instanceId] = current.copy(clientId = clientId)
    }
    escrowLocked()
  }

  /** The `client_id` to refresh [instanceId]'s token with: [putClientId]'s, else the app's own. */
  suspend fun clientId(instanceId: String): String = locked {
    readLocked().entries[instanceId]?.clientId ?: HaAuthService.CLIENT_ID
  }

  private suspend fun <T> locked(block: suspend () -> T): T = mutex.withLock {
    withContext(Dispatchers.IO) {
      migrateLegacyLocked()
      retryClearLocked()
      block()
    }
  }

  /**
   * Signed out of everything while the escrow couldn't be deleted: tries again, once per process,
   * as no signed-in read will. Until it works, a restored phone would sign the user back in.
   */
  private suspend fun retryClearLocked() {
    if (clearRetried || !clearPendingFile.exists()) return
    clearRetried = true
    if (readLocked().entries.values.any { it.ciphertext != null }) return
    if (escrow.clear()) clearPendingFile.delete()
  }

  private suspend fun clearLocked(instanceId: String) {
    // Before this install has read the escrow, it may still hold this instance: remember the
    // sign-out, so that reading it later doesn't sign the user back in.
    val unread = !restoreCheckedFile.exists()
    val left =
      updateLocked(removed = { if (unread) it.add(instanceId) }) { entries ->
        entries.remove(instanceId)
      }
    // The last sign-in gone: owe the escrow's deletion before anything can suspend, so a sign-out
    // cancelled from here on still deletes it on a later launch. (Unread, the escrow is the old
    // phone's: the tombstone above covers it.)
    if (!unread && left.entries.values.none { it.ciphertext != null }) {
      clearPendingFile.createNewFile()
    }
    // Rewrites the escrow without this instance; signed out of everything, deletes it, so a later
    // restore doesn't sign the user back in.
    escrowLocked()
  }

  /**
   * Recovers the escrowed tokens, the first time this install asks (a restored phone has no
   * [restoreCheckedFile], as `noBackupFilesDir` isn't restored). Instances this device already has
   * a token for keep it. The instances restored.
   *
   * Without a screen lock nothing is restored (see the class doc). [signingIn]: the user is signing
   * in or out on this phone, which settles the restore without the old phone's instances; otherwise
   * a later read asks again.
   */
  private suspend fun restoreLocked(signingIn: Boolean = false): Set<String> {
    if (restoreCheckedFile.exists()) return emptySet()
    if (!deviceSecure()) {
      if (!signingIn) {
        Log.i(TAG, "No screen lock: the restored sign-in waits for one, or a new sign-in")
        return emptySet()
      }
      Log.i(TAG, "No screen lock: signed in again without the restored sign-in")
      restoreCheckedFile.createNewFile()
      // Nothing restored: what was signed out of before is done with.
      if (readLocked().removed.isNotEmpty()) updateLocked(removed = { it.clear() }) {}
      return emptySet()
    }
    val restored =
      when (val recovery = escrow.recover()) {
        // Maybe Play services isn't ready yet: ask again on a later read.
        RestoreKeyEscrow.Recovery.Unavailable -> return emptySet()
        RestoreKeyEscrow.Recovery.None -> {
          Log.i(TAG, "No sign-in escrowed for this install; signing in again")
          emptyMap()
        }
        is RestoreKeyEscrow.Recovery.Found -> decodeEscrow(recovery.payload)
      }
    val imported = mutableSetOf<String>()
    val signedOut = readLocked().removed
    if (restored.isNotEmpty() || signedOut.isNotEmpty()) {
      // Once read, the escrow is rewritten from this install's tokens: the sign-outs are done with.
      updateLocked(removed = { it.clear() }) { entries ->
        for ((instanceId, escrowed) in restored) {
          // Signed in here already, or signed out here before the escrow could be read.
          if (entries[instanceId]?.ciphertext != null || instanceId in signedOut) continue
          val (iv, ciphertext) = seal(instanceId, escrowed.refreshToken.toByteArray(Charsets.UTF_8))
          entries[instanceId] =
            VaultEntry(
              ciphertext = ciphertext.base64(),
              iv = iv.base64(),
              clientId = escrowed.clientId ?: entries[instanceId]?.clientId,
            )
          imported += instanceId
        }
      }
      Log.i(TAG, "Restored the sign-in to ${imported.size} instance(s) from the restore credential")
    }
    restoreCheckedFile.createNewFile()
    // The escrow still holds what was signed out of: rewrite it now, not at the next change.
    if (signedOut.isNotEmpty()) escrowLocked()
    return imported
  }

  private fun decodeEscrow(payload: ByteArray): Map<String, EscrowedToken> =
    try {
      json.decodeFromString(EscrowPayload.serializer(), payload.decodeToString()).instances
    } catch (e: IllegalArgumentException) {
      Log.w(TAG, "The escrowed sign-in can't be read; signing in again", e)
      emptyMap()
    }

  /**
   * Escrows every token this device holds, replacing what was escrowed; with none, deletes the
   * escrow. Records in [escrowedFile] whether that worked.
   */
  private suspend fun escrowLocked() {
    if (!restoreCheckedFile.exists()) {
      // This install hasn't read the escrow yet: on a restored phone it holds instances this one
      // doesn't have, so replacing it now would lose them. Read it first; if it still can't be
      // read, owe the escrow, and a later signed-in read merges and escrows.
      restoreLocked(signingIn = true)
      if (!restoreCheckedFile.exists()) {
        escrowedFile.delete()
        Log.i(TAG, "Escrow deferred until the restored sign-in can be read")
        return
      }
    }
    val instances = mutableMapOf<String, EscrowedToken>()
    for ((instanceId, entry) in readLocked().entries) {
      val ciphertext = entry.ciphertext ?: continue
      val iv = entry.iv ?: continue
      val token =
        try {
          open(instanceId, iv.fromBase64(), ciphertext.fromBase64()).toString(Charsets.UTF_8)
        } catch (e: Exception) {
          if (!e.isUnreadableCiphertext()) throw e
          continue
        }
      instances[instanceId] = EscrowedToken(token, entry.clientId)
    }
    if (instances.isEmpty()) {
      escrowedFile.delete()
      // Owed until the provider says it is done: a sign-out cancelled mid-call still retries.
      clearPendingFile.createNewFile()
      if (escrow.clear()) clearPendingFile.delete()
      return
    }
    val payload =
      json.encodeToString(EscrowPayload.serializer(), EscrowPayload(instances)).toByteArray()
    val stored =
      if (payload.size > RestoreKeyEscrow.MAX_PAYLOAD_BYTES) {
        Log.w(TAG, "${instances.size} sign-ins are too many to escrow (${payload.size} bytes)")
        false
      } else {
        escrow.store(payload)
      }
    if (stored) {
      escrowedFile.createNewFile()
      // The new payload replaced the one a failed deletion left.
      clearPendingFile.delete()
    } else {
      escrowedFile.delete()
    }
  }

  private fun readLocked(): VaultData {
    val file = tokensFile
    if (!file.exists()) return VaultData()
    // An I/O error propagates: reading it as an empty vault would sign the user out, and the next
    // update would write that empty map over a file that may read fine on a retry. Only content
    // that can't be parsed (a SerializationException is an IllegalArgumentException) is
    // unrecoverable, and reads as empty.
    val text = AtomicFile(file).readFully().toString(Charsets.UTF_8)
    return try {
      json.decodeFromString(VaultData.serializer(), text)
    } catch (e: IllegalArgumentException) {
      Log.w(TAG, "Token vault can't be parsed; starting empty", e)
      VaultData()
    }
  }

  private fun updateLocked(
    removed: (MutableSet<String>) -> Unit = {},
    transform: (MutableMap<String, VaultEntry>) -> Unit,
  ): VaultData {
    val current = readLocked()
    val updated = current.entries.toMutableMap()
    transform(updated)
    val updatedRemoved = current.removed.toMutableSet()
    removed(updatedRemoved)
    // The escrow no longer matches until escrowLocked says so: if the process dies first, the next
    // signed-in read sees the marker missing and escrows again.
    escrowedFile.delete()
    return VaultData(updated, updatedRemoved).also(::writeLocked)
  }

  private fun writeLocked(data: VaultData) {
    writeAtomically(tokensFile, json.encodeToString(VaultData.serializer(), data))
  }

  private fun writeAtomically(file: File, text: String) {
    file.parentFile?.mkdirs()
    val atomic = AtomicFile(file)
    val stream = atomic.startWrite()
    try {
      stream.write(text.toByteArray(Charsets.UTF_8))
      atomic.finishWrite(stream)
    } catch (t: Throwable) {
      atomic.failWrite(stream)
      throw t
    }
  }

  /**
   * Moves tokens from an older layout into [tokensFile], re-encrypted, and deletes the old files:
   * - the data-key vault: tokens under a random data key in `filesDir` (so backed up), the key
   *   wrapped by the Keystore in `noBackupFilesDir` and, for a new phone, kept in the restore key's
   *   `user.id`;
   * - before it, tokens under the Keystore key in a JSON file in `noBackupFilesDir`;
   * - before that, a DataStore.
   *
   * A token that can't be decrypted (a restored data-key vault, whose key stayed on the old phone)
   * is dropped, so that instance signs in again. The migrated tokens are escrowed in the new form.
   */
  private suspend fun migrateLegacyLocked() {
    val dekVault = File(context.applicationContext.filesDir, DEK_VAULT_FILE_NAME)
    val dekFile = File(noBackupDir, DEK_FILE_NAME)
    val dekEscrowed = File(noBackupDir, DEK_ESCROWED_FILE_NAME)
    val legacyJson = File(noBackupDir, LEGACY_VAULT_FILE_NAME)
    val legacyStore =
      File(context.applicationContext.filesDir, "datastore/$LEGACY_STORE_NAME.preferences_pb")
    val old = listOf(dekVault, dekFile, dekEscrowed, legacyJson, legacyStore)
    if (old.none { it.exists() }) return
    if (tokensFile.exists()) {
      // Already migrated: the old files hold nothing newer.
      old.forEach { it.delete() }
      return
    }
    val legacy: Map<String, LegacyToken> =
      when {
        dekVault.exists() -> readDekVault(dekVault, dekFile)
        legacyJson.exists() -> readKeystoreVault(legacyJson)
        legacyStore.exists() -> readKeystoreEntries(readLegacyDataStore(legacyStore))
        else -> emptyMap()
      }
    val entries = legacy.mapValues { (instanceId, token) ->
      val refresh = token.refreshToken
      if (refresh == null) {
        VaultEntry(clientId = token.clientId)
      } else {
        val (iv, ciphertext) = seal(instanceId, refresh)
        VaultEntry(ciphertext.base64(), iv.base64(), token.clientId)
      }
    }
    writeLocked(VaultData(entries))
    old.forEach { it.delete() }
    if (entries.values.any { it.ciphertext != null }) {
      // This install already held a sign-in: it isn't a restored phone.
      restoreCheckedFile.createNewFile()
      escrowLocked()
    }
  }

  private class LegacyToken(val refreshToken: ByteArray?, val clientId: String?)

  /** The data-key vault's tokens, or none where the wrapped data key is gone or unreadable. */
  private fun readDekVault(vault: File, dekFile: File): Map<String, LegacyToken> {
    val data = readLegacyJson(vault)
    val dataKey: SecretKey? =
      try {
        if (!dekFile.exists()) {
          null
        } else {
          val wrapped =
            json.decodeFromString(
              WrappedKey.serializer(),
              AtomicFile(dekFile).readFully().decodeToString(),
            )
          SecretKeySpec(
            keystoreDecrypt(null, wrapped.iv.fromBase64(), wrapped.ciphertext.fromBase64()),
            KeyProperties.KEY_ALGORITHM_AES,
          )
        }
      } catch (e: Exception) {
        if (!e.isUnreadableCiphertext()) throw e
        null
      }
    if (dataKey == null) Log.w(TAG, "The old token vault's key isn't on this install")
    return data.entries.mapValues { (instanceId, entry) ->
      val token =
        if (dataKey == null || entry.ciphertext == null || entry.iv == null) {
          null
        } else {
          decryptOrNull {
            decrypt(dataKey, instanceId, entry.iv.fromBase64(), entry.ciphertext.fromBase64())
          }
        }
      LegacyToken(token, entry.clientId)
    }
  }

  /** Tokens under the Keystore key, with no AAD, as the first JSON vault and the DataStore held. */
  private fun readKeystoreVault(file: File): Map<String, LegacyToken> =
    readKeystoreEntries(readLegacyJson(file))

  private fun readKeystoreEntries(data: VaultData): Map<String, LegacyToken> =
    data.entries.mapValues { (_, entry) ->
      val token =
        if (entry.ciphertext == null || entry.iv == null) {
          null
        } else {
          decryptOrNull {
            keystoreDecrypt(null, entry.iv.fromBase64(), entry.ciphertext.fromBase64())
          }
        }
      LegacyToken(token, entry.clientId)
    }

  private inline fun decryptOrNull(block: () -> ByteArray): ByteArray? =
    try {
      block()
    } catch (e: Exception) {
      if (!e.isUnreadableCiphertext()) throw e
      Log.w(TAG, "A legacy refresh token can't be decrypted; signing in again", e)
      null
    }

  private fun readLegacyJson(file: File): VaultData =
    try {
      json.decodeFromString(VaultData.serializer(), AtomicFile(file).readFully().decodeToString())
    } catch (e: IllegalArgumentException) {
      Log.w(TAG, "Legacy token vault can't be parsed; starting empty", e)
      VaultData()
    }

  private suspend fun readLegacyDataStore(legacyFile: File): VaultData {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    return try {
      val store = PreferenceDataStoreFactory.create(scope = scope) { legacyFile }
      val prefs = store.data.first().asMap()
      val entries = mutableMapOf<String, VaultEntry>()
      for ((key, value) in prefs) {
        val str = value as? String ?: continue
        when {
          key.name.startsWith("refresh.") && key.name.endsWith(".iv") -> {
            val id = key.name.removePrefix("refresh.").removeSuffix(".iv")
            entries[id] = (entries[id] ?: VaultEntry()).copy(iv = str)
          }
          key.name.startsWith("refresh.") -> {
            val id = key.name.removePrefix("refresh.")
            entries[id] = (entries[id] ?: VaultEntry()).copy(ciphertext = str)
          }
          key.name.startsWith("client.") -> {
            val id = key.name.removePrefix("client.")
            entries[id] = (entries[id] ?: VaultEntry()).copy(clientId = str)
          }
        }
      }
      VaultData(entries)
    } finally {
      scope.cancel()
    }
  }

  /**
   * AES-GCM under the Keystore key, bound to [instanceId] so a token can't be moved to another
   * slot.
   */
  private fun seal(instanceId: String, plaintext: ByteArray): Pair<ByteArray, ByteArray> {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey())
    cipher.updateAAD(instanceId.toByteArray(Charsets.UTF_8))
    val ciphertext = cipher.doFinal(plaintext)
    return cipher.iv to ciphertext
  }

  private fun open(instanceId: String, iv: ByteArray, ciphertext: ByteArray): ByteArray =
    keystoreDecrypt(instanceId, iv, ciphertext)

  private fun keystoreDecrypt(aad: String?, iv: ByteArray, ciphertext: ByteArray): ByteArray =
    decrypt(getOrCreateKeystoreKey(), aad, iv, ciphertext)

  private fun decrypt(
    key: SecretKey,
    aad: String?,
    iv: ByteArray,
    ciphertext: ByteArray,
  ): ByteArray {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
    if (aad != null) cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
    return cipher.doFinal(ciphertext)
  }

  private fun getOrCreateKeystoreKey(): SecretKey {
    val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    keystore.getKey(KEY_ALIAS, null)?.let {
      return it as SecretKey
    }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build(),
    )
    return generator.generateKey()
  }

  /** What the escrow holds: every instance's refresh token, and its `client_id` when not ours. */
  @Serializable
  private data class EscrowPayload(val instances: Map<String, EscrowedToken> = emptyMap())

  @Serializable
  private data class EscrowedToken(val refreshToken: String, val clientId: String? = null)

  @Serializable private data class WrappedKey(val iv: String, val ciphertext: String)

  /**
   * [removed]: instances signed out of before this install could read the escrow, which may still
   * hold them; dropped once it is read.
   */
  @Serializable
  private data class VaultData(
    val entries: Map<String, VaultEntry> = emptyMap(),
    val removed: Set<String> = emptySet(),
  )

  @Serializable
  private data class VaultEntry(
    val ciphertext: String? = null,
    val iv: String? = null,
    val clientId: String? = null,
  )

  private companion object {
    const val TAG = "TokenVault"
    const val KEYSTORE = "AndroidKeyStore"
    const val KEY_ALIAS = "terrazzo-token-vault-v1"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val GCM_TAG_BITS = 128

    /** In `noBackupFilesDir`: the tokens, under the Keystore key. */
    const val TOKENS_FILE_NAME = "terrazzo_tokens.json"

    /** In `noBackupFilesDir`: marks [TOKENS_FILE_NAME]'s tokens as escrowed. */
    const val ESCROWED_FILE_NAME = "terrazzo_tokens.escrowed"

    /** In `noBackupFilesDir`: the escrow still has to be deleted (signed out of everything). */
    const val CLEAR_PENDING_FILE_NAME = "terrazzo_tokens.escrow_clear_pending"

    /** In `noBackupFilesDir`: this install already looked for an escrowed sign-in. */
    const val RESTORE_CHECKED_FILE_NAME = "terrazzo_tokens.restore_checked"

    /** In `filesDir`: the data-key vault, before the tokens moved to the escrow. */
    const val DEK_VAULT_FILE_NAME = "terrazzo_token_vault_backup.json"

    /** In `noBackupFilesDir`: the data-key vault's key, wrapped by the Keystore key. */
    const val DEK_FILE_NAME = "terrazzo_vault_dek.json"
    const val DEK_ESCROWED_FILE_NAME = "terrazzo_vault_dek.escrowed"

    /** In `noBackupFilesDir`: tokens under the Keystore key, before the data key existed. */
    const val LEGACY_VAULT_FILE_NAME = "terrazzo_token_vault.json"
    const val LEGACY_STORE_NAME = "terrazzo_token_vault"

    fun Context.isDeviceSecure(): Boolean =
      getSystemService(KeyguardManager::class.java)?.isDeviceSecure ?: false

    fun ByteArray.base64(): String = Base64.encodeToString(this, Base64.NO_WRAP)

    fun String.fromBase64(): ByteArray = Base64.decode(this, Base64.NO_WRAP)
  }
}
