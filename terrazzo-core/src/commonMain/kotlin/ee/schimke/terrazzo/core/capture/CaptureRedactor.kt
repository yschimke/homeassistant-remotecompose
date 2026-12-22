package ee.schimke.terrazzo.core.capture

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Takes out of a capture what would let its reader into the home: access tokens, signed picture
 * URLs, codes and passwords, the home's address and its location. What is left (names, states,
 * pictures) is still private; see docs/testing/session-capture.md.
 *
 * Every secret it takes out of a value it remembers, so [bytes] can blank the same one where a
 * document has it baked in.
 */
class CaptureRedactor(
  origins: Collection<String> = emptyList(),
  secrets: Collection<String> = emptyList(),
) {
  private val hosts = LinkedHashSet<String>()
  private val known = LinkedHashSet<String>()

  /** Secrets too short to look for inside other text (a PIN), so only a whole string is one. */
  private val short = LinkedHashSet<String>()

  init {
    origins.forEach(::addOrigin)
    secrets.forEach(::addSecret)
  }

  /** The home's address (`https://ha.example:8123`), under any of its names. */
  fun addOrigin(url: String) {
    val authority = url.substringAfter("://", "").substringBefore('/').substringAfterLast('@')
    if (authority.length < MIN_SECRET) return
    hosts += authority
    authority
      .substringBeforeLast(':')
      .takeIf { it.length >= MIN_SECRET && !it.startsWith('[') }
      ?.let(hosts::add)
  }

  fun addSecret(value: String) {
    if (value.length >= MIN_SECRET) known += value else if (value.isNotEmpty()) short += value
  }

  /** [element] without its secrets; [key] is the field it is the value of. */
  fun json(element: JsonElement, key: String? = null): JsonElement =
    when {
      element is JsonNull -> element
      key != null && isSecretKey(key) -> {
        if (element is JsonPrimitive) addSecret(element.content)
        JsonPrimitive(REDACTED)
      }
      element is JsonObject -> obj(element)
      element is JsonArray -> JsonArray(element.map { json(it) })
      element is JsonPrimitive && element.isString -> JsonPrimitive(text(element.content))
      else -> element
    }

  fun obj(element: JsonObject): JsonObject {
    // A text helper in password mode, and a tag or other event whose value is one.
    val password = (element["mode"] as? JsonPrimitive)?.content == "password"
    return JsonObject(
      element.mapValues { (key, value) ->
        if (password && key in PASSWORD_VALUES) {
          // A document made with it holds it too.
          (value as? JsonPrimitive)
            ?.takeIf { it !is JsonNull && it.content !in NO_VALUE }
            ?.let { addSecret(it.content) }
          JsonPrimitive(REDACTED)
        } else json(value, key)
      },
    )
  }

  /** [value] with the home's address, known secrets and any URL token taken out. */
  fun text(value: String): String {
    var out = value
    if ('=' in out) {
      out =
        SECRET_QUERY.replace(out) { match ->
          val secret = match.groupValues[2]
          addSecret(secret)
          // Which token it was still shows, so a picture that changed still reads as changed.
          "${match.groupValues[1]}x${stableHash(secret)}"
        }
    }
    known.forEach { if (it in out) out = out.replace(it, REDACTED) }
    // Longest first: the host alone is part of the host with its port.
    hosts
      .sortedByDescending { it.length }
      .forEach { host ->
        if (host in out)
          out = if (isWord(host)) out.replace("//$host", "//$HOME") else out.replace(host, HOME)
      }
    return out
  }

  /**
   * A picture's name in a capture: [text], and without the home's origin, so the same picture has
   * one name whether a card gave its path or the app resolved it.
   */
  fun imageUrl(url: String): String {
    val clean = text(url)
    val rest = clean.substringAfter("://", "")
    return if (rest.startsWith("$HOME/")) rest.removePrefix(HOME) else clean
  }

  /**
   * [bytes] with every known secret and address in it blanked. The same length, since a document
   * counts its strings' bytes.
   */
  fun bytes(bytes: ByteArray): ByteArray {
    val targets =
      (known + hosts.map { if (isWord(it)) "//$it" else it })
        .map { it.encodeToByteArray() }
        .sortedByDescending { it.size }
    var out = bytes
    for (target in targets) {
      var at = out.indexOf(target, 0)
      if (at >= 0 && out === bytes) out = bytes.copyOf()
      while (at >= 0) {
        out.fill('x'.code.toByte(), at, at + target.size)
        at = out.indexOf(target, at + target.size)
      }
    }
    // A document writes a string after its length, four bytes: enough to tell a whole one.
    for (secret in short.map { it.encodeToByteArray() }) {
      val written = byteArrayOf(0, 0, 0, secret.size.toByte()) + secret
      var at = out.indexOf(written, 0)
      if (at >= 0 && out === bytes) out = bytes.copyOf()
      while (at >= 0) {
        out.fill('x'.code.toByte(), at + 4, at + written.size)
        at = out.indexOf(written, at + written.size)
      }
    }
    return out
  }

  /** A one-word host is also a word (`garage`, or this app's own links), so only after its `//`. */
  private fun isWord(host: String) = '.' !in host && ':' !in host

  companion object {
    const val REDACTED = "REDACTED"

    /** Stands for the home's address. `.invalid` never resolves, so nothing can be sent to it. */
    const val HOME = "home.invalid"

    /** Shorter values are too common to look for elsewhere without damaging other text. */
    private const val MIN_SECRET = 6

    private val SECRET_KEYS =
      setOf(
        "code",
        "pin",
        "usercode",
        "latitude",
        "longitude",
        "gps",
        "authorization",
        "webhook_id",
        "ssid",
        "bssid",
        "ip_address",
        "mac_address",
      )
    private val SECRET_PARTS =
      listOf("token", "password", "passwd", "secret", "api_key", "apikey", "credential")
    /** What Home Assistant says in place of any entity's value, so never a password. */
    private val NO_VALUE = setOf("unknown", "unavailable")
    private val PASSWORD_VALUES = setOf("state", "value", "initial")
    private val SECRET_QUERY =
      Regex("""((?:token|authSig|access_token|sig|signature|key)=)([^&\s"'#)]+)""")

    fun isSecretKey(key: String): Boolean {
      val name = key.lowercase()
      return name in SECRET_KEYS || SECRET_PARTS.any { it in name }
    }

    /** FNV-1a: names a token without giving it away or needing a platform digest. */
    private fun stableHash(value: String): String {
      var hash = 0x811c9dc5.toInt()
      for (c in value) hash = (hash xor c.code) * 0x01000193
      return hash.toUInt().toString(16)
    }

    private fun ByteArray.indexOf(target: ByteArray, from: Int): Int {
      if (target.isEmpty()) return -1
      outer@ for (i in from..size - target.size) {
        for (j in target.indices) if (this[i + j] != target[j]) continue@outer
        return i
      }
      return -1
    }
  }
}
