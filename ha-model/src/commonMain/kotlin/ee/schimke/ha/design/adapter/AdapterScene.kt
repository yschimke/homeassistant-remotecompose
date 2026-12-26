package ee.schimke.ha.design.adapter

import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.adapter.CardAdapter.Limits
import kotlinx.serialization.json.JsonElement

/** Collects the shapes a [CardAdapter]'s layers draw, placed on an [AdaptedCard]'s canvas. */
internal class AdapterScene(
  private val scope: AdapterScope,
  bounds: JsonElement,
  margin: JsonElement?,
) {
  val shapes = ArrayList<AdaptedShape>()
  val layers = ArrayList<AdaptedLayer>()
  val height: Float

  /** The slots, by position. A slot has one tap, so an entity that needs both has two. */
  private val slots = LinkedHashMap<AdaptedEntity, Int>()
  private var points = 0

  /** Where the canvas starts in the adapter's units, and canvas units to each of them. */
  private val left: Double
  private val top: Double
  private val scale: Double

  init {
    val around = scope.list(scope.eval(bounds, "bounds"))?.mapNotNull(scope::point).orEmpty()
    if (around.isEmpty()) throw AdapterException("bounds", "has no points")
    val room = scope.number(scope.eval(margin, "margin")) ?: 0.0
    left = around.minOf { it.first } - room
    top = around.minOf { it.second } - room
    val width = around.maxOf { it.first } + room - left
    val tall = around.maxOf { it.second } + room - top
    val aspect = tall / width
    if (!(width > 0 && aspect in Limits.MIN_ASPECT..Limits.MAX_ASPECT)) {
      throw AdapterException("bounds", "isn't a card's shape")
    }
    scale = AdaptedCard.CANVAS_WIDTH / width
    height = (tall * scale).toFloat()
  }

  val entities: List<AdaptedEntity>
    get() = slots.keys.toList()

  fun draw(layer: CardAdapter.Layer) {
    // A home without this list has none of these to draw.
    val items =
      if (layer.each == null) listOf(null)
      else scope.list(scope.eval(layer.each, "${layer.path}.each"))
    val before = shapes.size
    for (item in items.orEmpty()) drawItem(layer, item)
    val drawn = shapes.subList(before, shapes.size)
    layers +=
      AdaptedLayer(
        path = "${layer.path}.${layer.shape}",
        items = items?.size,
        drawn = drawn.size,
        outside = drawn.count { !holds(it.start) },
        live = drawn.count { it.isLive },
      )
  }

  private fun holds(point: AdaptedPoint) =
    point.x in 0f..AdaptedCard.CANVAS_WIDTH && point.y in 0f..height

  private val AdaptedShape.start: AdaptedPoint
    get() =
      when (this) {
        is AdaptedShape.Polygon -> points.first()
        is AdaptedShape.Line -> from
        is AdaptedShape.Label -> at
        is AdaptedShape.Marker -> at
      }

  private val AdaptedShape.isLive: Boolean
    get() =
      when (this) {
        is AdaptedShape.Polygon -> fill is AdaptedColor.ByState || stroke is AdaptedColor.ByState
        is AdaptedShape.Line -> color is AdaptedColor.ByState
        is AdaptedShape.Label -> values.isNotEmpty()
        is AdaptedShape.Marker -> slot != null
      }

  private fun drawItem(layer: CardAdapter.Layer, item: Any?) =
    scope.with(layer.name, item, layer.lets) {
      scope.define(layer.lets, "${layer.path}.let")
      val drawn =
        layer.condition == null || scope.truthy(scope.eval(layer.condition, "${layer.path}.when"))
      if (drawn) shape(Fields(layer))?.let(::add)
    }

  private fun add(shape: AdaptedShape) {
    if (shapes.size == Limits.SHAPES) throw AdapterException("draw", "draws too much")
    shapes += shape
  }

  private inner class Fields(val layer: CardAdapter.Layer) {
    fun path(name: String) = "${layer.path}.${layer.shape}.$name"

    fun value(name: String): Any? = scope.eval(layer.fields[name], path(name))

    fun text(name: String): String? = scope.text(value(name))?.trim()?.ifEmpty { null }

    /** A length in the adapter's units, as canvas units. */
    fun length(name: String): Float? =
      scope.number(value(name))?.takeIf { it >= 0 }?.let { (it * scale).toFloat() }

    fun point(name: String): AdaptedPoint? = place(value(name))

    fun color(name: String): AdaptedColor? = value(name)?.let { Color(path(name)).read(it) }
  }

  /** The shape a layer draws for one item, or null when the home's data lacks what it needs. */
  private fun shape(fields: Fields): AdaptedShape? =
    when (fields.layer.shape) {
      "polygon" -> {
        val outline = scope.list(fields.value("points"))?.mapNotNull(::place).orEmpty()
        points += outline.size
        if (points > Limits.POINTS) throw AdapterException(fields.path("points"), "are too many")
        AdaptedShape.Polygon(
            points = outline,
            fill = fields.color("fill"),
            stroke = fields.color("stroke"),
            strokeWidth = fields.length("width") ?: DEFAULT_STROKE,
          )
          .takeIf { outline.size >= 3 }
      }
      "line" ->
        fields.point("from")?.let { from ->
          fields.point("to")?.let { to ->
            AdaptedShape.Line(
              from = from,
              to = to,
              width = fields.length("width") ?: DEFAULT_STROKE,
              extended = scope.truthy(fields.value("extend")),
              color = fields.color("color") ?: AdaptedColor.Theme(AdaptedColor.Role.Line),
            )
          }
        }
      "label" ->
        fields.point("at")?.let { at ->
          val text = fields.text("text")?.take(Limits.TEXT)
          val values =
            scope.list(fields.value("values")).orEmpty().filterIsInstance<String>().mapNotNull {
              slot(it, fields.path("values"))
            }
          AdaptedShape.Label(
              at = at,
              maxWidth = fields.length("max_width") ?: AdaptedCard.CANVAS_WIDTH,
              text = text,
              values = values.take(MAX_LABEL_VALUES),
              color = fields.color("color") ?: AdaptedColor.Theme(AdaptedColor.Role.Text),
            )
            .takeIf { text != null || values.isNotEmpty() }
        }
      else -> fields.point("at")?.let { marker(it, fields) }
    }

  private fun marker(at: AdaptedPoint, fields: Fields): AdaptedShape.Marker {
    val entityId = fields.value("entity") as? String
    // A tap switches something only where the adapter asks, and only these: anything that moves,
    // opens or unlocks shows its details instead, whatever an adapter says.
    val switches =
      fields.value("tap") == "toggle" &&
        entityId != null &&
        CardDesignSlots.domainOf(entityId) in TOGGLED
    val slot = entityId?.let { slot(AdaptedEntity(it, switches), fields.path("entity")) }
    return AdaptedShape.Marker(
      at = at,
      icon = fields.text("icon")?.takeIf(ICON::matches) ?: DEFAULT_ICON,
      name = fields.text("name")?.take(Limits.TEXT),
      slot = slot,
      showsState = slot != null && scope.truthy(fields.value("shows_state")),
      on = fields.color("on") ?: AdaptedColor.Theme(AdaptedColor.Role.Active),
      off = fields.color("off") ?: AdaptedColor.Theme(AdaptedColor.Role.Muted),
    )
  }

  /** [value], a point in the adapter's units, on the canvas; null when it isn't one. */
  private fun place(value: Any?): AdaptedPoint? =
    scope.point(value)?.let { (x, y) ->
      AdaptedPoint(((x - left) * scale).toFloat(), ((y - top) * scale).toFloat())
    }

  /** A slot that follows [entityId], or null when the home's data names something else. */
  private fun slot(entityId: String, path: String): Int? =
    // Only read, not tapped, so either of its slots will do.
    slots[AdaptedEntity(entityId, toggles = true)]
      ?: slot(AdaptedEntity(entityId, toggles = false), path)

  /** The slot that follows [entity] and has its tap, or null when it isn't an entity. */
  private fun slot(entity: AdaptedEntity, path: String): Int? {
    if (!ENTITY_ID.matches(entity.entityId)) return null
    slots[entity]?.let {
      return it
    }
    if (slots.size == Limits.ENTITIES) throw AdapterException(path, "follows too many entities")
    return slots.size.also { slots[entity] = it }
  }

  /** Reads the one colour at [path], which may choose by only so many states. */
  private inner class Color(private val path: String) {
    private var choices = 0

    /**
     * A colour: `#rrggbb` or `#rrggbbaa`, a theme role (`surface`), a role and its opacity
     * (`["accent", 0.2]`), or by an entity's state (`["when_on", entity, on, off]`). A home's own
     * colour that isn't one is left out, as it would be if the home had none.
     */
    fun read(value: Any): AdaptedColor? =
      when (value) {
        is String ->
          if (value.startsWith("#")) fixed(value) else ROLES[value]?.let { AdaptedColor.Theme(it) }
        is List<*> ->
          if (value.firstOrNull() == "when_on" && value.size == 4) byState(value) else faded(value)
        else -> null
      }

    private fun byState(value: List<*>): AdaptedColor? {
      // Counted before reading either side: both can be the same list, so a short adapter could
      // otherwise double the colour at every level.
      if (++choices > Limits.COLOR_CHOICES) throw AdapterException(path, "has too many choices")
      val on = value[2]?.let(::read)
      val off = value[3]?.let(::read)
      val slot = (value[1] as? String)?.let { slot(it, path) }
      return if (slot == null || on == null || off == null) off
      else AdaptedColor.ByState(slot, on, off)
    }

    private fun faded(value: List<*>): AdaptedColor? {
      val alpha = scope.number(value.getOrNull(1))?.coerceIn(0.0, 1.0)?.toFloat() ?: 1f
      return when (val color = (value.firstOrNull() as? String)?.let(::read)) {
        is AdaptedColor.Theme -> color.copy(alpha = alpha)
        is AdaptedColor.Fixed ->
          AdaptedColor.Fixed((color.argb and 0xFFFFFF) or ((alpha * 255).toInt() shl 24))
        else -> null
      }
    }
  }

  private fun fixed(value: String): AdaptedColor? {
    val digits = value.drop(1)
    val bits = digits.toLongOrNull(16) ?: return null
    return when (digits.length) {
      6 -> AdaptedColor.Fixed((0xFF000000L or bits).toInt())
      8 -> AdaptedColor.Fixed(((bits and 0xFF shl 24) or (bits shr 8)).toInt())
      else -> null
    }
  }

  private companion object {
    const val DEFAULT_STROKE = 2f
    const val MAX_LABEL_VALUES = 3
    const val DEFAULT_ICON = "mdi:circle-small"
    val TOGGLED = setOf("light", "switch")
    val ICON = Regex("mdi:[a-z0-9-]{1,64}")
    val ENTITY_ID = Regex("[a-z0-9_]{1,64}\\.[a-z0-9_]{1,200}")
    val ROLES = AdaptedColor.Role.entries.associateBy { it.name.lowercase() }
  }
}
