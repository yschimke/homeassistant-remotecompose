package ee.schimke.ha.embed

import io.ktor.http.URLProtocol
import io.ktor.http.Url

/**
 * The address of a Home Assistant, as [value]: a scheme, a host and perhaps a port. Plain http is
 * for a home's own network alone; over the internet it would show the sign-in to anyone on the way.
 */
class HomeAddress private constructor(val value: String) {
  val isSecure: Boolean
    get() = value.startsWith("https://")

  override fun equals(other: Any?): Boolean = other is HomeAddress && other.value == value

  override fun hashCode(): Int = value.hashCode()

  override fun toString(): String = value

  companion object {
    /**
     * [typed] as an address, or null when it isn't one or is plain http to a public host. Without a
     * scheme, a name or number on a home's own network gets http and Home Assistant's port, and
     * anything else https.
     */
    fun parse(typed: String): HomeAddress? {
      val text = typed.trim()
      if (text.isEmpty() || text.any { it.isWhitespace() }) return null
      val bare = "://" !in text
      val url =
        runCatching { Url(if (bare) "http://$text" else text) }
          .getOrNull()
          ?.takeIf { it.host.isNotBlank() } ?: return null
      if (url.user != null || url.password != null) return null
      val local = isLocal(url.host)
      val secure =
        when {
          bare -> !local
          url.protocol == URLProtocol.HTTPS -> true
          url.protocol == URLProtocol.HTTP -> false
          else -> return null
        }
      if (!secure && !local) return null
      val host = if (':' in url.host && !url.host.startsWith("[")) "[${url.host}]" else url.host
      val port =
        when {
          url.specifiedPort != 0 -> ":${url.specifiedPort}"
          bare && local -> ":$HOME_ASSISTANT_PORT"
          else -> ""
        }
      return HomeAddress("${if (secure) "https" else "http"}://${host.lowercase()}$port")
    }

    /** Whether [host] is on this machine or a private network. */
    internal fun isLocal(host: String): Boolean {
      val name = host.lowercase().removeSurrounding("[", "]").trimEnd('.')
      if (':' in name) {
        // Loopback, unique local (fc00::/7) and link local (fe80::/10).
        return name == "::1" ||
          name.startsWith("fc") ||
          name.startsWith("fd") ||
          Regex("fe[89ab].*").matches(name)
      }
      val parts = name.split('.')
      val numbers = parts.map { it.toIntOrNull() }
      if (parts.size == 4 && numbers.all { it != null && it in 0..255 }) {
        val (a, b) = numbers.map { it!! }
        return a == 127 ||
          a == 10 ||
          (a == 192 && b == 168) ||
          (a == 172 && b in 16..31) ||
          (a == 169 && b == 254) ||
          // Shared address space: what Tailscale gives.
          (a == 100 && b in 64..127)
      }
      // A single name is one the network's own router knows, never a public one.
      return parts.size == 1 || LOCAL_SUFFIXES.any { name.endsWith(it) }
    }

    private val LOCAL_SUFFIXES =
      listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localhost")
    private const val HOME_ASSISTANT_PORT = 8123
  }
}
