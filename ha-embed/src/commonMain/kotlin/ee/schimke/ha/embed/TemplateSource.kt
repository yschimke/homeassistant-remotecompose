package ee.schimke.ha.embed

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.io.readByteArray

/**
 * An app's [AppTemplate], kept current from [url]: the copy the app ships with ([bundled]) until a
 * newer one has been fetched, and the last one fetched from then on. A template that can't be read,
 * or is for a newer version of the app, is passed over, so a bad upload never empties a screen.
 */
class TemplateSource(
  private val appId: String,
  private val bundled: String,
  private val url: String?,
  private val http: HttpClient,
  private val storage: HomeStorage,
  private val log: (String) -> Unit = {},
) {
  init {
    require(url == null || url.startsWith("https://")) { "a template comes over https" }
  }

  /** The template to show now, then the newer one if the server has it. Ends after one look. */
  fun templates(): Flow<AppTemplate> = flow {
    val saved = storage.read(TEMPLATE)?.decodeToString()?.let(::usable)
    val current = saved ?: AppTemplate.parse(bundled, appId)
    emit(current)
    val fetched = fetch(etag = if (saved != null) storage.read(ETAG)?.decodeToString() else null)
    if (fetched != null && fetched != current) emit(fetched)
  }

  private suspend fun fetch(etag: String?): AppTemplate? {
    if (url == null) return null
    return try {
      http
        .prepareGet(url) { if (!etag.isNullOrEmpty()) header(HttpHeaders.IfNoneMatch, etag) }
        .execute { response ->
          if (response.status == HttpStatusCode.NotModified) return@execute null
          if (!response.status.isSuccess()) {
            log("the template server answered ${response.status.value}")
            return@execute null
          }
          val bytes = response.bodyAsChannel().readBuffer(MAX_BYTES + 1L).readByteArray()
          if (bytes.size > MAX_BYTES) {
            log("the template is over ${MAX_BYTES / 1024} KB")
            return@execute null
          }
          usable(bytes.decodeToString())?.also {
            storage.write(TEMPLATE, bytes)
            storage.write(ETAG, response.headers[HttpHeaders.ETag].orEmpty().encodeToByteArray())
          }
        }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      log("the template server can't be reached: ${e.message}")
      null
    }
  }

  private fun usable(text: String): AppTemplate? =
    try {
      AppTemplate.parse(text, appId)
    } catch (e: TemplateException) {
      log("template passed over: ${e.message}")
      null
    }

  private companion object {
    const val TEMPLATE = "template.json"
    const val ETAG = "template.etag"
    const val MAX_BYTES = 256 * 1024
  }
}
