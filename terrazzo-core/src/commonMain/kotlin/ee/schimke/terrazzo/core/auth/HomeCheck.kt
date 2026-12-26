package ee.schimke.terrazzo.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Looks for Home Assistant at an address before a sign-in is sent there. */
object HomeCheck {
  private const val TIMEOUT_MS = 10_000L

  /**
   * Returns when Home Assistant answers at [baseUrl]: it lists its ways to sign in at
   * `/auth/providers`, to anyone. Throws [HomeNotFoundException] otherwise.
   */
  suspend fun check(client: HttpClient, baseUrl: String, timeoutMs: Long = TIMEOUT_MS) {
    val base = baseUrl.trim().removeSuffix("/")
    val shown = base.substringAfter("://")
    val answer =
      try {
        withTimeoutOrNull(timeoutMs) {
          val response = client.get("$base/auth/providers")
          response.status to response.bodyAsText()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        throw HomeNotFoundException(noAnswer(shown), e)
      } ?: throw HomeNotFoundException(noAnswer(shown))
    val (status, body) = answer
    // A server in front of Home Assistant that couldn't reach it.
    if (status.value in 502..504)
      throw HomeNotFoundException("$shown answers, but Home Assistant behind it doesn't.")
    if (!status.isSuccess() || !listsProviders(body))
      throw HomeNotFoundException("$shown answers, but it isn't Home Assistant.")
  }

  private fun noAnswer(shown: String) =
    "Nothing answers at $shown. Check the address, and that this device is on your home network."

  /** A list of providers, or before 2023.12 the same list bare. */
  private fun listsProviders(body: String): Boolean {
    val json = runCatching { Json.parseToJsonElement(body) }.getOrNull()
    return json is JsonArray || (json as? JsonObject)?.get("providers") is JsonArray
  }
}

/** No Home Assistant at the address given ([HomeCheck]); the message is for the person. */
class HomeNotFoundException(message: String, cause: Throwable? = null) : Exception(message, cause)
