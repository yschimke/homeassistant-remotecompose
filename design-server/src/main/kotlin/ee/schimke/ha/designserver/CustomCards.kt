package ee.schimke.ha.designserver

import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.adapter.AdapterException
import ee.schimke.ha.design.adapter.AdapterHome
import ee.schimke.ha.designs.AdaptedCardDesigner
import ee.schimke.ha.designs.VersionedAdapter
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One card type this server can draw, and what to read from the home before asking it to. */
@Serializable
data class CustomCardAdapter(
  @SerialName("card_type") val cardType: String,
  val integration: String?,
  /** The adapter's hash: a person approves one version of it. */
  val adapter: String,
  /** The integration's WebSocket commands, by the name `reads` answers them under. */
  val reads: Map<String, JsonObject>,
)

@Serializable data class CustomCardAdapters(val adapters: List<CustomCardAdapter>)

/** A custom card's config, its integration's answers, and the home's devices and entities. */
@Serializable
data class CustomCardRequest(
  val card: JsonObject,
  val reads: Map<String, JsonElement> = emptyMap(),
  val entities: List<Entity> = emptyList(),
  val devices: List<Device> = emptyList(),
  val dark: Boolean = false,
  /** The home's own adapter for this card, as its text, instead of one that ships here. */
  val adapter: String? = null,
) {
  @Serializable
  data class Entity(
    @SerialName("entity_id") val entityId: String,
    val name: String? = null,
    @SerialName("device_id") val deviceId: String? = null,
    @SerialName("area_id") val areaId: String? = null,
    @SerialName("device_class") val deviceClass: String? = null,
    val icon: String? = null,
    @SerialName("entity_category") val category: String? = null,
  )

  @Serializable
  data class Device(
    val id: String,
    val name: String? = null,
    val model: String? = null,
    @SerialName("area_id") val areaId: String? = null,
  )

  fun home(): AdapterHome =
    AdapterHome(
      entities =
        entities.map {
          AdapterHome.Entity(
            entityId = it.entityId,
            name = it.name,
            deviceId = it.deviceId,
            areaId = it.areaId,
            deviceClass = it.deviceClass,
            icon = it.icon,
            category = it.category,
          )
        },
      devices = devices.map { AdapterHome.Device(it.id, it.name, it.model, it.areaId) },
    )
}

/** A design of one custom card, for the home it was built in. */
@Serializable
data class CustomCardDesign(
  val adapter: String,
  val sha256: String,
  /** The Remote Compose document, base64. It names slots, never the home's entities. */
  val design: String,
  /** The card a client plays the design as: which entity each slot follows, and its tap. */
  val playback: JsonObject,
  /** What the adapter doesn't draw, and how many of each. */
  @SerialName("left_out") val leftOut: Map<String, Int>,
)

/** What an adapter came to for one card: counts and places in the adapter, nothing of the home. */
@Serializable
data class CustomCardCheck(
  /** What is wrong and where, or null when it draws. */
  val problem: String? = null,
  val layers: List<Layer> = emptyList(),
  /** The entities it follows, counted by domain. */
  val entities: Map<String, Int> = emptyMap(),
  val titled: Boolean = false,
  /** The card's height for each unit of its width. */
  val height: Float = 0f,
  @SerialName("left_out") val leftOut: Map<String, Int> = emptyMap(),
  /** The adapter's own paths that found nothing in this home. */
  @SerialName("never_found") val neverFound: List<String> = emptyList(),
) {
  @Serializable
  data class Layer(
    val path: String,
    val items: Int?,
    val drawn: Int,
    val outside: Int,
    val live: Int,
    /** What is likely wrong with some of its items ([AdaptedLayer.Doubt]), and with how many. */
    val doubts: Map<String, Int> = emptyMap(),
  )
}

/**
 * Designs of custom cards no converter knows, built from this home's data with a card adapter
 * (docs/architecture/card-adapters.md). Nothing asked here is kept: the design goes back to Home
 * Assistant, which asks its person before a dashboard shows it.
 */
