package ee.schimke.ha.design.adapter

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A **card adapter**: how to draw a custom card no converter knows, written as data. An adapter is
 * written once for a card type, from the card's source, and never holds anything of the home it is
 * used in; [adapt] combines it with one card's config and its integration's data into an
 * [AdaptedCard], with ordinary code and no AI.
 *
 * It is untrusted: an agent that read a stranger's source wrote it. So it can only read what it is
 * given and describe shapes. It names no URL, script or service, its expressions always end
 * ([Limits]), and what a tap does is this code's choice ([AdaptedEntity.toggles]).
 *
 * The JSON form (version [VERSION]; see docs/architecture/card-adapters.md for every expression):
 * ```
 * { "v": 1, "card": "custom:houseplan-space-card", "integration": "houseplan",
 *   "reads":  { "plan": { "command": "houseplan/config/get" } },
 *   "let":    { "space": <expr>, … },
 *   "title":  <expr>,
 *   "bounds": <expr>,            the points that must fit on the card
 *   "margin": <expr>,            room around them, in the same units
 *   "draw":   [ <layer>, … ],    painted in order
 *   "left_out": { "<what>": <expr>, … } }
 * ```
 *
 * A layer draws one shape, once or for `each` item of a list:
 * ```
 * { "each": <expr>, "as": "room", "let": { … }, "when": <expr>,
 *   "polygon": { "points": …, "fill": …, "stroke": …, "width": … } }
 * ```
 *
 * where `index` is the item's place in the list, from 0, with `polygon`, `line`, `bar`, `label` or
 * `marker`.
 */
