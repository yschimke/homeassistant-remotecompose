package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.cardVisible
import ee.schimke.ha.model.lovelaceConditions
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.CardConverter
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.cardHeightDp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * HA `conditional` card — wraps another card and only renders it when every entry in `conditions:`
 * matches the current snapshot.
 *
 * Supported condition shorthands (each entry may use the legacy short form or the explicit
 * `condition:` discriminator):
 *
 * - `state` (default): match `entity` against `state` (or `state_not`). Both scalars and arrays of
 *   allowed values are accepted.
 * - `numeric_state`: match `entity` numerically against `above` / `below`. The entity's state must
 *   parse as a number.
 * - `user`, `screen`, and `and` / `or` / `not` ([lovelaceConditions]).
 *
 * A condition that can't be checked here (another kind, or `screen` in a widget) counts as "true",
 * so the inner card renders rather than being silently hidden.
 *
 * Height delegation needs the [CardRegistry] but [naturalHeightDp] is not `@Composable`; pass the
 * registry in if you want the inner card's height when conditions match.
 */
class ConditionalCardConverter(private val registryForHeight: CardRegistry? = null) :
  CardConverter {
  override val cardType: String = CardTypes.CONDITIONAL

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int {
    if (!conditionsMet(card, snapshot)) return 0
    val inner = innerCard(card) ?: return 0
    return registryForHeight?.cardHeightDp(inner, snapshot) ?: 160
  }

  /**
   * While its conditions hold, a conditional card renders as its inner card's design; the client
   * evaluates the conditions on live data. Otherwise it shows nothing, through the converter.
   */
  override fun designDelegate(card: CardConfig, snapshot: HaSnapshot): CardConfig? =
    if (conditionsMet(card, snapshot)) innerCard(card) else null

  @Composable
  override fun Render(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) {
    if (!conditionsMet(card, snapshot)) return
    val inner = innerCard(card) ?: return
    RenderChild(inner, snapshot, modifier)
  }
}

/**
 * What [card] draws right now in a section or a container: a conditional's inner card while its
 * conditions hold, null while they or the card's `visibility:` hide it; any other card is itself. A
 * container sizes and places its children by this, so a hidden card takes no cell and a shown
 * conditional sizes like the card it shows. A card that shows or hides re-encodes its container
 * through [cardVisibilitySignature].
 */
internal fun shownCard(card: CardConfig, snapshot: HaSnapshot): CardConfig? =
  if (!cardVisible(card, snapshot)) null
  else if (card.type != CardTypes.CONDITIONAL) card
  else if (conditionsMet(card, snapshot)) innerCard(card)?.let { shownCard(it, snapshot) } else null

/**
 * Which of the cards in [card]'s tree that can hide (a conditional: itself, a stack's or grid's
 * child, a nested one; or a child with `visibility:` or `show_empty:`) are shown under [snapshot],
 * or null when it holds none. Such a card is drawn, or left out, at encode time, and a grid lays
 * its cells out around the ones shown, so a host keys its capture on this: a condition flipping
 * re-encodes the card. Like [cardIconSignature] it joins the key without turning the card's live
 * bindings off.
 */
fun cardVisibilitySignature(card: CardConfig, snapshot: HaSnapshot): String? {
  val flags = StringBuilder()
  // [card]'s own visibility is its host's to apply; every card inside it is checked as [shownCard]
  // does, through conditionals too.
  fun walk(c: CardConfig, inside: Boolean = true) {
    if (inside && ("visibility" in c.raw || "show_empty" in c.raw)) {
      val visible = cardVisible(c, snapshot)
      flags.append(if (visible) 'v' else 'h')
      if (!visible) return
    }
    if (c.type == CardTypes.CONDITIONAL) {
      val met = conditionsMet(c, snapshot)
      flags.append(if (met) '1' else '0')
      if (met) innerCard(c)?.let { walk(it) }
      return
    }
    remoteComposeInnerCard(c)?.let {
      walk(it)
      return
    }
    (c.raw["cards"] as? JsonArray)?.forEach { el ->
      val obj = el as? JsonObject ?: return@forEach
      val type = (obj["type"] as? JsonPrimitive)?.content ?: return@forEach
      walk(CardConfig(type = type, raw = obj))
    }
  }
  walk(card, inside = false)
  return flags.takeIf { it.isNotEmpty() }?.toString()
}

private fun innerCard(card: CardConfig): CardConfig? {
  val obj = card.raw["card"] as? JsonObject ?: return null
  val type = obj["type"]?.primitiveOrNull?.content ?: return null
  return CardConfig(type = type, raw = obj)
}

private fun conditionsMet(card: CardConfig, snapshot: HaSnapshot): Boolean =
  lovelaceConditions(card.raw["conditions"], snapshot) != false
