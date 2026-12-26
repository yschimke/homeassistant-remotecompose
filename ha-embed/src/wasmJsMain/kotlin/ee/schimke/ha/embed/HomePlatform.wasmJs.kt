@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ee.schimke.ha.embed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.awaitCancellation

@Composable
actual fun rememberHomePlatform(app: HomeApp): HomePlatform =
  remember(app) {
    HomePlatform(PageBrowser(), PageSecretStore("home-assistant-${app.id}."), InMemoryHomeStorage())
  }

/**
 * The page itself goes to Home Assistant and comes back to where it was. Its own address is its
 * identity, so nothing has to be registered. Home Assistant has to list the page's site under
 * `http: cors_allowed_origins`, or the browser keeps its answers from the page.
 */
internal class PageBrowser : SignInBrowser {
  override fun identity(app: AppIdentity): AppIdentity = AppIdentity(pageOrigin() + "/", page())

  override suspend fun authorize(url: String, redirectUri: String): String? {
    leave(url)
    awaitCancellation()
  }

  override suspend fun returned(): String? =
    address()
      .takeIf { "state=" in it && ("code=" in it || "error=" in it) }
      // Out of the address bar and the history before anything else reads it.
      ?.also { tidy(page()) }

  private fun page() = address().substringBefore('?').substringBefore('#')
}

/** The page's storage, which the browser keeps for its site. */
internal class PageSecretStore(private val prefix: String) : SecretStore {
  override suspend fun read(name: String): String? = stored(prefix + name)

  override suspend fun write(name: String, value: String?) =
    if (value == null) unstore(prefix + name) else store(prefix + name, value)
}

private fun address(): String = js("window.location.href")

private fun pageOrigin(): String = js("window.location.origin")

private fun leave(url: String): Unit = js("{ window.location.assign(url); }")

private fun tidy(url: String): Unit = js("{ window.history.replaceState(null, '', url); }")

private fun stored(name: String): String? = js("window.localStorage.getItem(name)")

private fun store(name: String, value: String): Unit =
  js("{ window.localStorage.setItem(name, value); }")

private fun unstore(name: String): Unit = js("{ window.localStorage.removeItem(name); }")