class CardAdapter
private constructor(
  val cardType: String,
  /** The integration whose data the card reads, or null when its config is enough. */
  val integration: String?,
  /** The data to fetch before drawing, by the name expressions read it under. */
  val reads: Map<String, Read>,
  private val lets: JsonObject,
  private val title: JsonElement?,
  private val bounds: JsonElement,
  private val margin: JsonElement?,
  private val layers: List<Layer>,
  private val leftOut: JsonObject,
) {
  /** A WebSocket command that only reads, with fixed parameters. */
  data class Read(val command: String, val params: JsonObject)

  internal class Layer(
    val each: JsonElement?,
    val name: String,
    val lets: JsonObject,
    val condition: JsonElement?,
    val shape: String,
    val fields: JsonObject,
    val path: String,
  )

  /**
   * [card]'s config drawn by this adapter, with [data] the answers to [reads] by name and [home]
   * the home's devices and entities. Throws [AdapterException] when it can't be: the caller then
   * keeps the card's fallback.
   */
  fun adapt(
    card: JsonObject,
    data: Map<String, JsonElement> = emptyMap(),
    home: AdapterHome = AdapterHome(),
  ): AdaptedCard {
    (reads.keys - data.keys).firstOrNull()?.let {
      throw AdapterException("reads.$it", "wasn't fetched")
    }
    val scope = AdapterScope(home, data.filterKeys { it in reads } + mapOf("card" to card))
    scope.define(lets, "let")
    val named = title?.let { scope.text(scope.eval(it, "title")) }?.take(Limits.TEXT)
    val scene = AdapterScene(scope, bounds, margin, named)
    layers.forEach(scene::draw)
    return AdaptedCard(
      cardType = cardType,
      title = named,
      height = scene.height,
      entities = scene.entities,
      shapes = scene.shapes,
      leftOut =
        leftOut
          .mapValues { (what, expr) ->
            scope.number(scope.eval(expr, "left_out.$what"))?.toInt() ?: 0
          }
          .filterValues { it > 0 },
      layers = scene.layers,
      neverFound = scope.neverFound,
    )
  }

  /** What stops an adapter from running away, whatever it or the home's data says. */
  object Limits {
    /** Expressions evaluated for one card. */
    const val STEPS: Int = 500_000
    const val DEPTH: Int = 48
    const val LIST: Int = 5_000
    const val SHAPES: Int = 1_500
    const val POINTS: Int = 20_000
    /**
     * A design of 150 devices is 165 kB and takes twice as long to redraw as one of 20; past this a
     * card is better left to its fallback.
     */
    const val ENTITIES: Int = 200
    const val TEXT: Int = 80

    /** Entities' states one colour can choose by. */
    const val COLOR_CHOICES: Int = 16
    /** A card at most this many times taller than it is wide, and no flatter than 1 in 10. */
    const val MAX_ASPECT: Double = 4.0
    const val MIN_ASPECT: Double = 0.1
  }

  companion object {
    const val VERSION: Int = 1

    private val SHAPES = setOf("polygon", "line", "bar", "label", "marker")
    private val FIELDS =
      mapOf(
        "polygon" to setOf("points", "fill", "stroke", "width"),
        "line" to setOf("from", "to", "width", "extend", "color"),
        "bar" to setOf("from", "to", "width", "entity", "min", "max", "color", "track"),
        "label" to setOf("at", "align", "max_width", "size", "text", "values", "color"),
        "marker" to setOf("at", "icon", "name", "entity", "shows_state", "tap", "on", "off"),
      )
    private val NAME = Regex("[a-z][a-z0-9_]{0,31}")
    private val CARD_TYPE = Regex("custom:[A-Za-z0-9_-]{1,100}")
    private val COMMAND = Regex("([a-z0-9_]+)(/[a-z0-9_]+)*/(get|list|read|info)(_[a-z0-9_]+)?")

    /** The adapter in [json]. Throws [AdapterException] naming what is wrong and where. */
    fun parse(json: JsonObject): CardAdapter {
      if ((json["v"] as? JsonPrimitive)?.intOrNull != VERSION) fail("v", "isn't $VERSION")
      val known =
        setOf(
          "v",
          "card",
          "integration",
          "source",
          "reads",
          "let",
          "title",
          "bounds",
          "margin",
          "draw",
          "left_out",
        )
      (json.keys - known).firstOrNull()?.let { fail(it, "isn't part of an adapter") }
      val cardType = json.string("card")?.takeIf(CARD_TYPE::matches)
      val integration = json.string("integration")
      if (integration != null && !NAME.matches(integration)) fail("integration", "isn't a domain")
      val layers = json["draw"] as? JsonArray ?: fail("draw", "isn't a list")
      return CardAdapter(
        cardType = cardType ?: fail("card", "isn't a custom card's type"),
        integration = integration,
        reads = parseReads(json, integration),
        lets = parseLets(json["let"], "let"),
        title = json["title"]?.also { AdapterScope.check(it, "title") },
        bounds =
          json["bounds"]?.also { AdapterScope.check(it, "bounds") } ?: fail("bounds", "is missing"),
        margin = json["margin"]?.also { AdapterScope.check(it, "margin") },
        layers = layers.mapIndexed { i, layer -> parseLayer(layer, "draw[$i]") },
        leftOut =
          (json["left_out"] as? JsonObject ?: JsonObject(emptyMap())).onEach { (what, expr) ->
            AdapterScope.check(expr, "left_out.$what")
          },
      )
    }

    private fun <K, V, M : Map<K, V>> M.onEach(block: (Map.Entry<K, V>) -> Unit): M = apply {
      entries.forEach(block)
    }

    /**
     * Only commands of the card's own integration, named as a read: the author of an adapter can't
     * point it at another integration's data, or at a command that changes something.
     */
    private fun parseReads(json: JsonObject, integration: String?): Map<String, Read> =
      (json["reads"] as? JsonObject).orEmpty().mapValues { (name, value) ->
        val path = "reads.$name"
        if (!NAME.matches(name) || name == "card") fail(path, "isn't a name")
        val read = value as? JsonObject ?: fail(path, "isn't an object")
        val command = read.string("command") ?: fail(path, "has no command")
        val domain =
          COMMAND.matchEntire(command)?.groupValues?.get(1) ?: fail(path, "$command isn't a read")
        if (domain != integration) fail(path, "$command isn't the $integration integration's")
        val params = read["params"] as? JsonObject ?: JsonObject(emptyMap())
        if ("type" in params || "id" in params || params.values.any { it !is JsonPrimitive }) {
          fail(path, "has parameters it can't have")
        }
        Read(command, params)
      }

    private fun parseLets(json: JsonElement?, path: String): JsonObject {
      if (json == null) return JsonObject(emptyMap())
      val lets = json as? JsonObject ?: fail(path, "isn't an object")
      for ((name, expr) in lets) {
        if (!NAME.matches(name)) fail("$path.$name", "isn't a name")
        AdapterScope.check(expr, "$path.$name")
      }
      return lets
    }

    private fun parseLayer(json: JsonElement, path: String): Layer {
      val layer = json as? JsonObject ?: fail(path, "isn't an object")
      val shape = layer.keys.singleOrNull { it in SHAPES } ?: fail(path, "doesn't draw one shape")
      (layer.keys - setOf("each", "as", "let", "when", shape)).firstOrNull()?.let {
        fail("$path.$it", "isn't part of a layer")
      }
      val fields = layer[shape] as? JsonObject ?: fail("$path.$shape", "isn't an object")
      for ((field, expr) in fields) {
        if (field !in FIELDS.getValue(shape)) fail("$path.$shape.$field", "isn't part of a $shape")
        AdapterScope.check(expr, "$path.$shape.$field")
      }
      layer["each"]?.let { AdapterScope.check(it, "$path.each") }
      layer["when"]?.let { AdapterScope.check(it, "$path.when") }
      val name = layer.string("as") ?: "item"
      if (!NAME.matches(name)) fail("$path.as", "isn't a name")
      return Layer(
        each = layer["each"],
        name = name,
        lets = parseLets(layer["let"], "$path.let"),
        condition = layer["when"],
        shape = shape,
        fields = fields,
        path = path,
      )
    }

    private fun JsonObject.string(name: String): String? =
      (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun fail(path: String, problem: String): Nothing = throw AdapterException(path, problem)
  }
}

/** An adapter that can't be used, and where in it: said so its author can correct it. */
class AdapterException(val path: String, val problem: String) :
  IllegalArgumentException("$path $problem")

/**
 * What an adapter may know of the home beyond the card's own data: which entities and devices there
 * are, never a state or a reading.
 */
class AdapterHome(
  val entities: List<Entity> = emptyList(),
  devices: List<Device> = emptyList(),
) {
  val devices: Map<String, Device> = devices.associateBy { it.id }
  val entitiesById: Map<String, Entity> = entities.associateBy { it.entityId }
  val entitiesByDevice: Map<String?, List<Entity>> = entities.groupBy { it.deviceId }

  data class Entity(
    val entityId: String,
    val name: String? = null,
    val deviceId: String? = null,
    /** Its own area, else its device's. */
    val areaId: String? = null,
    val deviceClass: String? = null,
    val icon: String? = null,
    /** `config`, `diagnostic` or null. */
    val category: String? = null,
  )

  data class Device(
    val id: String,
    val name: String? = null,
    val model: String? = null,
    val areaId: String? = null,
  )
}
