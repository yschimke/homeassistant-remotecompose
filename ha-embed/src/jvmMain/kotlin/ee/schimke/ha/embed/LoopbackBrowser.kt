package ee.schimke.ha.embed

import com.sun.net.httpserver.HttpServer
import io.ktor.http.Url
import java.awt.Desktop
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The person's own browser, which brings the answer to a page this app serves on 127.0.0.1 while it
 * waits. That address is the app's identity too, so a desktop app needs no web page: Home Assistant
 * accepts a redirect to the client's own site. An app with a loopback [AppIdentity.clientId] keeps
 * it.
 */
class LoopbackBrowser(
  private val appName: String,
  private val open: (URI) -> Unit = { Desktop.getDesktop().browse(it) },
) : SignInBrowser {
  override fun identity(app: AppIdentity): AppIdentity {
    val given = runCatching { Url(app.clientId) }.getOrNull()
    val origin =
      if (given?.host == LOOPBACK) "http://$LOOPBACK:${given.port}/"
      else "http://$LOOPBACK:$DEFAULT_PORT/"
    return AppIdentity(origin, "${origin}signed-in")
  }

  override suspend fun authorize(url: String, redirectUri: String): String? =
    withContext(Dispatchers.IO) {
      val expected = Url(redirectUri)
      val state = Url(url).parameters["state"]
      val answer = CompletableDeferred<String>()
      val server =
        HttpServer.create(InetSocketAddress(InetAddress.getByName(LOOPBACK), expected.port), 0)
      server.createContext("/") { exchange ->
        exchange.use {
          val asked = "http://$LOOPBACK:${expected.port}${exchange.requestURI}"
          // Any page in the browser can call this address; only the answer waited for ends it.
          val ours =
            exchange.requestMethod == "GET" &&
              exchange.requestURI.path == expected.encodedPath &&
              exchange.requestHeaders.getFirst("Host") == "$LOOPBACK:${expected.port}" &&
              runCatching { Url(asked).parameters["state"] }.getOrNull() == state
          val text =
            if (ours) "Done. You can close this page and go back to $appName."
            else "This page is only for signing in to $appName."
          val bytes = text.encodeToByteArray()
          exchange.responseHeaders.apply {
            set("Content-Type", "text/plain; charset=utf-8")
            set("Cache-Control", "no-store")
            set("X-Content-Type-Options", "nosniff")
            set("Referrer-Policy", "no-referrer")
          }
          exchange.sendResponseHeaders(if (ours) 200 else 404, bytes.size.toLong())
          exchange.responseBody.use { it.write(bytes) }
          if (ours) answer.complete(asked)
        }
      }
      server.start()
      try {
        open(URI(url))
        // Nothing says that a person closed the page, so give up on them in the end.
        withTimeoutOrNull(PATIENCE) { answer.await() }
      } finally {
        server.stop(0)
      }
    }

  private companion object {
    const val LOOPBACK = "127.0.0.1"
    const val DEFAULT_PORT = 43824
    val PATIENCE = 3.minutes
  }
}
