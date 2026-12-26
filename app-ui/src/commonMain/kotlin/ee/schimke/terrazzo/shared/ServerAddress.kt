package ee.schimke.terrazzo.shared

import io.ktor.http.URLProtocol
import io.ktor.http.Url

/**
 * What [typed] means as a server address when it names no scheme: `https`, or with [localHttp]
 * `http` for a device on the home network, which seldom has a certificate.
 */
internal fun serverAddress(typed: String, localHttp: Boolean = false): String {
  val text = typed.trim()
  if (text.isEmpty() || "://" in text) return text
  val host = runCatching { Url("http://$text").host }.getOrDefault("")
  return if (localHttp && isHomeNetworkHost(host)) "http://$text" else "https://$text"
}

/**
 * Whether [value] is a Home Assistant address to sign in to: `https://` anywhere, and with
 * [localHttp] also `http://` on the home network, which is how Home Assistant answers until someone
 * sets up HTTPS. A token never goes over plain HTTP to a public address, as on the phone
 * (`LanConnectionPolicy`). A web page can't open `http://` from `https://`, so only the desktop app
 * asks for [localHttp].
 */
internal fun validServerUrl(value: String, localHttp: Boolean = false): Boolean =
  serverUrlProblem(value, localHttp) == null

/** What is wrong with [value] as an address to sign in to, or null when nothing is. */
internal fun serverUrlProblem(value: String, localHttp: Boolean = false): String? {
  val trimmed = value.trim()
  val scheme = trimmed.substringBefore("://", "")
  val authority = trimmed.substringAfter("://", "").takeWhile { it !in "/?#" }
  val example = if (localHttp) "http://homeassistant.local:8123" else "https://home.example.com"
  val malformed = "Enter the whole address, such as $example."
  if (scheme !in setOf("http", "https") || authority.isBlank() || trimmed.any(Char::isWhitespace))
    return malformed
  val url = runCatching { Url(trimmed) }.getOrNull() ?: return malformed
  if (
    url.host.isBlank() ||
      url.user != null ||
      url.password != null ||
      url.fragment.isNotEmpty() ||
      url.encodedQuery.isNotEmpty()
  )
    return malformed
  return when {
    url.protocol == URLProtocol.HTTPS -> null
    !localHttp ->
      "Needs a secure address, one that starts with https://. Home Assistant shows yours under " +
        "Settings → System → Network."
    isHomeNetworkHost(url.host) -> null
    else -> "Use https:// for an address outside your home network."
  }
}

/** Names routers and mDNS give devices on a home network, and nothing on the internet. */
private val HOME_SUFFIXES = listOf(".local", ".home.arpa", ".lan", ".home", ".internal")

/**
 * Whether [host] is on this device's own network: a loopback, private or link-local address, a bare
 * name (`homeassistant`) or one under [HOME_SUFFIXES].
 */
internal fun isHomeNetworkHost(host: String): Boolean {
  val name = host.trim().trimEnd('.').lowercase()
  if (name.isEmpty()) return false
  if (':' in name) {
    val address = name.removeSurrounding("[", "]")
    // Loopback, link-local (fe80::/10) and unique local (fc00::/7).
    return address == "::1" ||
      Regex("fe[89ab][0-9a-f]:.*").matches(address) ||
      Regex("f[cd][0-9a-f]{2}:.*").matches(address)
  }
  val parts = name.split('.')
  if (parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }) {
    val octets = parts.map { it.toIntOrNull() ?: return false }
    if (octets.size != 4 || octets.any { it > 255 }) return false
    return when (octets[0]) {
      10,
      127 -> true
      172 -> octets[1] in 16..31
      192 -> octets[1] == 168
      169 -> octets[1] == 254
      else -> false
    }
  }
  return '.' !in name || HOME_SUFFIXES.any(name::endsWith)
}
