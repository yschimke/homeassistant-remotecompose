package ee.schimke.ha.designserver

import ee.schimke.ha.design.Sha256
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readAvailable
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Where `put_card_asset` may take a picture's bytes from besides inline base64, so an agent copying
 * a UI Builder design into a card session moves its images with a digest rather than megabytes of
 * base64 per tool call.
 *
 * Every form names the picture's `contentDigest` (`sha256:<hex>`, as the design's own binding
 * carries it), and the bytes are kept only when they hash to it:
 * - **held**: bytes this server already holds under that digest, in any live card session
 *   ([AgentDesignSessions.held]).
 * - **[fromDesign]**: the picture a UI Builder design pins under an asset key, read through the
 *   server's own UI Builder client (`GET /api/ui-builder/v1/designs/<id>/assets/<key>` with the
 *   operator token). The agent never chooses the host, and the digest is proof it has already read
 *   the design's document.
 * - **[fromUrl]**: an `https://` URL on one of [hosts] (by default the hosted UI Builder and this
 *   server), fetched with [http]: [httpClient] sends no credentials, follows no redirects and times
 *   out, and the body is cut off at the session's size cap.
 *
 * Nothing here holds a Home Assistant credential or reaches an address the agent picks.
 */
class AgentAssetSources(
  private val uiBuilder: UiBuilderClient? = null,
  private val http: HttpClient? = null,
  val hosts: Set<String> = DEFAULT_HOSTS,
) {
  /** The bytes, or why they couldn't be had. */
  sealed interface Fetched {
    class Bytes(val bytes: ByteArray) : Fetched

    data class Refused(val reason: String) : Fetched
  }

  /** The picture [designId] pins under [assetKey], when it hashes to [digestHex]. */
  suspend fun fromDesign(designId: String, assetKey: String, digestHex: String): Fetched {
    val client =
      uiBuilder ?: return Fetched.Refused("This server has no UI Builder to copy pictures from.")
    if (!ID.matches(designId) || ".." in designId)
      return Fetched.Refused("designId isn't a UI Builder design id.")
    if (!ID.matches(assetKey) || ".." in assetKey)
      return Fetched.Refused("assetKey isn't a UI Builder asset key.")
    val bytes =
      try {
        client.asset(designId, assetKey).getOrNull()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
        ?: return Fetched.Refused(
          "UI Builder has no picture $assetKey in $designId that this server may read. Share " +
            "the design with the card designer, or pass imageBase64.",
        )
    return verified(bytes, digestHex)
  }

  /** The picture at [url], an `https://` URL on one of [hosts], when it hashes to [digestHex]. */
  suspend fun fromUrl(url: String, digestHex: String): Fetched {
    val client = http ?: return Fetched.Refused("This server doesn't fetch pictures by URL.")
    val uri =
      allowedUri(url)
        ?: return Fetched.Refused(
          "url must be https:// on ${hosts.sorted().joinToString()}, with no credentials or port.",
        )
    val bytes =
      try {
        client.prepareGet(uri.toString()).execute { response ->
          if (response.status != HttpStatusCode.OK) return@execute null
          val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
          if (length != null && length > AgentDesignSessions.MAX_ASSET_BYTES)
            return@execute TOO_LARGE
          readCapped(response.bodyAsChannel(), AgentDesignSessions.MAX_ASSET_BYTES)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
        ?: return Fetched.Refused(
          "$url didn't answer 200 with a picture (redirects aren't followed).",
        )
    if (bytes === TOO_LARGE) return Fetched.Refused("The picture at $url is over the size cap.")
    return verified(bytes, digestHex)
  }

  private fun verified(bytes: ByteArray, digestHex: String): Fetched =
    when {
      bytes.size > AgentDesignSessions.MAX_ASSET_BYTES ->
        Fetched.Refused("The picture is over the 1 MiB cap.")
      Sha256.hex(bytes) != digestHex ->
        Fetched.Refused(
          "The picture's bytes don't hash to sha256:$digestHex: pass the contentDigest of the " +
            "design's binding for that picture.",
        )
      AgentDesignSessions.imageType(bytes) == null ->
        Fetched.Refused("Only PNG, JPEG and WebP pictures can be attached.")
      else -> Fetched.Bytes(bytes)
    }

  /** [url] when it is https on an allowlisted host with no user info and the default port. */
  internal fun allowedUri(url: String): URI? {
    if (url.length > 2048) return null
    val uri = runCatching { URI(url).normalize() }.getOrNull() ?: return null
    if (!uri.isAbsolute || uri.isOpaque) return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    if (uri.rawUserInfo != null) return null
    if (uri.port != -1 && uri.port != 443) return null
    val host = uri.host?.lowercase() ?: return null
    if (host !in hosts) return null
    // Rebuilt from the raw (still percent-encoded) parts, so `%20` stays `%20`; the fragment and
    // any user info or port are dropped.
    val path = uri.rawPath?.ifEmpty { "/" } ?: "/"
    return runCatching {
      URI("https://$host$path" + (uri.rawQuery?.let { "?$it" } ?: ""))
    }
      .getOrNull()
  }

  companion object {
    /** The client [fromUrl] fetches with: no redirects, no cookies, short timeouts. */
    fun httpClient(timeoutMs: Long = 15_000): HttpClient =
      HttpClient(io.ktor.client.engine.okhttp.OkHttp) {
        followRedirects = false
        expectSuccess = false
        install(io.ktor.client.plugins.HttpTimeout) {
          requestTimeoutMillis = timeoutMs
          connectTimeoutMillis = timeoutMs
          socketTimeoutMillis = timeoutMs
        }
      }

    /** The hosted UI Builder (both its names) and this server's public host. */
    val DEFAULT_HOSTS = setOf("preview.coo.ee", "ui.coo.ee", "ha.coo.ee")

    /**
     * `AGENT_ASSET_HOSTS`: comma-separated exact host names to fetch pictures from; unset is
     * [DEFAULT_HOSTS], `off` none.
     */
    fun hostsFrom(value: String?): Set<String> =
      when {
        value.isNullOrBlank() -> DEFAULT_HOSTS
        value.trim() == "off" -> emptySet()
        else ->
          value
            .split(',')
            .map { it.trim().lowercase() }
            .filter {
              Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+").matches(it)
            }
            .toSet()
      }

    private val ID = Regex("[A-Za-z0-9_][A-Za-z0-9._:-]{0,127}")
    private val DIGEST = Regex("sha256:([0-9a-f]{64})")
    private val TOO_LARGE = ByteArray(0)

    /** The hex of a `sha256:<64 lowercase hex>` digest; null for anything else. */
    fun digestHex(digest: String?): String? =
      digest?.let { DIGEST.matchEntire(it) }?.groupValues?.get(1)

    /** The `contentDigest` argument's hex, from [args]. */
    fun digestArgument(args: JsonObject): String? =
      digestHex((args["contentDigest"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase())

    private suspend fun readCapped(
      channel: io.ktor.utils.io.ByteReadChannel,
      cap: Int,
    ): ByteArray {
      val out = java.io.ByteArrayOutputStream()
      val buffer = ByteArray(16 * 1024)
      while (true) {
        val read = channel.readAvailable(buffer, 0, buffer.size)
        if (read == -1) break
        out.write(buffer, 0, read)
        if (out.size() > cap) return TOO_LARGE
      }
      return out.toByteArray()
    }
  }
}
