package ee.schimke.ha.design.adapter

import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.adapter.CardAdapter.Limits
import kotlinx.serialization.json.JsonElement

/** Collects the shapes a [CardAdapter]'s layers draw, placed on an [AdaptedCard]'s canvas. */
internal class AdapterScene(
  private val scope: AdapterScope,
  bounds: JsonElement,
  margin: JsonElement?,
  private val title: String?,
) {
  val shapes = ArrayList<AdaptedShape>()
  val layers = ArrayList<AdaptedLayer>()
  val height: Float

  /** The slots, by position. A slot has one tap, so an entity that needs both has two. */
  private val slots = LinkedHashMap<AdaptedEntity, Int>()
  private var points = 0
  private var doubts = HashMap<AdaptedLayer.Doubt, Int>()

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
    doubts = HashMap()
    items.orEmpty().forEachIndexed { i, item ->
      scope.with("index", i.toDouble()) { drawItem(layer, item) }
    }
    val drawn = shapes.subList(before, shapes.size)
    layers +=
      AdaptedLayer(
        path = "${layer.path}.${layer.shape}",
        items = items?.size,
        drawn = drawn.size,
        outside = drawn.count { !holds(it.start) },
        live = drawn.count { it.isLive },
        doubts = doubts,
      )
  }

  private fun doubt(what: AdaptedLayer.Doubt) {
    doubts[what] = (doubts[what] ?: 0) + 1
  }

  private fun holds(point: AdaptedPoint) =
    point.x in 0f..AdaptedCard.CANVAS_WIDTH && point.y in 0f..height

  private val AdaptedShape.start: AdaptedPoint
    get() =
      when (this) {
        is AdaptedShape.Polygon -> points.first()
        is AdaptedShape.Line -> from
        is AdaptedShape.Bar -> from
        is AdaptedShape.Label -> at
        is AdaptedShape.Marker -> at
      }

  private val AdaptedShape.isLive: Boolean
    get() =
      when (this) {
        is AdaptedShape.Polygon -> fill.isLive || stroke.isLive
        is AdaptedShape.Line -> color.isLive
        is AdaptedShape.Bar -> true
        is AdaptedShape.Label -> values.isNotEmpty()
        is AdaptedShape.Marker -> slot != null
      }

  private val AdaptedColor?.isLive: Boolean
    get() = this is AdaptedColor.ByState || this is AdaptedColor.ByReading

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

    /** How thick a line is, in canvas units. */
    fun stroke(): Float =
      length("width")?.also { if (it > THICK) doubt(AdaptedLayer.Doubt.Thick) } ?: DEFAULT_STROKE

    fun point(name: String): AdaptedPoint? = place(value(name))

    fun color(name: String): AdaptedColor? =
      value(name)?.let {
        Color(path(name)).read(it).also { color ->
          if (color == null) doubt(AdaptedLayer.Doubt.NotAColor)
        }
      }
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
            strokeWidth = fields.stroke(),
          )
          .takeIf { outline.size >= 3 }
      }
      "line" ->
        fields.point("from")?.let { from ->
          fields.point("to")?.let { to ->
            AdaptedShape.Line(
              from = from,
              to = to,
              width = fields.stroke(),
              extended = scope.truthy(fields.value("extend")),
              color = fields.color("color") ?: AdaptedColor.Theme(AdaptedColor.Role.Line),
            )
          }
        }
      "bar" -> bar(fields)
      "label" ->
        fields.point("at")?.let { at ->
          val align = ALIGNMENTS[fields.value("align")] ?: AdaptedShape.Label.Align.Center
          // Up to the edge its text runs towards.
          val room =
            when (align) {
              AdaptedShape.Label.Align.Start -> AdaptedCard.CANVAS_WIDTH - at.x
              AdaptedShape.Label.Align.Center -> AdaptedCard.CANVAS_WIDTH
              AdaptedShape.Label.Align.End -> at.x
            }
          val text = fields.text("text")?.take(Limits.TEXT)
          if (text != null && text == title) doubt(AdaptedLayer.Doubt.TitleAgain)
          val values =
            scope.list(fields.value("values")).orEmpty().filterIsInstance<String>().mapNotNull {
              slot(it, fields.path("values"))
            }
          AdaptedShape.Label(
              at = at,
              maxWidth = fields.length("max_width") ?: room.coerceAtLeast(0f),
              text = text,
              values = values.take(MAX_LABEL_VALUES),
              color = fields.color("color") ?: AdaptedColor.Theme(AdaptedColor.Role.Text),
              align = align,
              large = fields.value("size") == "large",
            )
            .takeIf { text != null || values.isNotEmpty() }
        }
      else -> fields.point("at")?.let { marker(it, fields) }
    }

  private fun bar(fields: Fields): AdaptedShape? {
    val from = fields.point("from") ?: return null
    val to = fields.point("to") ?: return null
    val entity = fields.value("entity") as? String ?: return null
    val min = scope.number(fields.value("min")) ?: 0.0
    val max = scope.number(fields.value("max")) ?: 100.0
    if (max <= min) return null
    return AdaptedShape.Bar(
      from = from,
      to = to,
      width = fields.stroke(),
      slot = slot(entity, fields.path("entity")) ?: return null,
      min = min.toFloat(),
      max = max.toFloat(),
      color = fields.color("color") ?: AdaptedColor.Theme(AdaptedColor.Role.Accent),
      track = fields.color("track"),
    )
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
    if (!ENTITY_ID.matches(entity.entityId)) {
      doubt(AdaptedLayer.Doubt.NotAnEntity)
      return null
    }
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
     * (`["accent", 0.2]`), by an entity's state (`["when_on", entity, on, off]`) or by its reading
     * (`["below", entity, limit, below, otherwise]`). A home's own colour that isn't one is left
     * out, as it would be if the home had none.
     */
    fun read(value: Any): AdaptedColor? =
      when (value) {
        is String ->
          if (value.startsWith("#")) fixed(value) else ROLES[value]?.let { AdaptedColor.Theme(it) }
        is List<*> ->
          when {
            value.firstOrNull() == "when_on" && value.size == 4 -> byState(value)
            value.firstOrNull() == "below" && value.size == 5 -> byReading(value)
            else -> faded(value)
          }
        else -> null
      }

    /**
     * Counted before reading either side: both can be the same list, so a short adapter could
     * otherwise double the colour at every level.
     */
    private fun choose() {
      if (++choices > Limits.COLOR_CHOICES) throw AdapterException(path, "has too many choices")
    }

    private fun byReading(value: List<*>): AdaptedColor? {
      choose()
      val below = value[3]?.let(::read)
      val otherwise = value[4]?.let(::read)
      val limit = scope.number(value[2])
      val slot = (value[1] as? String)?.let { slot(it, path) }
      return if (slot == null || limit == null || below == null || otherwise == null) otherwise
      else AdaptedColor.ByReading(slot, limit.toFloat(), below, otherwise)
    }

    private fun byState(value: List<*>): AdaptedColor? {
      choose()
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
    const val THICK = AdaptedCard.CANVAS_WIDTH / 5
    const val MAX_LABEL_VALUES = 3
    const val DEFAULT_ICON = "mdi:circle-small"
    val TOGGLED = setOf("light", "switch")
    val ICON = Regex("mdi:[a-z0-9-]{1,64}")
    val ENTITY_ID = Regex("[a-z0-9_]{1,64}\\.[a-z0-9_]{1,200}")
    val ALIGNMENTS = AdaptedShape.Label.Align.entries.associateBy { it.name.lowercase() }
    val ROLES = AdaptedColor.Role.entries.associateBy { it.name.lowercase() }
  }
}
