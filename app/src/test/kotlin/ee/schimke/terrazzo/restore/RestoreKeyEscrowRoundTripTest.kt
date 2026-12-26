package ee.schimke.terrazzo.restore

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreateCredentialRequest
import androidx.credentials.CreateCredentialResponse
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.PrepareGetCredentialResponse
import androidx.credentials.RestoreCredential
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.core.auth.CredentialManagerRestoreKeyEscrow
import ee.schimke.terrazzo.core.auth.RestoreKeyEscrow
import java.util.Base64
import java.util.concurrent.Executor
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.robolectric.RuntimeEnvironment

/**
 * [CredentialManagerRestoreKeyEscrow]'s own requests and parsing: what [RestoreKeyEscrow.store]
 * writes into the restore key's `largeBlob`, [RestoreKeyEscrow.recover] reads back byte for byte.
 *
 * Credential Manager is [LargeBlobAuthenticator], which answers as the Restore Credentials guide
 * says Play services 26.43+ does
 * (https://developer.android.com/identity/sign-in/restore-credentials-implementation#store-metadata-largeblob)
 * and rejects what the guide says it rejects. The simulator's zero-tap test covers the same path
 * through its Play services, end to end.
 */
val RestoreKeyEscrowRoundTripTest by testSuite {
  robolectricTestSuite<RestoreKeyEscrowRoundTripTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class RestoreKeyEscrowRoundTripTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        // This install's "key created" marker is a file, and each test has its own application.
        val authenticator = LargeBlobAuthenticator()

        fun escrow() = CredentialManagerRestoreKeyEscrow(context, authenticator)
      }
    } asContextForEach
      {
        test("a written blob round trips through recover") {
          runTest {
            // Every byte value, so the encoding meets `-`, `_` and a length that would need
            // padding.
            val payload = ByteArray(1001) { it.toByte() }

            assertTrue(escrow().store(payload))
            val recovered = escrow().recover()

            assertIs<RestoreKeyEscrow.Recovery.Found>(recovered)
            assertContentEquals(payload, recovered.payload)
          }
        }

        test("the sign in payload round trips") {
          runTest {
            val payload =
              """{"instances":{"https://ha.example:8123":{"token":"r3fr3sh+t0k/en==","clientId":"https://yschimke.github.io/"}}}"""
                .toByteArray()

            assertTrue(escrow().store(payload))

            assertContentEquals(
              payload,
              assertIs<RestoreKeyEscrow.Recovery.Found>(escrow().recover()).payload,
            )
          }
        }

        test("a full large blob round trips") {
          runTest {
            val payload = Random(1595).nextBytes(RestoreKeyEscrow.MAX_PAYLOAD_BYTES)

            assertTrue(escrow().store(payload))

            assertContentEquals(
              payload,
              assertIs<RestoreKeyEscrow.Recovery.Found>(escrow().recover()).payload,
            )
          }
        }

        test("a later write replaces the blob without a new key") {
          runTest {
            val escrow = escrow()
            assertTrue(escrow.store("first".toByteArray()))
            assertTrue(escrow.store("second".toByteArray()))

            assertEquals(1, authenticator.keysCreated)
            assertEquals(
              "second",
              assertIs<RestoreKeyEscrow.Recovery.Found>(escrow().recover())
                .payload
                .decodeToString(),
            )
          }
        }

        test("the blob is sent as unpadded base64 url") {
          runTest {
            // 0xFB 0xFF encodes to `-_8` in base64url, `+/8=` in padded standard base64.
            assertTrue(escrow().store(byteArrayOf(0xFB.toByte(), 0xFF.toByte())))

            assertEquals("-_8", authenticator.lastWrite)
          }
        }

        test("after clear nothing is recovered") {
          runTest {
            assertTrue(escrow().store("signed in".toByteArray()))

            assertTrue(escrow().clear())

            assertEquals(RestoreKeyEscrow.Recovery.None, escrow().recover())
          }
        }

        test("a provider that never answers the clear does not hang it") {
          runTest {
            // As Robolectric's framework provider does for the plain clear: the restore key is
            // still deleted, and the clear returns.
            authenticator.answersPlainClear = false
            assertTrue(escrow().store("signed in".toByteArray()))

            assertTrue(escrow().clear())

            assertEquals(RestoreKeyEscrow.Recovery.None, escrow().recover())
          }
        }

        test("without large blob support nothing is stored") {
          runTest {
            authenticator.supportsLargeBlob = false

            assertFalse(escrow().store("signed in".toByteArray()))
            assertEquals(RestoreKeyEscrow.Recovery.None, escrow().recover())
          }
        }
      }
  })

private val context: Context
  get() = RuntimeEnvironment.getApplication()

/**
 * One app's restore key, with `largeBlob` as the Restore Credentials guide documents it for Play
 * services 26.43 and later:
 * - a create negotiates support (`supported`) and may not carry `read` or `write`;
 * - a get with `write` stores unpadded base64url of at most 16 KiB (`written`); `+`, `/`, padding,
 *   a non-string, too much, more than one `allowCredentials`, or `read` with it fail with
 *   [GetCredentialUnknownException];
 * - a get with `read` returns `blob` when one was written;
 * - clearing the restore credential deletes the key and its blob.
 */
