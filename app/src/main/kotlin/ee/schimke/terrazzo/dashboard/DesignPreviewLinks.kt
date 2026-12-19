package ee.schimke.terrazzo.dashboard

import android.content.Intent
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Links that switch the app to a design library channel: `https://ha.coo.ee/designs/try/pr-123`,
 * which a pull request's "Card design preview" comment and the server's own page carry
 * (design-server's `PreviewLinks`). `.../designs/try/main` goes back to the published library.
 *
 * A link only ever names a channel. The server URL is built here, on ha.coo.ee alone, so no link
 * can point the app at another host; and nothing changes until the person agrees in the prompt
 * ([DesignPreviewPrompt]), because a preview's designs are unreviewed.
 */
internal object DesignPreviewLinks {
  const val HOST = "ha.coo.ee"
  const val PATH = "/designs/try/"
  const val MAIN = "main"
  private val CHANNEL = Regex("main|pr-[1-9][0-9]{0,8}")

  /** A link's ask: draw from [channel], or from the published library when it is [MAIN]. */
  data class Request(val channel: String) {
    val isMain: Boolean
      get() = channel == MAIN

    /** The pull request [channel] previews; null for [MAIN]. */
    val pullRequest: Int?
      get() = channel.removePrefix("pr-").takeIf { !isMain }?.toIntOrNull()
  }

  /** The [Request] [link] makes, or null when it is not one of these links. */
  fun parse(link: String?): Request? {
    val uri = link?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    if (!uri.host.equals(HOST, ignoreCase = true)) return null
    val channel = uri.path?.removePrefix(PATH)?.trimEnd('/')?.takeIf { uri.path.startsWith(PATH) }
    return channel?.takeIf(CHANNEL::matches)?.let(::Request)
  }

  /** The design server URL [channel] is served at; blank (no preview) for none. */
  fun serverUrl(channel: String): String? =
    when {
      channel.isBlank() || !CHANNEL.matches(channel) -> null
      channel == MAIN -> PreferencesStore.DEFAULT_DESIGN_SERVER_URL
      else -> "https://$HOST/designs/v1/channels/$channel"
    }

  private val pending = MutableStateFlow<Request?>(null)

  /** The link waiting for the person's answer, if any. */
  val requests: StateFlow<Request?> = pending.asStateFlow()

  /** Takes [intent]'s link if it is one of these; true when it was. */
  fun offer(intent: Intent?): Boolean {
    if (intent?.action != Intent.ACTION_VIEW) return false
    val request = parse(intent.dataString) ?: return false
    pending.value = request
    return true
  }

  /** The person answered (or dismissed) [request]. */
  fun answered(request: Request) {
    pending.compareAndSet(request, null)
  }
}
