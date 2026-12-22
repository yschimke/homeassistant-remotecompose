package ee.schimke.ha.designserver

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.host
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import java.net.URLEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Links that open the Android app on a channel's designs: `/designs/try/{channel}`.
 *
 * The app claims these paths on ha.coo.ee (an `autoVerify` intent filter on `MainActivity`), so on
 * a phone where Android has verified [assetLinks] a tap opens the app straight away, and the app
 * asks before it draws from the channel. Anywhere else (a desktop, a phone without the app, or
 * before verification) the link lands here: a page naming the pull request, with a button that
 * hands the same link to the app by an `intent:` URL, and the manual setting as a fallback.
 *
 * `main` is a link too: it takes the app back to the published library.
 */
internal fun Route.previewLinkRoutes(channels: LibraryChannels, assetLinks: List<AppLinkTarget>) {
  get("$PREVIEW_LINK_PATH/{channel}") {
    val channel = call.parameters["channel"].orEmpty()
    val holder =
      if (!LibraryPaths.CHANNEL.matches(channel)) null
      else if (channel == LibraryPaths.MAIN) channels.main else channels.holder(channel)
    if (holder == null) {
      return@get call.respondText(
        PreviewLinks.closed(channel),
        ContentType.Text.Html,
        HttpStatusCode.NotFound,
      )
    }
    val published = LibraryChannels.readPublished(holder.current().dir)
    call.response.header(HttpHeaders.CacheControl, "no-cache")
    call.respondText(
      PreviewLinks.page(call.request.host(), channel, published),
      ContentType.Text.Html,
    )
  }

  // Digital Asset Links: what lets Android open the links above in the app without asking.
  get("/.well-known/assetlinks.json") {
    if (assetLinks.isEmpty()) return@get call.respondText("[]", ContentType.Application.Json)
    call.response.header(HttpHeaders.CacheControl, "public, max-age=3600")
    call.respondText(PreviewLinks.assetLinks(assetLinks), ContentType.Application.Json)
  }
}

/** The path under which `/{channel}` opens the app on that channel's designs. */
const val PREVIEW_LINK_PATH = "/designs/try"

/** An Android app that may open [PREVIEW_LINK_PATH] links, by its signing certificates. */
data class AppLinkTarget(val packageName: String, val sha256Fingerprints: List<String>) {
  companion object {
    /**
     * `ANDROID_APP_LINKS`: `package=FINGERPRINT` pairs, comma separated; a package may repeat (an
     * upload key and Play's app signing key). Fingerprints are SHA-256, colon separated hex.
     */
    fun parse(value: String?): List<AppLinkTarget> =
      value
        .orEmpty()
        .split(',')
        .mapNotNull { pair ->
          val (pkg, fingerprint) =
            pair.split('=', limit = 2).takeIf { it.size == 2 }?.map(String::trim)
              ?: return@mapNotNull null
          if (pkg.isEmpty() || !FINGERPRINT.matches(fingerprint)) null
          else pkg to fingerprint.uppercase()
        }
        .groupBy({ it.first }, { it.second })
        .map { (pkg, fingerprints) -> AppLinkTarget(pkg, fingerprints.distinct()) }

    private val FINGERPRINT = Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){31}")
  }
}

internal object PreviewLinks {
  /** The Play listing's package: the app an `intent:` link opens. */
  const val APP_PACKAGE = "ee.schimke.harc"

  /** The side-by-side `experimental` build. */
  const val EXPERIMENTAL_PACKAGE = "$APP_PACKAGE.experimental"

  fun assetLinks(targets: List<AppLinkTarget>): String = buildJsonArray {
    for (target in targets) {
      add(
        buildJsonObject {
          putJsonArray("relation") { add(JsonPrimitive(HANDLE_ALL_URLS)) }
          putJsonObject("target") {
            put("namespace", "android_app")
            put("package_name", target.packageName)
            putJsonArray("sha256_cert_fingerprints") {
              target.sha256Fingerprints.forEach { add(JsonPrimitive(it)) }
            }
          }
        },
      )
    }
  }
    .toString()

