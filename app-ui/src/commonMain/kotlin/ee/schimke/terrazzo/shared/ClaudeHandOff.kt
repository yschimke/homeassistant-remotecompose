package ee.schimke.terrazzo.shared

/**
 * "Continue in Claude": the dashboard chat handed to the Claude app, which opens a new Claude Code
 * session with [continueInClaudePrompt] filled in. `q` only prefills the message: the person reads
 * it and presses send themselves
 * (https://support.claude.com/en/articles/14898120-open-the-claude-mobile-app-with-a-link).
 */
object ClaudeHandOff {
  /** The Claude app's link: a new Claude Code session. */
  const val APP_URL = "claude://code/new"

  /** Where to go when no app on the device handles [APP_URL]. */
  const val WEB_URL = "https://claude.ai/code/new"

  /** [base] with [prompt] as its `q`. */
  fun url(prompt: String, base: String = APP_URL): String = "$base?q=${percentEncode(prompt)}"
}

/**
 * What Claude is asked to carry on with: the dashboard ([urlPath]; null is the default one), the
 * edit session ([sessionId], when the chat has one) and what the person asked ([request]), and to
 * do it with the Terrazzo Home Assistant tools. Names only: no token, owner capability or URL with
 * credentials goes in, since the link leaves the app and Claude signs in to Home Assistant itself.
 */
fun continueInClaudePrompt(urlPath: String?, sessionId: String?, request: String?): String =
  buildString {
    append("Continue editing my Home Assistant dashboard ")
    append(urlPath?.takeIf { it.isNotBlank() }?.let { "\"$it\"" } ?: "(the default dashboard)")
    append(" with the Terrazzo Home Assistant tools.")
    if (sessionId != null) {
      append(" Use edit session $sessionId: read it with get_edit_session, then submit_draft ")
      append("your changes to that session_id so I can review them in the Terrazzo app.")
    } else {
      append(" Read the dashboard, then submit_draft your changes so I can review them in the ")
      append("Terrazzo app.")
    }
    request
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?.let {
        append("\n\nWhat I asked for: ")
        append(it.take(MAX_REQUEST))
      }
  }

/** The prompt stays well within a link's length. */
private const val MAX_REQUEST = 1_000

/** [text] percent-encoded as UTF-8, leaving only RFC 3986's unreserved characters as they are. */
internal fun percentEncode(text: String): String = buildString {
  for (byte in text.encodeToByteArray()) {
    val c = byte.toInt() and 0xff
    val ch = c.toChar()
    if (ch.isLetterOrDigit() && c < 0x80 || ch == '-' || ch == '.' || ch == '_' || ch == '~')
      append(ch)
    else {
      append('%')
      append(HEX[c shr 4])
      append(HEX[c and 0xf])
    }
  }
}

private const val HEX = "0123456789ABCDEF"
