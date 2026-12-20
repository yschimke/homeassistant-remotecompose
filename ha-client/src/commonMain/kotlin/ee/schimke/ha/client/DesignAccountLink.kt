package ee.schimke.ha.client

import ee.schimke.ha.design.Sha256
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * The Terrazzo integration's link to a card design server account (`terrazzo/design_account`,
 * `custom_components/terrazzo/design_account.py`): the phone, signed in to card designs, hands its
 * device token to Home Assistant once, and every client signed in to that Home Assistant (the web
 * panel, the desktop app, another phone) loads the account's private `user:` designs through
 * [DESIGN_ACCOUNT_PATH] with its own Home Assistant session.
 */
data class DesignAccountStatus(
  val linked: Boolean,
  val login: String? = null,
  /** A digest of the token Home Assistant holds ([designTokenFingerprint]); never the token. */
  val fingerprint: String? = null,
  /** The design server refused the held token the last time it was used. */
  val rejected: Boolean = false,
  /** Whether this user may link or unlink (an administrator). */
  val canLink: Boolean = false,
) {
  companion object {
    fun of(result: JsonObject): DesignAccountStatus {
      fun text(key: String) = (result[key] as? JsonPrimitive)?.contentOrNull
      fun flag(key: String) = (result[key] as? JsonPrimitive)?.booleanOrNull == true
      return DesignAccountStatus(
        linked = flag("linked"),
        login = text("login"),
        fingerprint = text("fingerprint"),
        rejected = flag("rejected"),
        canLink = flag("can_link"),
      )
    }
  }
}

/**
 * Where a client reads the linked account's designs on Home Assistant: `DesignRepository`'s base.
 */
const val DESIGN_ACCOUNT_PATH = "/api/terrazzo/account-designs"

/** The only design server Home Assistant links an account on (`design_account_route.UPSTREAM`). */
const val DESIGN_ACCOUNT_SERVER = "https://ha.coo.ee"

/** The integration's digest of [token]: the first 16 hex digits of its SHA-256. */
fun designTokenFingerprint(token: String): String = Sha256.hex(token.encodeToByteArray()).take(16)

/**
 * The GitHub login a design server device token was made for (`device|<login>|<expiry>`, base64url,
 * before the signature), or null for anything else. Not a check: the server verifies.
 */
@OptIn(ExperimentalEncodingApi::class)
fun designTokenLoginOf(token: String): String? = runCatching {
  val payload = token.substringBefore('.')
  val decoded =
    Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
      .decode(payload)
      .decodeToString()
      .split('|')
  decoded.takeIf { it.size == 3 && it[0] == "device" }?.get(1)?.takeIf { it.isNotBlank() }
}
  .getOrNull()

/**
 * Whether a client holding design token [token] for [serverUrl] should link it to the Home
 * Assistant whose account [status] this is: only for ha.coo.ee (the one server Home Assistant
 * fetches from, so a token for another server is never sent there), only for an administrator, and
 * never over another account's working link. A link to this same account is refreshed when Home
 * Assistant holds a different token of it, or the one it holds was refused.
 */
fun shouldLinkDesignAccount(
  status: DesignAccountStatus,
  token: String,
  serverUrl: String,
): Boolean {
  if (token.isBlank() || !status.canLink) return false
  if (!isDesignAccountServer(serverUrl)) return false
  if (!status.linked) return true
  val mine = designTokenLoginOf(token)
  if (status.rejected) return true
  if (status.login != null && mine != null && !status.login.equals(mine, ignoreCase = true))
    return false
  return status.fingerprint != designTokenFingerprint(token)
}

/**
 * Whether [serverUrl] (a design server setting: an origin, or its `/designs/v1` API) is ha.coo.ee.
 * Blank counts: it means the hosted default to the shared app UI.
 */
fun isDesignAccountServer(serverUrl: String): Boolean {
  val origin = serverUrl.trim().trimEnd('/').removeSuffix("/designs/v1").trimEnd('/')
  return origin.isEmpty() || origin == DESIGN_ACCOUNT_SERVER
}