private class LargeBlobAuthenticator : CredentialManager {
  var supportsLargeBlob = true
  var answersPlainClear = true
  var keysCreated = 0
  var lastWrite: String? = null

  private var key: Key? = null

  private class Key(val largeBlob: Boolean) {
    var blob: ByteArray? = null
  }

  override suspend fun createCredential(
    context: Context,
    request: CreateCredentialRequest,
  ): CreateCredentialResponse {
    request as CreateRestoreCredentialRequest
    val largeBlob = extensions(request.requestJson)?.get("largeBlob")?.jsonObject
    check(largeBlob?.get("read") == null && largeBlob?.get("write") == null) {
      "read or write in a create fails with CreateRestoreCredentialDomException"
    }
    val supported = supportsLargeBlob && largeBlob?.get("support") != null
    key = Key(supported)
    keysCreated++
    return CreateRestoreCredentialResponse(
      response(if (supportsLargeBlob && largeBlob != null) "supported" to supported else null),
    )
  }

  override suspend fun getCredential(
    context: Context,
    request: GetCredentialRequest,
  ): GetCredentialResponse {
    val option = request.credentialOptions.single() as GetRestoreCredentialOption
    val json = Json.parseToJsonElement(option.requestJson).jsonObject
    if (((json["allowCredentials"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0) > 1) {
      throw GetCredentialUnknownException()
    }
    val key = key ?: throw NoCredentialException()
    val largeBlob = extensions(option.requestJson)?.get("largeBlob")?.jsonObject
    val write = largeBlob?.get("write")
    val read = (largeBlob?.get("read") as? JsonPrimitive)?.content == "true"
    if (write != null && read) throw GetCredentialUnknownException()
    val result =
      when {
        !supportsLargeBlob || largeBlob == null -> null
        write != null -> {
          val text = (write as? JsonPrimitive)?.takeIf { it.isString }?.content
          if (text == null || !UNPADDED_BASE64URL.matches(text)) {
            throw GetCredentialUnknownException()
          }
          val bytes = Base64.getUrlDecoder().decode(text)
          if (bytes.size > RestoreKeyEscrow.MAX_PAYLOAD_BYTES) {
            throw GetCredentialUnknownException()
          }
          lastWrite = text
          key.blob = bytes
          "written" to true
        }
        read ->
          key.blob?.let { "blob" to Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        else -> null
      }
    val responseJson = response(result)
    return GetCredentialResponse(
      Credential.createFrom(
        RestoreCredential.TYPE_RESTORE_CREDENTIAL,
        Bundle().apply { putString(RESPONSE_KEY, responseJson) },
      ),
    )
  }

  override suspend fun clearCredentialState(request: ClearCredentialStateRequest) {
    if (request.requestType == ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL) {
      key = null
    } else if (!answersPlainClear) {
      awaitCancellation()
    }
  }

  private fun extensions(requestJson: String): JsonObject? =
    Json.parseToJsonElement(requestJson).jsonObject["extensions"]?.jsonObject

  /** A WebAuthn response with only what the escrow reads: `clientExtensionResults.largeBlob`. */
  private fun response(result: Pair<String, Any>?): String = buildJsonObject {
    put("id", "restore-key")
    put("type", "public-key")
    putJsonObject("clientExtensionResults") {
      if (result != null) {
        putJsonObject("largeBlob") {
          when (val value = result.second) {
            is Boolean -> put(result.first, value)
            else -> put(result.first, value.toString())
          }
        }
      }
    }
  }
    .toString()

  override fun getCredentialAsync(
    context: Context,
    request: GetCredentialRequest,
    cancellationSignal: CancellationSignal?,
    executor: Executor,
    callback: CredentialManagerCallback<GetCredentialResponse, GetCredentialException>,
  ) = throw UnsupportedOperationException()

  override fun getCredentialAsync(
    context: Context,
    pendingGetCredentialHandle: PrepareGetCredentialResponse.PendingGetCredentialHandle,
    cancellationSignal: CancellationSignal?,
    executor: Executor,
    callback: CredentialManagerCallback<GetCredentialResponse, GetCredentialException>,
  ) = throw UnsupportedOperationException()

  override fun prepareGetCredentialAsync(
    request: GetCredentialRequest,
    cancellationSignal: CancellationSignal?,
    executor: Executor,
    callback: CredentialManagerCallback<PrepareGetCredentialResponse, GetCredentialException>,
  ) = throw UnsupportedOperationException()

  override fun createCredentialAsync(
    context: Context,
    request: CreateCredentialRequest,
    cancellationSignal: CancellationSignal?,
    executor: Executor,
    callback: CredentialManagerCallback<CreateCredentialResponse, CreateCredentialException>,
  ) = throw UnsupportedOperationException()

  override fun clearCredentialStateAsync(
    request: ClearCredentialStateRequest,
    cancellationSignal: CancellationSignal?,
    executor: Executor,
    callback: CredentialManagerCallback<Void?, ClearCredentialException>,
  ) = throw UnsupportedOperationException()

  override fun createSettingsPendingIntent(): PendingIntent = throw UnsupportedOperationException()

  private companion object {
    val UNPADDED_BASE64URL = Regex("[A-Za-z0-9_-]*")
    const val RESPONSE_KEY = "androidx.credentials.BUNDLE_KEY_GET_RESTORE_CREDENTIAL_RESPONSE"
  }
}
