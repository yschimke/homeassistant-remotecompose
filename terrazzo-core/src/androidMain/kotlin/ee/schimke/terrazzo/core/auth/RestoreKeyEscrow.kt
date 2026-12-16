package ee.schimke.terrazzo.core.auth

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.RestoreCredential
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.restorecredential.E2eeUnavailableException
import java.io.File
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Carries [TokenVault]'s sign-in to a new phone, so a restored app is already signed in (Google
 * Play's zero-tap sign-in restoration, issue #1595).
 *
 * The payload is the vault's refresh tokens. It travels only through the escrow, end-to-end
 * encrypted by Play services, never in the app's backup.
 */
interface RestoreKeyEscrow {

  /**
   * Escrows [payload] (at most [MAX_PAYLOAD_BYTES]), replacing what was escrowed before. False when
   * it can't.
   */
  suspend fun store(payload: ByteArray): Boolean

  /** The escrowed payload, read back on a restored phone. */
  suspend fun recover(): Recovery

  /**
   * Forgets the escrowed payload, so a signed-out user isn't signed back in by a later restore.
   * False when it can't: call it again later.
   */
  suspend fun clear(): Boolean

  sealed interface Recovery {
    /** The payload [store] escrowed. */
    class Found(val payload: ByteArray) : Recovery

    /**
     * Nothing is escrowed: none was stored, it was cleared, the app was uninstalled, or the phone
     * can't escrow (no Play services, or one older than 26.43).
     */
    data object None : Recovery

    /** Credential Manager couldn't answer (a transient error). Try again later. */
    data object Unavailable : Recovery
  }

  /** No escrow: the sign-in stays on this device, and a restored phone signs in again. */
  object Disabled : RestoreKeyEscrow {
    override suspend fun store(payload: ByteArray): Boolean = false

    override suspend fun recover(): Recovery = Recovery.None

    override suspend fun clear(): Boolean = true
  }

  companion object {
    /** A restore key's `largeBlob` holds at most 16 KiB. */
    const val MAX_PAYLOAD_BYTES = 16 * 1024
  }
}

/**
 * [RestoreKeyEscrow] on Credential Manager's Restore Credentials, in the restore key's WebAuthn
 * `largeBlob` (the guide's "store session tokens" path:
 * https://developer.android.com/identity/sign-in/restore-credentials-implementation#store-metadata-largeblob).
 *
 * A restore key is a WebAuthn key pair that Play services keeps for this package and signing
 * certificate, backs up end-to-end encrypted (or moves device to device), and returns to the same
 * app on a new phone. With Play services 26.43 or later it carries up to 16 KiB of the app's own
 * data. Nothing here talks to a server, as the guide allows for an app without a WebAuthn backend:
 * each challenge is random, and nobody checks the signature.
 *
 * - [store] creates the key once per install, asking for `largeBlob` support, then writes the
 *   payload with a `GetRestoreCredentialOption` carrying `largeBlob.write`.
 * - [recover] reads it back with `largeBlob.read`. That read is the "restore key retrieval" Play
 *   checks for.
 * - [clear] deletes the key, and its payload with it.
 *
 * Credential Manager deletes the key when the app is uninstalled, so a reinstall on the same phone
 * signs in again rather than restoring silently. On a Play services older than 26.43 the key is
 * made without `largeBlob`: [store] answers false and a new phone signs in again.
 */
