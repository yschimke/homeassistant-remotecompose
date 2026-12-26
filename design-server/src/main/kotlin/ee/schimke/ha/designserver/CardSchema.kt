package ee.schimke.ha.designserver

import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeInnerCard
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A card's data contract: what a design for it can bind, and so what a designer has to work with.
 *
 * - [slots]: the entities the card binds, by position. A design names them by slot
 *   (`<domain>.s<N>`), never by entity id, so one design serves every card of its shape.
 * - [bindings]: every named value a client pushes, with its type and an example value: per slot
 *   `name`, `state`, `is_on`, `state_int`, `status`, `numeric_state`, `last_changed`,
 *   `last_changed_offset`, plus card-level values (`card.title`, …). This is the binding schema in
 *   docs/architecture/card-design-server.md.
 * - [shared]: the values every home shares, which any design may read besides its card's
 *   (`HA:sun.sun.elevation`, [HaSharedValues]), each with what it means.
 * - [properties]: the generation properties that pick the design's structure, when it comes from a
 *   library design. They aren't bindable: a design has one structure per shape.
 *
 * It comes from a library design ([fromDesign]: the template's own decoded bindings, with its
 * catalog example's values) or from any card's Lovelace config and states ([fromCard]: the slot
 * bindings `CardDesignSlots` derives, plus the card-specific ones its converter adds, taken from
 * the closest library template of the same card type).
 */
@Serializable
data class CardSchema(
  val cardType: String,
  /** `design:<id>` or `card`. */
  val source: String,
  val properties: Map<String, String> = emptyMap(),
  val slots: List<SlotSchema> = emptyList(),
  val bindings: List<BindingSchema> = emptyList(),
  /** The card's Lovelace config, when known. */
  val card: JsonObject? = null,
  /** For a card's schema: the library design its card-specific bindings come from. */
  val template: String? = null,
  /** What this schema can't vouch for, in words: missing bindings, approximations. */
  val notes: List<String> = emptyList(),
  // Always encoded: the server's JSON leaves defaults out, and a client reads this list.
  @OptIn(ExperimentalSerializationApi::class)
  @EncodeDefault(EncodeDefault.Mode.ALWAYS)
  val shared: List<BindingSchema> = sharedBindings(),
) {
  companion object {
    /** The schema of a library [design]. */
    fun fromDesign(library: DesignLibrary, design: LibraryDesign): CardSchema {
      val example = design.catalog?.example
      val bindings =
        library.decode(design).bindings.map { binding ->
          BindingSchema(
            name = binding.name,
            type = bindingType(binding.name, binding.type),
            example = example?.bindings?.get(binding.name),
          )
        }
      return CardSchema(
        cardType = design.key.cardType,
        source = "design:${design.id}",
        properties = design.properties,
        slots = slotsOf(bindings.map { it.name }, example?.card),
        bindings = bindings,
        card = example?.card,
      )
    }

    /**
     * The schema of [lovelace] (a Lovelace card config) with [states] for its entities: the
     * bindings the app would push for it. States are optional; without them the examples are
     * placeholders. A Remote Compose card (`custom:remote-compose-card`) is the card it wraps, as
     * every host keys, binds and draws its design: its schema is that card's.
     */
    fun fromCard(
      lovelace: JsonObject,
      states: Map<String, EntityState> = emptyMap(),
      library: DesignLibrary? = null,
    ): CardSchema {
      val outerType = lovelace["type"]?.jsonPrimitive?.contentOrNull ?: error("card has no type")
      val outer = CardConfig(type = outerType, raw = lovelace)
      val config = remoteComposeInnerCard(outer) ?: outer
      val type = config.type
      val card = config.raw
      // A dashboard draws around this, but a design made from it would be of a card with no entity.
      require(card["entity"].let { it == null || it is JsonPrimitive }) { "entity is not text" }
      val values = CardDesignSlots.slotBindings(config, HaSnapshot(states = states))
      val bindings = buildList {
        values.strings.forEach { (k, v) ->
          add(BindingSchema(k, BindingType.Text, JsonPrimitive(v)))
        }
        values.booleans.forEach { (k, v) ->
          add(BindingSchema(k, BindingType.Bool, JsonPrimitive(v)))
        }
        values.ints.forEach { (k, v) -> add(BindingSchema(k, BindingType.Int, JsonPrimitive(v))) }
        values.floats.forEach { (k, v) ->
          add(BindingSchema(k, BindingType.Float, JsonPrimitive(v).takeIf { v.isFinite() }))
        }
      }
      // A converter adds card-specific bindings (a sensor's range, a markdown card's content, …)
      // that only it can compute, and it runs on Android. The library's templates were captured
      // from those converters, so its templates of this card type with exactly these slots declare
      // them. Slots don't pin a shape (every markdown card has none), so only the bindings all of
      // those templates declare are added: those are pushed whichever shape this card is.
      val slotIds = slotsOf(bindings.map { it.name }, card).map { it.slot }
      val known = bindings.map { it.name }.toSet()
      val matching = library?.let { templatesWithSlots(it, type, slotIds) }.orEmpty()
      val shapes = matching.map { it.key.shape }.distinct()
      val added =
        if (library == null || matching.isEmpty()) emptyList()
        else {
          val common =
            matching
              .map { design -> library.decode(design).bindings.map { it.name }.toSet() }
              .reduce { a, b -> a intersect b }
          val first = matching.first()
          val example = first.catalog?.example?.bindings.orEmpty()
          library
            .decode(first)
            .bindings
            .filter { it.name !in known && it.name in common }
            .map { BindingSchema(it.name, bindingType(it.name, it.type), example[it.name]) }
        }
      val template = matching.firstOrNull()?.takeIf { shapes.size == 1 }
      val all = (bindings + added).sortedBy { it.name }
      return CardSchema(
        cardType = type,
        source = "card",
        slots = slotsOf(all.map { it.name }, card),
        bindings = all,
        card = card,
        template = template?.id,
        notes =
          buildList {
            when {
              matching.isEmpty() ->
                add(
                  "No library template of `$type` has these slots: only the slot bindings are " +
                    "listed. Values its converter adds (ranges, history, content) are missing.",
                )
              shapes.size > 1 ->
                add(
                  "${shapes.size} library shapes of `$type` have these slots, and the card's " +
                    "shape can't be told from here: only the ${added.size} card-specific " +
                    "bindings all of them push are listed. A shape's own are left out.",
                )
              template != null && added.isNotEmpty() ->
                add(
                  "${added.size} card-specific bindings come from library design " +
                    "${template.id}, with its example's values.",
                )
            }
          },
      )
    }

    /**
     * Parses a request body: a bare card config, or `{"card": {...}, "states": {...}}` where states
     * map entity id to `{"state": ..., "attributes": {...}}` (or to a bare state string).
     */
    fun parseRequest(body: JsonElement): Pair<JsonObject, Map<String, EntityState>> {
      val obj = body.jsonObject
      val card = (obj["card"] as? JsonObject) ?: obj
      val states =
        (obj["states"] as? JsonObject).orEmpty().mapValues { (id, value) ->
          when (value) {
            is JsonPrimitive -> EntityState(id, value.content)
            is JsonObject ->
              EntityState(
                id,
                value["state"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                (value["attributes"] as? JsonObject) ?: JsonObject(emptyMap()),
              )
            is JsonArray -> error("state for $id must be an object or a string")
          }
        }
      return card to states
    }

    /** The library designs of [cardType] whose slots are exactly [slotIds], in order. */
    internal fun templatesWithSlots(
      library: DesignLibrary,
      cardType: String,
      slotIds: List<String>,
    ): List<LibraryDesign> =
      library.designs.filter { design ->
        design.key.cardType == cardType &&
          library
            .decode(design)
            .bindings
            .mapNotNull { SLOT.find(it.name)?.value?.removeSuffix(".") }
            .distinct()
            .sortedBy { it.substringAfterLast(".s").toIntOrNull() ?: 0 } == slotIds
      }

    /** The template's value type, refined: an `is_on` int is a boolean to a designer. */
    private fun bindingType(name: String, decoded: String): BindingType =
      when {
        name.endsWith(".is_on") -> BindingType.Bool
        decoded == "text" -> BindingType.Text
        decoded == "int" || decoded == "long" -> BindingType.Int
        decoded == "float" -> BindingType.Float
        decoded == "color" -> BindingType.Color
        decoded == "image" -> BindingType.Image
        else -> BindingType.Text
      }

    private val SLOT = Regex("""^([a-z_]+)\.s(\d+)\.""")

    /** The slots [bindingNames] reference, with each one's entity from [card] when it has one. */
    private fun slotsOf(bindingNames: List<String>, card: JsonObject?): List<SlotSchema> {
      val entities =
        card
          ?.let { c ->
            c["type"]?.jsonPrimitive?.contentOrNull?.let {
              CardDesignSlots.slotEntries(CardConfig(it, c))
            }
          }
          .orEmpty()
      return bindingNames
        .mapNotNull { SLOT.find(it) }
        .map { it.groupValues[1] to it.groupValues[2].toInt() }
        .distinct()
        .sortedBy { it.second }
        .map { (domain, index) ->
          val entry =
            entities.getOrNull(index)?.takeIf { CardDesignSlots.domainOf(it.entityId) == domain }
          SlotSchema(
            index = index,
            slot = "$domain.s$index",
            domain = domain,
            entity = entry?.entityId,
            name = entry?.name,
          )
        }
    }
  }
}

@Serializable
data class SlotSchema(
  val index: Int,
  /** The slot's binding prefix, `<domain>.s<N>`. */
  val slot: String,
  val domain: String,
  /** The example card's entity in this slot, when known. */
  val entity: String? = null,
  val name: String? = null,
)

@Serializable
data class BindingSchema(
  val name: String,
  val type: BindingType,
  val example: JsonPrimitive? = null,
  /** What the value means, where it isn't plain from its name. */
  val description: String? = null,
)

/**
 * [HaSharedValues] as bindings: what a host pushes to every design, each with what it reads without
 * the data ([HaSharedValues.Value.daytime]) as its example, so a design opens in UI Builder in its
 * day look.
 */
fun sharedBindings(): List<BindingSchema> =
  HaSharedValues.values.map { value ->
    BindingSchema(
      name = value.name,
      type =
        when (value.kind) {
          HaSharedValues.Kind.Text -> BindingType.Text
          HaSharedValues.Kind.Bool -> BindingType.Bool
          HaSharedValues.Kind.Float -> BindingType.Float
        },
      example =
        when (val daytime = value.daytime) {
          is String -> JsonPrimitive(daytime)
          is Boolean -> JsonPrimitive(daytime)
          is Float -> JsonPrimitive(daytime)
          else -> null
        },
      description = value.description,
    )
  }

@Serializable
enum class BindingType {
  @kotlinx.serialization.SerialName("text") Text,
  @kotlinx.serialization.SerialName("bool") Bool,
  @kotlinx.serialization.SerialName("int") Int,
  @kotlinx.serialization.SerialName("float") Float,
  @kotlinx.serialization.SerialName("color") Color,
  @kotlinx.serialization.SerialName("image") Image,
}
