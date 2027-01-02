package ee.schimke.ha.rc.cards

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.primitiveOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A card for a player that has designs and no converter to fall back on (a wall panel): [of] keeps
 * the options a tile, glance or entities card's design draws and marks the card, and a marked card
 * has a design for an entity of any domain. Without the mark such a card has none, and an app draws
 * it with its converter, in full.
 *
 * What a plain card leaves out: a tile's `features:` and its layout, a row's `secondary_info`, a
 * glance's column count, and rows that show no entity.
 */
object PlainCards {
  private const val MARK = "_plain"

  private val TILE_KEYS =
    setOf(
      "type",
      "entity",
      "name",
      "icon",
      "color",
      TileContent.CONTENT,
      TileCardConverter.STATE_POSITION,
    )
  private val LIST_KEYS = setOf("type", "title", "entities")
  private val ROW_KEYS = setOf("entity", "name", "icon", "tap_action")

  /**
   * Row types that show something else than their entity's state: these stay, so no design fits.
   */
  private val OTHER_ROWS = setOf("attribute", "button", "buttons", "conditional", "weblink")

  /** [card], and the cards in it, as a player without converters draws them. */
  fun of(card: JsonObject): JsonObject {
    val children = card["cards"] as? JsonArray
    val keys =
      when (card["type"]?.primitiveOrNull?.contentOrNull) {
        CardTypes.TILE -> TILE_KEYS
        CardTypes.GLANCE,
        CardTypes.ENTITIES -> LIST_KEYS
        else -> null
      }
    return when {
      keys != null ->
        JsonObject(
          card
            .filterKeys { it in keys }
            .mapValues { (key, value) -> if (key == "entities") rows(value) else value } +
            (MARK to JsonPrimitive(true)),
        )
      children != null ->
        JsonObject(
          card + ("cards" to JsonArray(children.map { if (it is JsonObject) of(it) else it })),
        )
      else -> card
    }
  }

  private fun rows(rows: JsonElement): JsonElement {
    if (rows !is JsonArray) return rows
    return JsonArray(
      rows.mapNotNull { row ->
        val type = (row as? JsonObject)?.get("type")?.primitiveOrNull?.contentOrNull
        when {
          row !is JsonObject || type in OTHER_ROWS -> row
          row["entity"] == null -> null
          else -> JsonObject(row.filterKeys { it in ROW_KEYS })
        }
      },
    )
  }

  internal fun isPlain(card: CardConfig): Boolean = MARK in card.raw

  /** [card]'s config keys, without the mark. */
  internal fun keysOf(card: CardConfig): Set<String> = card.raw.keys - MARK
}