  /**
   * An `intent:` URL that opens [link] (an https link the app claims) in [packageName], or
   * [fallback], if any, in the browser when that app isn't installed.
   */
  fun intentUrl(
    host: String,
    path: String,
    packageName: String,
    fallback: String? = null,
  ): String =
    "intent://$host$path#Intent;scheme=https;package=$packageName;" +
      fallback?.let { "S.browser_fallback_url=${enc(it)};" }.orEmpty() +
      "end"

  fun page(host: String, channel: String, published: LibraryChannels.Published?): String {
    val paths = LibraryPaths(channel)
    val pr = published?.pullRequest
    val path = "$PREVIEW_LINK_PATH/$channel"
    val browse = "https://$host${paths.page("/designs")}"
    val title =
      if (paths.isMain) "Use the published card designs"
      else "Try " + (pr?.let { "pull request #${it.number}" } ?: channel) + "'s card designs"
    return shell(title) {
      append("<h1>${esc(title)}</h1>")
      if (paths.isMain) {
        append(
          "<p>Opens Terrazzo and asks to go back to the published library, leaving any pull " +
            "request preview.</p>",
        )
      } else {
        append("<p>")
        if (pr != null) {
          val label = "#${pr.number}" + (pr.title?.let { " ${esc(it)}" } ?: "")
          append(pr.url?.let { "<a href=\"${esc(it)}\">$label</a>" } ?: label)
          pr.branch?.let { append(" <span class=\"muted\">(${esc(it)})</span>") }
          append(", not yet merged.")
        } else append(esc(channel))
        published?.commit?.let { append(" Built from <code>${esc(it.take(12))}</code>.") }
        append("</p>")
        append(
          "<p>Opens Terrazzo and asks before it draws your cards from these designs. They are " +
            "<b>not reviewed</b>: only use a pull request you trust. Go back to the published " +
            "designs from Settings → Card design preview, or with " +
            "<a href=\"${esc("$PREVIEW_LINK_PATH/${LibraryPaths.MAIN}")}\">this link</a>.</p>",
        )
      }
      val open = intentUrl(host, path, APP_PACKAGE, browse)
      append("<p><a class=\"button\" href=\"${esc(open)}\">Open in Terrazzo</a></p>")
      val experimental = intentUrl(host, path, EXPERIMENTAL_PACKAGE, browse)
      append(
        "<p class=\"muted\">On Android with the app installed. " +
          "<a href=\"${esc(experimental)}\">Open in the experimental build</a>" +
          (if (paths.isMain) "" else " · <a href=\"${esc(browse)}\">Browse these designs</a>") +
          "</p>",
      )
      append(
        "<details><summary>Set it by hand</summary><p>In Terrazzo, set Settings → Card design " +
          "server to <code>${esc("https://$host${paths.api}")}</code>.</p></details>",
      )
    }
  }

  fun closed(channel: String): String =
    shell("Preview closed") {
      append("<h1>This preview has closed</h1>")
      append(
        "<p><code>${esc(channel)}</code> isn't served here: its pull request was merged or " +
          "closed, or never published designs. <a href=\"/designs\">Browse the published " +
          "library</a>.</p>",
      )
    }

  internal fun shell(title: String, body: StringBuilder.() -> Unit): String = buildString {
    append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<meta name=\"robots\" content=\"noindex\">")
    append("<title>${esc(title)}</title><style>$CSS</style></head><body><main>")
    body()
    append("</main></body></html>")
  }

  internal fun esc(value: String) = Pages.esc(value)

  private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

  private const val HANDLE_ALL_URLS = "delegate_permission/common.handle_all_urls"

  private const val CSS =
    ":root{color-scheme:light dark;--muted:#6b6b6b}" +
      "body{font:16px/1.5 system-ui,sans-serif;margin:0}main{max-width:560px;margin:0 auto;padding:24px}" +
      "h1{font-size:22px;margin:0 0 12px}.muted{color:var(--muted);font-size:14px}" +
      "code{font:13px ui-monospace,monospace;overflow-wrap:anywhere}" +
      ".button{display:inline-block;padding:12px 20px;border-radius:24px;background:#1a73e8;" +
      "color:#fff;text-decoration:none;font-weight:600}"
}
