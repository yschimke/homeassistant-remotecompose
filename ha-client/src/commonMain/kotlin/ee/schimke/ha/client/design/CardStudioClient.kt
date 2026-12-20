@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)

package ee.schimke.ha.client.design

import ee.schimke.ha.client.networkErrorsAsExceptions
import ee.schimke.ha.client.orFactory
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeInnerCard
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.*

/**
 * An app session's authoring client. A design server elsewhere (ha.coo.ee) never receives a Home
 * Assistant access token; a Home Assistant's own design add-on ([throughHomeAssistant]) is reached
 * through that Home Assistant, which already holds it.
 */
class CardStudioClient
private constructor(
  private val base: String,
  engine: HttpClientEngine?,
  /** Sent as the bearer of every request that names none: the Home Assistant's own token. */
  homeAssistantToken: (suspend () -> String)?,
  /** How errors name this server to the person: its host, and what it is when that's not plain. */
  private val server: String = serverLabel(base),
) {
  constructor(
    serverUrl: String,
    engine: HttpClientEngine? = null,
  ) : this(studioServerUrl(serverUrl), engine, null)

  private val http = engine.orFactory(null).create { configure(homeAssistantToken) }

  companion object {
    /**
     * The design add-on of the Home Assistant at [haBaseUrl], through its Terrazzo integration
     * ([privateDesignServerUrl]), with that Home Assistant's [accessToken] on every request. Its
     * scheme is the Home Assistant's own.
     */
    fun throughHomeAssistant(
      haBaseUrl: String,
      accessToken: suspend () -> String,
      engine: HttpClientEngine? = null,
    ): CardStudioClient =
      privateDesignServerUrl(haBaseUrl).let { base ->
        CardStudioClient(base, engine, accessToken, "${serverLabel(base)} (Card Designs add-on)")
      }
  }

  suspend fun seed(card: CardConfig, snapshot: HaSnapshot): JsonObject =
    request("/api/studio/seed", cardPreviewData(card, snapshot))

  /** The private add-on's configured library upstream, validated before any data is sent. */
  suspend fun upstreamServer(): String {
    val response = http.get(base + "/api/studio/upstream")
    if (!response.status.isSuccess())
      throw CardStudioException(response.status.value, server = server)
    val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
    return studioServerUrl(json.getValue("url").jsonPrimitive.content)
  }

  /**
   * Start a cloud agent session for this card: its owner capability. The agent joins with the code
   * the relay shows ([ee.schimke.ha.client.agent.AgentRelayClient]); no Home Assistant token is
   * sent.
   */
  suspend fun startAgentSession(
    document: JsonObject,
    instruction: String,
    /** The person's agent link: the request goes straight to their agent, with no code. */
    agentLink: String? = null,
  ): String = startAgentSessionAccess(document, instruction, agentLink).ownerToken

  /** [startAgentSession], with the agents' capability too: what Copy prompt hands them. */
  suspend fun startAgentSessionAccess(
    document: JsonObject,
    instruction: String,
    agentLink: String? = null,
  ): ee.schimke.ha.client.agent.AgentRelayClient.Started =
    request(
        "/api/studio/agent-sessions",
        buildJsonObject {
          put("document", document)
          put("instruction", instruction)
          if (agentLink != null) put("agentLink", agentLink)
        },
      )
      .let {
        ee.schimke.ha.client.agent.AgentRelayClient.Started(
          it.getValue("ownerToken").jsonPrimitive.content,
          it["agentToken"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
      }

  suspend fun agentSessionDraft(ownerToken: String): Pair<JsonObject, Long> {
    val response = http.get(base + "/api/studio/agent-session") { bearer(ownerToken) }
    if (response.status == HttpStatusCode.NotFound) throw CardStudioException(410, server = server)
    if (!response.status.isSuccess())
      throw CardStudioException(response.status.value, server = server)
    val result = Json.parseToJsonElement(response.bodyAsText()).jsonObject
    return result.getValue("document").jsonObject to result.getValue("revision").jsonPrimitive.long
  }

  /** Retrieve a session image by key with the owner's capability, and verify its digest. */
  suspend fun agentSessionAsset(ownerToken: String, key: String, sha256: String): ByteArray {
    require(Regex("[A-Za-z0-9_-]{1,80}").matches(key))
    require(Regex("[0-9a-f]{64}").matches(sha256))
    val response =
      http.get(base + "/api/studio/agent-asset?key=" + key.encodeURLParameter()) {
        bearer(ownerToken)
      }
    if (!response.status.isSuccess())
      throw CardStudioException(response.status.value, server = server)
    val bytes = response.bodyAsBytes()
    require(bytes.size <= 1024 * 1024 && Sha256.hex(bytes) == sha256) { "Invalid session image." }
    return bytes
  }

  /**
   * The agent's draft at [revision] (the one loaded, which "Use it" publishes) built as a template
   * for [key]: the bytes to play with the card's live values. Throws [CardStudioException] with 422
   * (and why) for a draft that can't be used as it is, 409 when a newer draft has replaced it.
   */
  suspend fun agentSessionPreview(ownerToken: String, key: DesignKey, revision: Long): ByteArray {
    val response =
      http.post(base + "/api/studio/agent-session/preview") {
        bearer(ownerToken)
        contentType(ContentType.Application.Json)
        setBody(
          buildJsonObject {
            put("key", Json.encodeToJsonElement(DesignKey.serializer(), key))
            put("revision", revision)
          }
            .toString(),
        )
      }
    if (response.status == HttpStatusCode.NotFound) throw CardStudioException(410, server = server)
    if (!response.status.isSuccess())
      throw CardStudioException(response.status.value, response.bodyAsText().take(600), server)
    return response.bodyAsBytes()
  }

  suspend fun revokeAgentSession(ownerToken: String) {
    val response = http.delete(base + "/api/studio/agent-session") { bearer(ownerToken) }
    if (response.status == HttpStatusCode.NotFound) return // Already expired or revoked.
    if (!response.status.isSuccess())
      throw CardStudioException(response.status.value, server = server)
  }

  /** A short-lived capability link; permanent creation still requires browser sign-in. */
  suspend fun handoff(document: JsonObject): String {
    val response = request("/api/studio/handoffs", document)
    val path = response["path"]?.jsonPrimitive?.content ?: error("Missing editor link")
    require(Regex("/studio/[a-zA-Z0-9_-]{32}").matches(path)) { "Invalid editor link" }
    return base + path
  }

  /** Recover an expired preview contract without losing the person's design edits. */
  suspend fun openDraft(
    document: JsonObject,
    card: CardConfig,
    snapshot: HaSnapshot,
  ): CardStudioHandoff {
    try {
      return CardStudioHandoff(document, handoff(document))
    } catch (e: CardStudioException) {
      if (e.status != HttpStatusCode.Gone.value) throw e
    }
    val refreshed = refreshCardDraft(document, seed(card, snapshot))
    return CardStudioHandoff(refreshed, handoff(refreshed))
  }

  /**
   * Opens [document] in UI Builder for the person [token] (the design server's device token)
   * belongs to, with no web sign-in: the server creates the design, shares it with them and records
   * it as theirs to publish. Recovers an expired preview contract as [openDraft] does.
   */
  suspend fun openAsUser(
    token: String,
    document: JsonObject,
    card: CardConfig,
    snapshot: HaSnapshot,
    assets: Map<String, ByteArray> = emptyMap(),
  ): CardStudioOpened {
    try {
      return open(token, document, assets)
    } catch (e: CardStudioException) {
      if (e.status != HttpStatusCode.Gone.value) throw e
    }
    return open(token, refreshCardDraft(document, seed(card, snapshot)), assets)
  }

  private suspend fun open(
    token: String,
    document: JsonObject,
    assets: Map<String, ByteArray>,
  ): CardStudioOpened {
    val response =
      http.post(base + "/api/studio/open") {
        bearer(token)
        contentType(ContentType.Application.Json)
        setBody(
          if (assets.isEmpty()) document.toString()
          else
            buildJsonObject {
              put("document", document)
              putJsonObject("assetData") {
                assets.forEach { (key, bytes) -> put(key, Base64.encode(bytes)) }
              }
            }
              .toString(),
        )
      }
    if (!response.status.isSuccess()) {
      // A 502 is the design server's own words for which step failed, never preview values.
      val reason =
        response.bodyAsText().take(300).takeIf { response.status == HttpStatusCode.BadGateway }
      throw CardStudioException(response.status.value, reason, server)
    }
    val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
    val url = body["url"]?.jsonPrimitive?.contentOrNull ?: error("Missing editor link")
    require(isEditorLink(url)) { "Invalid editor link" }
    return CardStudioOpened(
      document,
      url,
      body["handoff"]?.jsonPrimitive?.contentOrNull ?: error("Missing handoff"),
    )
  }

  /**
   * The UI Builder designs the design server opened for the person [token] (the design server's
   * device token) belongs to, newest first: what they can publish. Those seeded for another card
   * type are left out when [cardType] is given.
   */
  suspend fun studioDesigns(token: String, cardType: String? = null): List<StudioDesign> {
    val response = http.get(base + "/api/my/studio") { bearer(token) }
    if (!response.status.isSuccess())
      throw CardPublishException(response.status.value, server = server)
    return Json.parseToJsonElement(response.bodyAsText()).jsonArray.mapNotNull { element ->
      val item = element.jsonObject
      StudioDesign(
          designId = item["designId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
          cardType = item["cardType"]?.jsonPrimitive?.contentOrNull,
          handoff = item["handoff"]?.jsonPrimitive?.contentOrNull,
        )
        .takeIf { cardType == null || it.cardType == null || it.cardType == cardType }
    }
  }

  /**
   * Publish UI Builder design [designId] privately for [key]'s card, in each theme of its card
   * style, under [variant] (one of its own by default, so another card's design for the same key
   * stays): only the person [token] belongs to sees it. Returns its stable design id
   * (`user:<designId>`), the skin a card is switched to.
   */
  suspend fun publishPrivately(
    token: String,
    designId: String,
    key: DesignKey,
    variant: String = privateVariant(designId),
  ): String {
    val response =
      http.post(base + "/api/my/designs") {
        bearer(token)
        contentType(ContentType.Application.Json)
        setBody(
          buildJsonObject {
            put("designId", designId)
            put("key", Json.encodeToJsonElement(DesignKey.serializer(), key))
            put("variant", variant)
          }
            .toString(),
        )
      }
    if (!response.status.isSuccess()) {
      // A refusal for the design itself names what in it the app can't play: the design
      // server's own words about its structure, never preview values.
      val reason =
        response.bodyAsText().take(300).takeIf {
          response.status == HttpStatusCode.UnprocessableEntity
        }
      throw CardPublishException(response.status.value, reason, server)
    }
    val entry = Json.parseToJsonElement(response.bodyAsText()).jsonObject["entry"]?.jsonObject
    return entry?.get("designId")?.jsonPrimitive?.contentOrNull
      ?: DesignEntry.userDesignId(designId)
  }

  private fun io.ktor.client.request.HttpRequestBuilder.bearer(token: String) {
    header(HttpHeaders.Authorization, "Bearer ${token.trim()}")
  }

  private suspend fun request(path: String, body: JsonObject): JsonObject {
    val response =
      http.post(base + path) {
        contentType(ContentType.Application.Json)
        setBody(body.toString())
      }
    if (!response.status.isSuccess())
      throw CardStudioException(response.status.value, server = server)
    return Json.parseToJsonElement(response.bodyAsText()).jsonObject
  }

  fun close() = http.close()
}

data class CardStudioHandoff(val document: JsonObject, val url: String)

/**
 * A draft [CardStudioClient.openAsUser] opened: the [document] it sent, the editor [url], already
 * shared with the person, and the [handoff] its design is recorded under.
 */
data class CardStudioOpened(val document: JsonObject, val url: String, val handoff: String)

/**
 * A UI Builder design the design server opened for this person, for [cardType]'s card, from card
 * studio handoff [handoff] (the token at the end of [CardStudioClient.handoff]'s link).
 */
data class StudioDesign(val designId: String, val cardType: String?, val handoff: String? = null)

/**
 * Which of [designs] (newest first) to publish for a card whose studio opened [opened] handoffs:
 * the newest opened from this card, else the only one there is. Null when it isn't clear, rather
 * than another card's design.
 */
fun designForCard(designs: List<StudioDesign>, opened: Collection<String>): StudioDesign? =
  designs.firstOrNull { it.handoff != null && it.handoff in opened } ?: designs.singleOrNull()

/** The handoff token in a link [CardStudioClient.handoff] returned. */
fun handoffToken(url: String): String = url.substringAfterLast('/')

/**
 * The variant a card studio design publishes under: its own (`mine-` and a hash of its UI Builder
 * id), so designs for two cards of the same key sit side by side, and republishing one replaces
 * only it.
 */
fun privateVariant(designId: String): String =
  "mine-" + Sha256.hex(designId.encodeToByteArray()).take(12)

/**
 * How an error names the design server at [base]: its host, with the port only when it isn't the
 * scheme's own.
 */
fun serverLabel(base: String): String =
  runCatching { Url(base) }
    .getOrNull()
    ?.takeIf { it.host.isNotBlank() }
    ?.let { if (it.port == it.protocol.defaultPort) it.host else "${it.host}:${it.port}" } ?: base

/** Whether [e] is a design server answering that it has no such route: 404, or not installed. */
fun isServerNotFound(e: Throwable): Boolean =
  (e is CardStudioException && e.status == 404) || (e is CardPublishException && e.status == 404)

/**
 * Why a private publish failed, in words for the person; never echoes preview data. [server] names
 * the design server that answered ([serverLabel]).
 */
class CardPublishException(val status: Int, reason: String? = null, val server: String? = null) :
  IllegalStateException(
    when (status) {
      401 -> "The design server didn't accept this device's sign-in. Sign in again in Settings."
      403 -> "Only a design you made or edit in UI Builder can be published."
      404 ->
        if (server != null)
          "Publishing isn't available at $server. Update it or choose another design server."
        else "This design server can't publish designs. Update it or choose another server."
      422 -> reason ?: "That design can't be used for this card."
      503 -> "UI Builder is not configured on this design server."
      else ->
        "Publishing failed ($status)${server?.let { " at $it" }.orEmpty()}. " +
          "Check the design server and try again."
    },
  )

/**
 * Safe, actionable errors; server response bodies may contain private preview text. [server] names
 * the design server that answered ([serverLabel]).
 */
class CardStudioException(val status: Int, reason: String? = null, val server: String? = null) :
  IllegalStateException(
    when (status) {
      401 -> "The design server didn't accept this device's sign-in. Sign in again."
      403 -> "Only a Home Assistant administrator can open designs on its design server."
      502 -> reason ?: "UI Builder couldn't open this draft. Try again."
      422 -> reason ?: "This draft can't be used as it is."
      409 -> "Your agent sent a newer draft. Loading it…"
      404 ->
        if (server != null)
          "Card Studio isn't available at $server. Update it or choose another design server."
        else "This design server does not support Card Studio. Update it or choose another server."
      410 -> "This preview expired. Refresh preview data and try again."
      429 -> "Too many pending previews. Wait a little and try again."
      503 -> "UI Builder is not configured on this design server."
      400 -> "The card draft was rejected. Reset the draft and try again."
      else ->
        "Design server request failed ($status)${server?.let { " at $it" }.orEmpty()}. " +
          "Check server access and try again."
    },
  )

/** Replace preview values and the expiring id while preserving all design/layout edits. */
fun refreshCardDraft(document: JsonObject, freshSeed: JsonObject): JsonObject {
  val oldState = document["stateVariables"]!!.jsonObject
  val freshState = freshSeed["stateVariables"]!!.jsonObject
  require(
    freshState.all { (name, value) ->
      oldState[name]?.jsonObject?.minus("initialValue") == value.jsonObject - "initialValue"
    },
  ) {
    "The card's bindings changed. Reset the draft to use its new contract."
  }
  require(
    document["schema"] == freshSeed["schema"] && document["catalogPin"] == freshSeed["catalogPin"],
  ) {
    "The card's catalog changed. Reset the draft to use the new catalog."
  }
  val refreshed =
    JsonObject(
      document +
        mapOf(
          "id" to freshSeed["id"]!!,
          "stateVariables" to JsonObject(freshState + (oldState - freshState.keys)),
        ),
    )
  validateCardDraft(freshSeed, refreshed)
  return refreshed
}

private fun io.ktor.client.HttpClientConfig<*>.configure(
  homeAssistantToken: (suspend () -> String)?,
) {
  followRedirects = false
  install(HttpTimeout) { requestTimeoutMillis = 30_000 }
  networkErrorsAsExceptions()
  if (homeAssistantToken != null) {
    install(
      createClientPlugin("HomeAssistantBearer") {
        onRequest { request, _ ->
          if (request.headers[HttpHeaders.Authorization] == null) {
            request.header(HttpHeaders.Authorization, "Bearer ${homeAssistantToken()}")
          }
        }
      },
    )
  }
}

/** Where a Home Assistant's Terrazzo integration serves its design add-on's API. */
const val PRIVATE_DESIGNS_PATH = "/api/terrazzo/designs"

/** The design add-on's API on the Home Assistant at [haBaseUrl] ([PRIVATE_DESIGNS_PATH]). */
/**
 * Whether [url], the editor link `/api/studio/open` answered, is one the app can open: an absolute
 * http(s) URL (ha.coo.ee's), or a page on this server named by its root-relative path
 * (`/ui-builder/<id>`, a Home Assistant add-on's, which only the integration's one-time link opens
 * through ingress: [ee.schimke.ha.client.HaClient.terrazzoDesignLink]).
 */
internal fun isEditorLink(url: String): Boolean =
  if (url.startsWith("/")) !url.startsWith("//") && '\\' !in url
  else
    (url.startsWith("https://") || url.startsWith("http://")) &&
      Url(url).protocol.let { it == URLProtocol.HTTPS || it == URLProtocol.HTTP }

fun privateDesignServerUrl(haBaseUrl: String): String =
  haBaseUrl.trim().trimEnd('/') + PRIVATE_DESIGNS_PATH

/** Settings also accept the existing library URL, which ends in /designs/v1. */
fun studioServerUrl(value: String): String {
  val base = value.trim().trimEnd('/').removeSuffix("/designs/v1")
  require(!base.any(Char::isWhitespace)) { "The design server URL must not contain whitespace." }
  val url = Url(base)
  require(
    url.protocol == URLProtocol.HTTPS &&
      url.host.isNotBlank() &&
      url.user == null &&
      url.password == null &&
      url.fragment.isEmpty() &&
      url.encodedQuery.isEmpty(),
  ) {
    "Use an HTTPS design server URL without credentials or query parameters."
  }
  return base
}

/**
 * The card a studio design is made for: a Remote Compose card's (`custom:remote-compose-card`)
 * inner card, which is what every host keys, binds and draws its design as
 * (`RemoteComposeCardConverter.designDelegate`), else [card] itself. Its entity is the design's
 * `<domain>.s0` slot, and its type the studio design's card type.
 */
fun studioCard(card: CardConfig): CardConfig = remoteComposeInnerCard(card) ?: card

/**
 * Preview only the selected card ([studioCard]: a Remote Compose card previews as the card it
 * wraps). Entity ids become positional slots, and attributes are explicitly limited to presentation
 * values. Entity-picture URLs, signed image attributes and unrelated entities stay local.
 */
fun cardPreviewData(selected: CardConfig, snapshot: HaSnapshot): JsonObject {
  val card = studioCard(selected)
  val slots = CardDesignSlots.slotMap(card)
  fun clean(value: JsonElement): JsonElement =
    when (value) {
      is JsonObject ->
        JsonObject(
          value
            .filterKeys { it in CARD_FIELDS }
            .mapValues { (key, v) ->
              if (key == "entity" && v is JsonPrimitive)
                JsonPrimitive(slots[v.content] ?: v.content)
              else if (key == "entities" && v is JsonArray)
                JsonArray(
                  v.map { row ->
                    if (row is JsonPrimitive) JsonPrimitive(slots[row.content] ?: row.content)
                    else clean(row)
                  },
                )
              else clean(v)
            },
        )
      is JsonArray -> JsonArray(value.map(::clean))
      else -> value
    }
  return buildJsonObject {
    put("card", clean(card.raw))
    putJsonObject("states") {
      slots.forEach { (id, slot) ->
        snapshot.states[id]?.let { state ->
          putJsonObject(slot) {
            put("state", state.state)
            put("attributes", JsonObject(state.attributes.filterKeys { it in PREVIEW_ATTRIBUTES }))
          }
        }
      }
    }
  }
}

private val PREVIEW_ATTRIBUTES = setOf("friendly_name", "unit_of_measurement", "device_class")
private val CARD_FIELDS =
  setOf(
    "type",
    "entity",
    "entities",
    "cards",
    "elements",
    "name",
    "title",
    "heading",
    "content",
    "min",
    "max",
    "unit",
    "icon",
    "show_header_toggle",
    "columns",
    "rows",
  )
