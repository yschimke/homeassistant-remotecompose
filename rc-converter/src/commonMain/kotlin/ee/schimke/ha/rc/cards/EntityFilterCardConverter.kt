package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.entityFilterRowId
import ee.schimke.ha.model.entityFilterRows
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardConverter
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `entity-filter` card — filters the configured entity list against its `conditions:` or
 * `state_filter:` ([entityFilterRows]) and forwards the kept entities to a sub-card. Uses the
 * existing GlanceCardConverter / EntitiesCardConverter / TileCardConverter machinery rather than
 * rendering its own visual.
 */
class EntityFilterCardConverter : CardConverter {
  override val cardType: String = CardTypes.ENTITY_FILTER

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int {
    val sub = filteredCard(card, snapshot)
    return CONVERTERS.getValue(sub.type).naturalHeightDp(sub, snapshot)
  }

  /**
   * An entity filter renders as the card it builds over the matching entities: the client filters
   * on live data, and the result keys, binds and taps as that card does.
   */
  override fun designDelegate(card: CardConfig, snapshot: HaSnapshot): CardConfig =
    filteredCard(card, snapshot)

  /**
   * Which entities pass the filter is baked into the captured document: [Render] draws the card
   * over the matching entities as of capture, and no binding adds or removes a row. So when the
   * card renders through its converter (no design for it), an entity starting or stopping to match
   * must re-encode it: the signature is the matching ids followed by the shown card's own
   * signature, or, for a card that keeps up through bindings, its entities' data (a re-encode card
   * takes no binding push, so the rows' values must be in it too). The design path re-keys on the
   * same change through [designDelegate].
   */
  override fun dataSignature(
    card: CardConfig,
    snapshot: HaSnapshot,
    registry: CardRegistry,
  ): String {
    val shown = filteredCard(card, snapshot)
    val shownSignature =
      registry.cardDataSignature(shown, snapshot)
        ?: cardDataSignature(cardEntityIds(shown), snapshot)
    return filteredEntities(card, snapshot).joinToString(",", postfix = "|") + shownSignature
  }

  @Composable
  override fun Render(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) {
    val sub = filteredCard(card, snapshot)
    CONVERTERS.getValue(sub.type).Render(sub, snapshot, modifier)
  }
}

/** The ids of the entities an `entity-filter` card shows ([entityFilterRows]). */
internal fun filteredEntities(card: CardConfig, snapshot: HaSnapshot): List<String> =
  entityFilterRows(card, snapshot).mapNotNull(::entityFilterRowId)

/**
 * The card an entity filter shows: its `card:` over the matching entities, an entities card by
 * default, with no title of its own, as in Home Assistant.
 */
private fun filteredCard(card: CardConfig, snapshot: HaSnapshot): CardConfig {
  val cardCfg = card.raw["card"] as? JsonObject
  // Only these render the filtered rows; anything else falls back to a glance.
  val requested = cardCfg?.get("type")?.primitiveOrNull?.content ?: CardTypes.ENTITIES
  val type = if (requested in CONVERTERS) requested else CardTypes.GLANCE
  val rows = JsonArray(entityFilterRows(card, snapshot))
  val raw = JsonObject(cardCfg.orEmpty() + mapOf("type" to JsonPrimitive(type), "entities" to rows))
  return CardConfig(type = type, raw = raw)
}

private val CONVERTERS =
  listOf(GlanceCardConverter(), EntitiesCardConverter(), TileCardConverter()).associateBy {
    it.cardType
  }
