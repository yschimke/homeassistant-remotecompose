package ee.schimke.terrazzo.shared

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.cardVisible
import ee.schimke.ha.model.lovelaceConditions
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What [card] draws now, or null while its `visibility:` or its conditions hide it. Resolves nested
 * wrappers before packing cells, so hidden cards leave no empty grid slots.
 */
internal fun visibleDashboardCard(card: CardConfig, snapshot: HaSnapshot): CardConfig? {
  if (!cardVisible(card, snapshot)) return null
  if (card.type != "conditional") return card
  return when (lovelaceConditions(card.raw["conditions"], snapshot)) {
    false -> null
    null -> card // The leaf renderer explains the unsupported condition without showing its child.
    true -> {
      val raw = card.raw["card"] as? JsonObject ?: return card
      val type = (raw["type"] as? JsonPrimitive)?.contentOrNull ?: return card
      visibleDashboardCard(CardConfig(type, raw), snapshot)
    }
  }
}
