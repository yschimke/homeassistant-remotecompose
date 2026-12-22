package ee.schimke.ha.designserver

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.host
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/** The path under which `/{session}` opens a dashboard draft an agent made in someone's home. */
const val DRAFT_LINK_PATH = "/drafts"

/**
 * Links an agent gives a person to a dashboard draft: `/drafts/{session}#{home}`, made by the
 * Terrazzo integration (`edit_sessions.draft_link`). The Android app claims them as it does
 * [PREVIEW_LINK_PATH]'s and never comes here. Anywhere else this page offers the app, and the
 * Terrazzo panel of the home named after the `#`.
 *
 * The draft stays in that home: this server knows nothing of it, and a browser never sends what
 * follows the `#`, so the page's own script reads the home's address and shows where its button
 * goes.
 */
internal fun Route.draftLinkRoutes() {
  get("$DRAFT_LINK_PATH/{session}") {
    val session = call.parameters["session"].orEmpty()
    if (!SESSION.matches(session)) return@get call.respondText("", status = HttpStatusCode.NotFound)
    call.response.header(HttpHeaders.CacheControl, "no-cache")
    call.respondText(DraftLinks.page(call.request.host(), session), ContentType.Text.Html)
  }
}

private val SESSION = Regex("[A-Za-z0-9_-]{1,64}")

internal object DraftLinks {
  fun page(host: String, session: String): String =
    PreviewLinks.shell("Dashboard draft") {
      val path = "$DRAFT_LINK_PATH/$session"
      // No page to fall back to but this one, which is already open.
      val app = PreviewLinks.intentUrl(host, path, PreviewLinks.APP_PACKAGE)
      val experimental = PreviewLinks.intentUrl(host, path, PreviewLinks.EXPERIMENTAL_PACKAGE)
      append("<h1>Preview a dashboard draft</h1>")
      append("<p>An agent drafted a change to a dashboard. Nothing changes until you apply it.</p>")
      append("<p><a class=\"button\" href=\"${PreviewLinks.esc(app)}\">Open in Terrazzo</a></p>")
      append(
        "<p id=\"home\" hidden><a rel=\"noreferrer\">Open in the browser</a> " +
          "<span class=\"muted\"></span></p>",
      )
      append(
        "<p class=\"muted\">The button works on Android with the app installed and signed in to " +
          "the home the draft is in. " +
          "<a href=\"${PreviewLinks.esc(experimental)}\">Open in the experimental build</a></p>",
      )
      append("<script>${script(session)}</script>")
    }

  /** Links to the panel of the home after the `#`, naming its host: only ever a web address. */
  private fun script(session: String) =
    """
    try {
      const home = new URL(decodeURIComponent(location.hash.slice(1)));
      if (home.protocol === 'https:' || home.protocol === 'http:') {
        const row = document.getElementById('home');
        row.querySelector('a').href = home.origin + '/terrazzo?draft=$session';
        row.querySelector('span').textContent = 'at ' + home.host;
        row.hidden = false;
      }
    } catch {}
    """
      .trimIndent()
}
