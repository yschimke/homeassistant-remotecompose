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
 * edit session ([sessionId], when the chat has one) and what the person asked ([request]).
 *
 * The session it opens knows nothing else, so the prompt carries what it needs on its own:
 * - the tools by name, not the connector's, which each person names themselves, and what to do when
 *   they're missing (say so rather than guess);
 * - to read the card guide before writing cards;
 * - to edit only the dashboard: the same connector can open a garage or set a thermostat;
 * - with no [request], to ask what to change before drafting.
 *
 * Names only: no token, owner capability or URL with credentials goes in, since the link leaves the
 * app and Claude signs in to Home Assistant itself.
 */
fun continueInClaudePrompt(urlPath: String?, sessionId: String?, request: String?): String =
  buildString {
    append("Continue editing my Home Assistant dashboard ")
    append(urlPath?.takeIf { it.isNotBlank() }?.let { "\"$it\"" } ?: "(the default dashboard)")
    append(" with my Home Assistant connector's dashboard tools ")
    append(if (sessionId != null) "(get_edit_session, " else "(get_dashboard, ")
    append("get_card_guide, submit_draft). If you don't have them, stop and tell me to connect ")
    append("Home Assistant: add a custom connector at $CONNECTORS_URL for my Home Assistant's ")
    append("Terrazzo MCP address (its internet address followed by $MCP_PATH), sign in as my ")
    append("Home Assistant user, then start a new session.")
    if (sessionId != null) {
      append(" Use edit session $sessionId: read it with get_edit_session and get_card_guide ")
      append("first, then submit_draft your changes to that session_id so I can review them in ")
      append("the Terrazzo app.")
    } else {
      append(" Read the dashboard and get_card_guide first, then submit_draft your changes so I ")
      append("can review them in the Terrazzo app.")
    }
    append(" Only edit the dashboard: don't run actions or change any device's state.")
    val asked = request?.trim()?.takeIf { it.isNotEmpty() }
    if (asked != null) {
      append("\n\nWhat I want: ")
      append(asked.take(MAX_REQUEST))
    } else {
      append("\n\nAsk me what to change before drafting.")
    }
  }

/**
 * [prompt] with the address the missing connector would use, when the app knows Home Assistant's
 * internet address ([externalUrl], as Home Assistant reports it): a cloud session connects from
 * Claude's servers, so a LAN address would not do. It's an address, not a credential: signing in
 * still happens in Home Assistant.
 */
fun withConnectorAddress(prompt: String, externalUrl: String?): String {
  val base = externalUrl?.trim()?.removeSuffix("/")?.takeIf { it.startsWith("https://") }
  return if (base == null) prompt
  else "$prompt\n\nMy Home Assistant's Terrazzo MCP address: $base$MCP_PATH"
}

/** Where a Claude account adds a connector; it reaches sessions started after it's added. */
const val CONNECTORS_URL = "https://claude.ai/customize/connectors"

/** The Terrazzo integration's MCP endpoint, under Home Assistant's address. */
const val MCP_PATH = "/api/terrazzo/mcp"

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
