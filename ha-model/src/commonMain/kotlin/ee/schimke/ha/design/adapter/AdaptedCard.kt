package ee.schimke.ha.design.adapter

import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.model.CardConfig
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What a layer drew for one home, as counts only: an author who may not see the home's data still
 * learns that an expression found nothing. [items] is null when `each` gave no list.
 */
data class AdaptedLayer(
  /** Where it is in the adapter, and its shape: `draw[2].marker`. */
  val path: String,
  val items: Int?,
  val drawn: Int,
  /** How many of [drawn] start outside the canvas. */
  val outside: Int,
  /** How many of [drawn] follow an entity. */
  val live: Int,
  /** What is likely wrong with some of its items, and with how many. */
  val doubts: Map<Doubt, Int> = emptyMap(),
) {
  /** Something an author who saw the picture would notice. */
  enum class Doubt {
    /** A line or bar thicker than a fifth of the card, as when a width isn't in `bounds`' units. */
    Thick,

    /** An entity was given that isn't an entity's id. */
    NotAnEntity,

    /** A colour was given that isn't one. */
    NotAColor,

    /** A label says what the card's title already does. */
    TitleAgain,
  }
}

/**
 * A custom card as its [CardAdapter] draws it for one home: a flat list of [shapes] on a canvas
 * [width] wide (always [CANVAS_WIDTH]) and [height] tall, which the player scales to the card's
 * live width. Nothing here is a live value: a shape names the entity it follows by its position in
 * [entities], and the design binds that slot ([CardDesignSlots.slotBindings]).
 */
data class AdaptedCard(
  val cardType: String,
  val title: String?,
  val height: Float,
  val entities: List<AdaptedEntity>,
  val shapes: List<AdaptedShape>,
  /** What the adapter chose not to draw, by its own words for it, with how many of each. */
  val leftOut: Map<String, Int> = emptyMap(),
  /** What each layer came to, for the adapter's author to check it by. */
  val layers: List<AdaptedLayer> = emptyList(),
  /** The adapter's own paths that found nothing, wherever they were looked up. */
  val neverFound: List<String> = emptyList(),
) {
  val width: Float
    get() = CANVAS_WIDTH

  /**
   * The card a host plays this design as: the entities the shapes follow, in slot order, each with
   * the tap its marker has. It holds this home's entity ids, so it stays in the home.
   */
  fun playbackCard(): CardConfig =
    CardConfig(
      type = cardType,
      raw =
        buildJsonObject {
          put("type", cardType)
          title?.let { put("title", it) }
          put(
            "entities",
            buildJsonArray {
              for (entity in entities) {
                add(
                  buildJsonObject {
                    put("entity", entity.entityId)
                    put(
                      "tap_action",
                      buildJsonObject {
                        put("action", if (entity.toggles) "toggle" else "more-info")
                      },
                    )
                  },
                )
              }
            },
          )
        },
    )

  /** The slot ids of [entities], `light.s0`, `sensor.s1`, …: all a design may name them by. */
  val slotIds: List<String> = entities.mapIndexed { i, entity ->
    CardDesignSlots.slotId(CardDesignSlots.domainOf(entity.entityId), i)
  }

  companion object {
    /** The canvas's width. Its height is the adapter's viewport's, in the same proportion. */
    const val CANVAS_WIDTH: Float = 1000f
  }
}

/**
 * One entity a card follows. [toggles] when a tap on it switches it, else it opens its details; an
 * entity with a marker of each kind is followed twice.
 */
data class AdaptedEntity(val entityId: String, val toggles: Boolean)

/** A point on the card's canvas. */
data class AdaptedPoint(val x: Float, val y: Float)

/** Something drawn on an [AdaptedCard]'s canvas. A `slot` is a position in its `entities`. */
sealed interface AdaptedShape {
  /** A closed outline, filled, stroked or both. */
  data class Polygon(
    val points: List<AdaptedPoint>,
    val fill: AdaptedColor?,
    val stroke: AdaptedColor?,
    val strokeWidth: Float,
  ) : AdaptedShape

  /**
   * A straight line, cut square at its ends; [extended] by half its width past them, so that lines
   * that meet at a corner fill it.
   */
  data class Line(
    val from: AdaptedPoint,
    val to: AdaptedPoint,
    val width: Float,
    val extended: Boolean,
    val color: AdaptedColor,
  ) : AdaptedShape

  /**
   * A bar from [from] towards [to], as full as the reading of the entity in [slot] is between [min]
   * and [max], over a [track] of its whole length. Empty while there is no reading.
   */
  data class Bar(
    val from: AdaptedPoint,
    val to: AdaptedPoint,
    val width: Float,
    val slot: Int,
    val min: Float,
    val max: Float,
    val color: AdaptedColor,
    val track: AdaptedColor?,
  ) : AdaptedShape

  /** Text at [at], over the live state of each of [values]. */
  data class Label(
    val at: AdaptedPoint,
    /** The widest it may be, in canvas units; longer text is cut short. */
    val maxWidth: Float,
    val text: String?,
    val values: List<Int>,
    val color: AdaptedColor,
    val align: Align = Align.Center,
    /** As large as a list's rows, rather than a small caption. */
    val large: Boolean = false,
  ) : AdaptedShape {
    /** Which part of the text is at its point; it is always centred on it from top to bottom. */
    enum class Align {
      Start,
      Center,
      End,
    }
  }

  /**
   * An entity's or a plain thing's place: its [icon], or its live state as text when [showsState].
   * It is coloured [on] while its entity is on and [off] otherwise, and is the entity's tap target.
   */
  data class Marker(
    val at: AdaptedPoint,
    val icon: String,
    val name: String?,
    val slot: Int?,
    val showsState: Boolean,
    val on: AdaptedColor,
    val off: AdaptedColor,
  ) : AdaptedShape
}

/** A colour of a shape. */
sealed interface AdaptedColor {
  /** The card theme's own colour for [role]. */
  data class Theme(val role: Role, val alpha: Float = 1f) : AdaptedColor

  /** `0xAARRGGBB`. */
  data class Fixed(val argb: Int) : AdaptedColor

  /** [on] while the entity in [slot] is on, else [off]. */
  data class ByState(val slot: Int, val on: AdaptedColor, val off: AdaptedColor) : AdaptedColor

  /** [below] while the reading of the entity in [slot] is under [limit], else [otherwise]. */
  data class ByReading(
    val slot: Int,
    val limit: Float,
    val below: AdaptedColor,
    val otherwise: AdaptedColor,
  ) : AdaptedColor

  enum class Role {
    Surface,
    Text,
    Muted,
    Line,
    Accent,
    Active,
    Alert,
  }
}
