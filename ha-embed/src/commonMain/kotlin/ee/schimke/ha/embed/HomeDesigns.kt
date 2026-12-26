package ee.schimke.ha.embed

import ee.schimke.ha.client.DESIGN_ACCOUNT_PATH
import ee.schimke.ha.client.design.DesignRepository
import ee.schimke.ha.client.design.DesignServerConfig
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignQuery
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.design.InMemoryDesignStore
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.cardDevice
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.terrazzo.shared.canPlayWithCmp
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** A card's look, as asked for. Holds what kind of card it is, never whose entity or its state. */
internal data class DesignRequest(
  /** The card's shape: its type, its entity's domain and class, the style. */
  val key: DesignKey?,
  val designId: String? = null,
  val url: String? = null,
  /** The card with its entities replaced by `light.s0`, for a library design by id. */
  val card: JsonObject,
  val style: String,
  val dark: Boolean,
  /** The card's device, to pick a design made for its model. Compared on the device alone. */
  val device: DeviceInfo? = null,
)

/**
 * Card designs from a design server: Remote Compose documents with room for a card's values, which
 * the app fills in itself. The server hears a card's shape alone. A design is kept on the device
 * and asked for again once each time the app runs, so a design changed on the server reaches the
 * app without an update, and a card draws offline.
 */
internal class HomeDesigns(
  private val server: String?,
  private val http: HttpClient,
  private val storage: HomeStorage,
  private val log: (String) -> Unit = {},
) {
  private val lock = Mutex()
  private val fresh = mutableMapOf<DesignRequest, ByteArray?>()
  private val downloads = Semaphore(4)

  /** What is in hand without waiting. */
  fun peek(request: DesignRequest): ByteArray? = fresh[request]

  /** The design kept from before, then the server's if it differs; null when there is none. */
  fun design(request: DesignRequest, home: Home): Flow<ByteArray?> = flow {
    val known = lock.withLock { request in fresh }
    if (known) return@flow emit(lock.withLock { fresh[request] })
    // A person's own design is private to them: read from their home each time, not kept here.
    val private = request.designId.isPrivate()
    val name = "design-" + Sha256.hex(request.toString().encodeToByteArray())
    val saved = if (private) null else storage.read(name)?.takeIf(::playable)
    if (saved != null) emit(saved)
    val fetched =
      try {
        downloads.withPermit { fetch(request, home) }?.takeIf(::playable)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        log("no design from the server: ${e.message}")
        // Not remembered, so the card asks again the next time it is shown.
        if (saved == null) emit(null)
        return@flow
      }
    lock.withLock { fresh[request] = fetched ?: saved }
    if (fetched != null && !private && !fetched.contentEquals(saved)) storage.write(name, fetched)
    if (saved == null || fetched != null) emit(fetched)
  }

  private suspend fun fetch(request: DesignRequest, home: Home): ByteArray? =
    when {
      request.url != null -> call(HttpMethod.Get, request.url)
      request.designId.isPrivate() -> privateDesign(request, home)
      server == null -> null
      request.designId != null ->
        named(
          call(HttpMethod.Post, "$server/api/cards/resolve") {
            put("card", request.card)
            put("cardStyle", request.style)
            put("dark", request.dark)
            put("designId", request.designId)
          },
        )
      request.key != null ->
        named(
          call(
            HttpMethod.Post,
            "$server/designs/v1/generate",
            json.encodeToString(DesignKey.serializer(), request.key),
          ),
        )
      else -> null
    }

  /** The document an answer names by its hash, checked against it. */
  private suspend fun named(answer: ByteArray?): ByteArray? {
    val body = json.parseToJsonElement((answer ?: return null).decodeToString()) as? JsonObject
    val sha = (body?.get("sha256") as? JsonPrimitive)?.contentOrNull ?: return null
    check(SHA.matches(sha)) { "not a hash" }
    val blob = call(HttpMethod.Get, "$server/designs/v1/blobs/$sha.rc") ?: return null
    check(Sha256.hex(blob) == sha) { "a design that isn't the one named" }
    return blob
  }

  /** A design published to the person's own account, which their Home Assistant is linked to. */
  private suspend fun privateDesign(request: DesignRequest, home: Home): ByteArray? {
    val key = request.key ?: return null
    val id = request.designId ?: return null
    // Only for the address and the token: the home itself decides what they are.
    val source = home.picture(DESIGN_ACCOUNT_PATH) ?: return null
    val repository =
      DesignRepository(
        DesignServerConfig(
          baseUrl = source.url ?: return null,
          allowUnsigned = true,
          choice = listOf(DesignQuery(designId = id)),
          token = { source.bearer.orEmpty() },
        ),
        InMemoryDesignStore(),
        http,
        clock = { Clock.System.now().toEpochMilliseconds() },
      )
    repository.refresh(force = true)
    return repository.byDesign(id, key, request.device)
  }

  private suspend fun call(
    method: HttpMethod,
    url: String,
    body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
  ): ByteArray? = call(method, url, buildJsonObject(body).toString())

  private suspend fun call(method: HttpMethod, url: String, body: String? = null): ByteArray? =
    http
      .prepareRequest {
        this.method = method
        url(url)
        if (body != null) {
          // Plain text: a browser then sends it to another site without asking first.
          contentType(ContentType.Text.Plain)
          setBody(body)
        }
      }
      .execute { response ->
        if (response.status == HttpStatusCode.NotFound) return@execute null
        check(response.status.isSuccess()) { "the server answered ${response.status.value}" }
        response.bodyAsChannel().readBuffer(MAX_BYTES + 1L).readByteArray().also {
          check(it.size <= MAX_BYTES) { "a design over ${MAX_BYTES / 1024 / 1024} MB" }
        }
      }

  internal companion object {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private val SHA = Regex("[0-9a-f]{64}")
    private val json = Json { ignoreUnknownKeys = true }

    /** Its pictures are the host's to fetch, as the card's own are. */
    private fun playable(bytes: ByteArray) = canPlayWithCmp(bytes, hostPictures = true)

    private fun String?.isPrivate() = this != null && startsWith(DesignEntry.userDesignId(""))

    /** What to ask for to draw [card], or null when only the app itself can. */
    fun request(
      card: CardConfig,
      snapshot: HaSnapshot,
      style: String,
      dark: Boolean,
      designId: String?,
      url: String?,
    ): DesignRequest? {
      val theme = ThemeStyle.entries.first()
      val cardStyle = HaUberTheme.byId(style)
      val key = runCatching {
        if (designId == null) {
          CardDesignTemplates.keyFor(card, snapshot, theme, dark, cardStyle = cardStyle)
        } else {
          CardDesignTemplates.selectedDesignKeyFor(
            card,
            snapshot,
            theme,
            dark,
            cardStyle = cardStyle,
          )
        }
      }
        .getOrNull()
      if (key == null && designId == null && url == null) return null
      val device = if (designId.isPrivate()) cardDevice(card, snapshot) else null
      return DesignRequest(key, designId, url, anonymous(card), style, dark, device)
    }

    private fun anonymous(card: CardConfig): JsonObject = buildJsonObject {
      val slots =
        CardDesignSlots.slotEntries(card).orEmpty().mapIndexed { index, entry ->
          CardDesignSlots.slotId(CardDesignSlots.domainOf(entry.entityId), index)
        }
      put("type", card.type)
      if (card.raw["entity"] != null && slots.isNotEmpty()) put("entity", slots.first())
      else if (slots.isNotEmpty()) put("entities", JsonArray(slots.map(::JsonPrimitive)))
    }
  }
}