internal fun Route.customCardRoutes(github: GithubAuth) {
  // One at a time: a design is a whole composition, and a dashboard may ask for several at once.
  val builds = Dispatchers.Default.limitedParallelism(1)

  get("/api/custom-cards/adapters") {
    if (github.user(call) == null) return@get call.respondText("sign in first", status = Unsigned)
    val adapters =
      AdaptedCardDesigner.checkedIn.map { (type, checkedIn) ->
        CustomCardAdapter(
          cardType = type,
          integration = checkedIn.adapter.integration,
          adapter = checkedIn.sha256,
          reads =
            checkedIn.adapter.reads.mapValues { (_, read) ->
              JsonObject(read.params + ("type" to JsonPrimitive(read.command)))
            },
        )
      }
    call.respondText(
      json.encodeToString(CustomCardAdapters.serializer(), CustomCardAdapters(adapters)),
      ContentType.Application.Json,
    )
  }

  post("/api/custom-cards/build") {
    if (github.user(call) == null) return@post call.respondText("sign in first", status = Unsigned)
    val request =
      customCard(call.receiveText())
        ?: return@post call.respondText("not a custom card", status = HttpStatusCode.BadRequest)
    val built =
      try {
        withContext(builds) { adapterFor(request)?.let { build(it, request) } }
          ?: return@post call.respondText(
            "no adapter draws this card",
            status = HttpStatusCode.NotFound,
          )
      } catch (e: AdapterException) {
        // Where in the adapter, never the home's data.
        return@post call.respondText(
          "can't draw this card: ${e.message}",
          status = HttpStatusCode.UnprocessableEntity,
        )
      }
    call.respondText(
      json.encodeToString(CustomCardDesign.serializer(), built),
      ContentType.Application.Json,
    )
  }

  post("/api/custom-cards/check") {
    if (github.user(call) == null) return@post call.respondText("sign in first", status = Unsigned)
    val request =
      customCard(call.receiveText())?.takeIf { it.adapter != null }
        ?: return@post call.respondText("not an adapter", status = HttpStatusCode.BadRequest)
    val checked =
      try {
        withContext(builds) { check(adapterFor(request)!!, request) }
      } catch (e: AdapterException) {
        CustomCardCheck(problem = e.message)
      }
    call.respondText(
      json.encodeToString(CustomCardCheck.serializer(), checked),
      ContentType.Application.Json,
    )
  }
}

private fun customCard(text: String): CustomCardRequest? =
  try {
    json.decodeFromString(CustomCardRequest.serializer(), text)
  } catch (_: SerializationException) {
    null
  }

/** The home's own adapter for the card, else the one that ships here, or null without either. */
private fun adapterFor(request: CustomCardRequest): VersionedAdapter? {
  val type = (request.card["type"] as? JsonPrimitive)?.contentOrNull
  val own = request.adapter ?: return AdaptedCardDesigner.checkedIn[type]
  if (own.length > MAX_ADAPTER) throw AdapterException("the adapter", "is too long")
  return VersionedAdapter.of(own.encodeToByteArray()).also {
    if (it.adapter.cardType != type) throw AdapterException("card", "isn't $type")
  }
}

/** Builds the card's design as [build] does and tells only what it came to. */
private fun check(adapter: VersionedAdapter, request: CustomCardRequest): CustomCardCheck {
  val adapted = adapter.adapter.adapt(request.card, request.reads, request.home())
  AdaptedCardDesigner.build(adapted, dark = request.dark)
  return CustomCardCheck(
    layers =
      adapted.layers.map {
        CustomCardCheck.Layer(
          it.path,
          it.items,
          it.drawn,
          it.outside,
          it.live,
          it.doubts.mapKeys { (doubt, _) -> doubt.name },
        )
      },
    entities = adapted.entities.groupingBy { CardDesignSlots.domainOf(it.entityId) }.eachCount(),
    titled = adapted.title != null,
    height = adapted.height / adapted.width,
    leftOut = adapted.leftOut,
    neverFound = adapted.neverFound,
  )
}

private fun build(checkedIn: VersionedAdapter, request: CustomCardRequest): CustomCardDesign {
  val adapted = checkedIn.adapter.adapt(request.card, request.reads, request.home())
  val bytes = AdaptedCardDesigner.build(adapted, dark = request.dark)
  return CustomCardDesign(
    adapter = checkedIn.sha256,
    sha256 = Sha256.hex(bytes),
    design = Base64.encode(bytes),
    playback = adapted.playbackCard().raw,
    leftOut = adapted.leftOut,
  )
}

/** Many times the longest adapter written so far, 18 kB. */
private const val MAX_ADAPTER = 200_000

private val Unsigned = HttpStatusCode.Unauthorized

private val json = Json {
  ignoreUnknownKeys = true
  encodeDefaults = true
}