class CredentialManagerRestoreKeyEscrow(
  context: Context,
  /** Play services' Credential Manager unless given; tests pass a fake authenticator. */
  manager: CredentialManager? = null,
) : RestoreKeyEscrow {

  private val context = context.applicationContext
  private val credentialManager by lazy { manager ?: CredentialManager.create(this.context) }
  private val json = Json { ignoreUnknownKeys = true }
  private val random = SecureRandom()

  /** Present once this install created a restore key that holds a `largeBlob`. */
  private val keyFile: File
    get() = File(context.noBackupFilesDir, KEY_FILE_NAME)

  /** Play services answered without `largeBlob` support in this process: don't ask again. */
  @Volatile private var largeBlobUnsupported = false

  override suspend fun store(payload: ByteArray): Boolean {
    require(payload.size <= RestoreKeyEscrow.MAX_PAYLOAD_BYTES) {
      "The payload is ${payload.size} bytes, more than a largeBlob holds"
    }
    if (largeBlobUnsupported) return false
    return try {
      if (!keyFile.exists() && !createKey()) return false
      try {
        write(payload)
      } catch (_: NoCredentialException) {
        // The key went (cleared elsewhere, say), though this install made one. Make it again.
        keyFile.delete()
        createKey() && write(payload)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // No Play services, or a transient failure. The vault still works on this device; the next
      // sign-in or signed-in launch tries again.
      Log.w(TAG, "Can't escrow the sign-in; a restored phone will sign in again", e)
      false
    }
  }

  /**
   * Creates the app's restore key (replacing any other, as there is one per app), asking for
   * `largeBlob` support. True when the key can hold a payload.
   */
  private suspend fun createKey(): Boolean {
    val requestJson = createRequestJson()
    val response =
      try {
        credentialManager.createCredential(
          context,
          CreateRestoreCredentialRequest(requestJson, isCloudBackupEnabled = true),
        )
      } catch (_: E2eeUnavailableException) {
        // No screen lock, so no end-to-end encrypted cloud backup. Device-to-device transfer is
        // always end-to-end, so escrow for that alone.
        credentialManager.createCredential(
          context,
          CreateRestoreCredentialRequest(requestJson, isCloudBackupEnabled = false),
        )
      }
    val supported =
      (response as? CreateRestoreCredentialResponse)?.let {
        extensionResult(it.responseJson, "supported")
      } == true
    if (!supported) {
      largeBlobUnsupported = true
      Log.w(TAG, "Play services can't hold a sign-in in the restore key (largeBlob needs 26.43)")
      return false
    }
    keyFile.createNewFile()
    return true
  }

  /** Writes [payload] into the key's `largeBlob`. True when Play services says it was written. */
  private suspend fun write(payload: ByteArray): Boolean {
    val requestJson = buildJsonObject {
      put("challenge", randomBase64Url())
      put("rpId", RP_ID)
      put("userVerification", "discouraged")
      putJsonObject("extensions") {
        putJsonObject("largeBlob") { put("write", toBase64Url(payload)) }
      }
    }
      .toString()
    val credential = restoreCredential(requestJson)
    val written = extensionResult(credential.authenticationResponseJson, "written") == true
    if (!written) {
      // Our key, but Play services won't write to it: make a new one next time.
      keyFile.delete()
      Log.w(TAG, "Play services didn't write the sign-in to the restore key")
    }
    return written
  }

  override suspend fun recover(): RestoreKeyEscrow.Recovery {
    val requestJson = buildJsonObject {
      put("challenge", randomBase64Url())
      put("rpId", RP_ID)
      putJsonArray("allowCredentials") {}
      put("userVerification", "discouraged")
      putJsonObject("extensions") { putJsonObject("largeBlob") { put("read", true) } }
    }
      .toString()
    return try {
      val credential = restoreCredential(requestJson)
      val blob =
        extensionResults(credential.authenticationResponseJson)
          ?.get("largeBlob")
          ?.jsonObject
          ?.get("blob")
          ?.jsonPrimitive
          ?.contentOrNull
          ?.let(::fromBase64Url)
      if (blob == null || blob.isEmpty()) {
        // A key from an older Terrazzo (which kept a vault key in user.id), or one made on a Play
        // services without largeBlob.
        Log.i(TAG, "The restore credential holds no sign-in")
        RestoreKeyEscrow.Recovery.None
      } else {
        RestoreKeyEscrow.Recovery.Found(blob)
      }
    } catch (_: NoCredentialException) {
      RestoreKeyEscrow.Recovery.None
    } catch (_: GetCredentialProviderConfigurationException) {
      // No Play services, or one too old for Restore Credentials: nothing will ever be escrowed.
      RestoreKeyEscrow.Recovery.None
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Can't read the restore credential", e)
      RestoreKeyEscrow.Recovery.Unavailable
    }
  }

  override suspend fun clear(): Boolean {
    keyFile.delete()
    // The guide's dual clear: the provider's session state, then the restore key, which a plain
    // clear leaves in place. Each on its own, so one failing doesn't skip the other. Only the
    // restore key holds the payload.
    clearState(ClearCredentialStateRequest())
    return clearState(
      ClearCredentialStateRequest(ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL),
    )
  }

  /**
   * Bounded by [CLEAR_TIMEOUT_MS]: [TokenVault] signs out under its lock, so a provider that never
   * answers would otherwise hold up every token read. (Robolectric's framework provider never
   * answers the plain clear.) Unanswered counts as not cleared, and [TokenVault] tries again.
   */
  private suspend fun clearState(request: ClearCredentialStateRequest): Boolean =
    try {
      withTimeoutOrNull(CLEAR_TIMEOUT_MS) { credentialManager.clearCredentialState(request) }
        ?.let { true }
        ?: false.also { Log.w(TAG, "No answer to the clear (${request.requestType})") }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Can't clear the credential state (${request.requestType})", e)
      false
    }

  private suspend fun restoreCredential(requestJson: String): RestoreCredential {
    val response =
      credentialManager.getCredential(
        context,
        GetCredentialRequest(listOf(GetRestoreCredentialOption(requestJson))),
      )
    return response.credential as? RestoreCredential
      ?: throw IllegalStateException("Not a restore credential: ${response.credential.type}")
  }

  private fun extensionResults(responseJson: String): JsonObject? =
    json.parseToJsonElement(responseJson).jsonObject["clientExtensionResults"]?.jsonObject

  /** `clientExtensionResults.largeBlob.<name>` as a boolean, or null when it isn't there. */
  private fun extensionResult(responseJson: String, name: String): Boolean? =
    extensionResults(responseJson)
      ?.get("largeBlob")
      ?.jsonObject
      ?.get(name)
      ?.jsonPrimitive
      ?.booleanOrNull

  private fun createRequestJson(): String = buildJsonObject {
    put("challenge", randomBase64Url())
    putJsonObject("rp") {
      put("id", RP_ID)
      put("name", "Terrazzo")
    }
    putJsonObject("user") {
      // Opaque, and nothing reads it back: the sign-in is in the largeBlob.
      put("id", randomBase64Url(16))
      put("name", "terrazzo-sign-in")
      put("displayName", "Terrazzo sign-in")
    }
    putJsonArray("pubKeyCredParams") {
      for (alg in listOf(-7, -257)) {
        add(
          buildJsonObject {
            put("type", "public-key")
            put("alg", alg)
          },
        )
      }
    }
    put("timeout", 20_000)
    put("attestation", "none")
    put("excludeCredentials", buildJsonArray {})
    putJsonObject("authenticatorSelection") {
      put("residentKey", "required")
      put("requireResidentKey", JsonPrimitive(true))
      put("userVerification", "discouraged")
    }
    putJsonObject("extensions") { putJsonObject("largeBlob") { put("support", "preferred") } }
  }
    .toString()

  private fun randomBase64Url(bytes: Int = 32): String =
    toBase64Url(ByteArray(bytes).also(random::nextBytes))

  private companion object {
    const val TAG = "RestoreKeyEscrow"

    /** How long [clear] waits on each of its two requests. */
    const val CLEAR_TIMEOUT_MS = 5_000L

    /**
     * The relying party the credential is created for. The restore key is bound to this app's
     * package and signing certificate, not checked against a server, and there is one per app: Play
     * services 26.48 returns it for a read naming any `rpId`, so this doesn't scope the key. It is
     * the host of the app's OAuth redirect page ([HaAuthService]).
     */
    const val RP_ID = "yschimke.github.io"

    /** In `noBackupFilesDir`: this install's restore key holds a `largeBlob`. */
    const val KEY_FILE_NAME = "terrazzo_restore_key.created"

    const val BASE64_URL = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

    fun toBase64Url(bytes: ByteArray): String = Base64.encodeToString(bytes, BASE64_URL)

    fun fromBase64Url(text: String): ByteArray? =
      try {
        Base64.decode(text, BASE64_URL)
      } catch (_: IllegalArgumentException) {
        null
      }
  }
}
