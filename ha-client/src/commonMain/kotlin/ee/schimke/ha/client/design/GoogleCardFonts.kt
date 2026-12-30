package ee.schimke.ha.client.design

import ee.schimke.ha.client.HaHttpClientFactory
import ee.schimke.ha.design.CachedFontFace
import ee.schimke.ha.design.Sha256
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * The Google fonts card designs name (`google:Nunito`), for a host without a font provider of its
 * own: a desktop window or a browser. Android downloads them itself. The design server's
 * `fonts/glyphs?format=font` answers with one weight of a family, cut to [CHARACTERS], as TrueType,
 * so a browser needs no WOFF2 decoder and Google sees the server, not the person.
 */
object GoogleCardFonts {
  /**
   * [family] (as Google spells it) in each of [WEIGHTS] that [baseUrl] serves; empty when it
   * doesn't have the family or can't be reached.
   */
  suspend fun faces(baseUrl: String, client: HttpClient, family: String): List<CachedFontFace> =
    coroutineScope {
      WEIGHTS.map { weight ->
          async {
            val bytes =
              runCatching {
                client.get("${baseUrl.trimEnd('/')}/fonts/glyphs") {
                  parameter("family", "google:$family")
                  parameter("weight", weight)
                  parameter("format", "font")
                  parameter("ranges", CHARACTERS)
                }
              }
                .getOrNull()
                ?.takeIf { it.status.isSuccess() }
                ?.bodyAsBytes()
                ?.takeIf { it.isNotEmpty() } ?: return@async null
            CachedFontFace(family, weight, italic = false, Sha256.hex(bytes), bytes)
          }
        }
        .awaitAll()
        .filterNotNull()
    }

  /** As [faces], with the platform's own HTTP client, closed when done. */
  suspend fun faces(
    family: String,
    baseUrl: String = DesignFonts.PUBLIC_SERVER,
    httpClients: HaHttpClientFactory = HaHttpClientFactory.Platform,
  ): List<CachedFontFace> {
    val client = httpClients.create {}
    return try {
      faces(baseUrl, client, family)
    } finally {
      client.close()
    }
  }

  /** The weights cards set text in. */
  val WEIGHTS: List<Int> = listOf(300, 400, 500, 600, 700)

  /**
   * Latin letters and accents, punctuation and the signs readings use: under the server's 512
   * characters a request. Anything else draws in the host's default face.
   */
  internal const val CHARACTERS: String =
    "0x20-0x7e,0xa0-0x17f,0x218-0x21b,0x2010-0x2026,0x2030,0x2032-0x2033,0x20ac,0x2103," +
      "0x2109,0x2122,0x2190-0x2193,0x2212,0x2248,0x2264-0x2265"
}
