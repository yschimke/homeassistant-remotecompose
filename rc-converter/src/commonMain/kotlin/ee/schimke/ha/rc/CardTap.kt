package ee.schimke.ha.rc

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.displayName
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.model.visibilityShows
import ee.schimke.ha.rc.cards.bambuSeriesIds
import ee.schimke.ha.rc.cards.shownCard
import ee.schimke.ha.rc.components.HaAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a tap on a card does where the card's own drawing took no tap. A chart, a Markdown card or
 * the face of a thermostat has nothing to press, so its host answers for it
 * (docs/architecture/card-taps.md).
 */
sealed interface CardTap {
  /** The card's `tap_action`, which its drawing has no part for. */
  data class Run(val action: HaAction) : CardTap

  /** Nothing better to do: show the entities behind the card, with their history. */
  data class Show(val details: CardDetails) : CardTap
}

/** What a card shows, for its details: every entity it draws, over the time it draws them. */
data class CardDetails(
  val title: String,
  val series: List<CardSeries>,
  /** The card's own `hours_to_show`, in whole hours; null for a card that has none. */
  val hours: Int?,
) {
  val entityIds: List<String>
    get() = series.map { it.entityId }

  /** Home Assistant's own history page, with every series on it. */
  val historyPath: String
    get() = "/history?entity_id=" + entityIds.joinToString(",")
}

/** One entity of a card's details, under the [name] the card gives it. */
data class CardSeries(val entityId: String, val name: String)

/**
 * What a tap on [card] does when nothing in its drawing took it: its `tap_action`, else its
 * details. Null for a card that says `none`, and for one with no entity behind it (a clock, a plain
 * heading).
 */
fun cardTap(
  card: CardConfig,
  snapshot: HaSnapshot,
  registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
): CardTap? {
  val shown = CardDesignTemplates.designCard(card, snapshot, registry)
  (shown.raw["tap_action"] as? JsonObject)?.let { configured ->
    val action = parseHaAction(configured, shown.raw["entity"]?.primitiveOrNull?.contentOrNull)
    return if (action == HaAction.None) null else CardTap.Run(action)
  }
  // An area card names where it goes in a key of its own.
  shown.raw
    .text("navigation_path")
    ?.takeIf { shown.type == CardTypes.AREA }
    ?.let {
      return CardTap.Run(HaAction.Navigate(it))
    }
  return cardDetails(shown, snapshot, registry)?.let { CardTap.Show(it) }
}

/** The details of [card]; null when it has no entity. */
fun cardDetails(
  card: CardConfig,
  snapshot: HaSnapshot,
  registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
): CardDetails? {
  val shown = CardDesignTemplates.designCard(card, snapshot, registry)
  val named = LinkedHashMap<String, String?>()
  collectSeries(shown.raw, snapshot, registry, named)
  // An entity Home Assistant no longer has draws nothing, unless it is all the card has.
  val known = named.filterKeys { it in snapshot.states }.ifEmpty { named }
  if (known.isEmpty()) return null
  val series = known.map { (id, name) ->
    CardSeries(id, name ?: snapshot.states[id]?.displayName ?: id)
  }
  val title =
    listOf("title", "heading", "name").firstNotNullOfOrNull { shown.raw.text(it) }
      ?: series
        .take(2)
        .joinToString(", ") { it.name }
        .let {
          if (series.size > 2) "$it +${series.size - 2}" else it
        }
  val hours = shown.raw.text("hours_to_show")?.toDoubleOrNull()?.takeIf { it >= 1 }?.toInt()
  return CardDetails(title, series, hours)
}

/** Where a card's config holds the entities it draws. Its actions name others. */
private val PART_KEYS = listOf("entities", "badges", "elements")

/** Where it holds other cards. */
private val CARD_KEYS = listOf("card", "cards")

private fun collectSeries(
  element: JsonElement,
  snapshot: HaSnapshot,
  registry: CardRegistry,
  into: MutableMap<String, String?>,
) {
  when (element) {
    is JsonPrimitive -> element.contentOrNull?.let { into.addEntity(it, null) }
    is JsonArray -> element.forEach { collectSeries(it, snapshot, registry, into) }
    is JsonObject -> {
      // A conditional that is the tapped card, with nothing to show.
      if (element.text("type") == CardTypes.CONDITIONAL) return
      element.text("entity")?.let { into.addEntity(it, element.text("name")) }
      // A printer's card names its device, not its entities.
      element.text("type")?.let { type ->
        bambuSeriesIds(CardConfig(type, element), snapshot).forEach { into.addEntity(it, null) }
      }
      if (element.text("type") == CardTypes.MARKDOWN) {
        element.text("content")?.let { content ->
          // Any quoted word with a dot could be something else: only entities there are count.
          TEMPLATE_ENTITY.findAll(content)
            .map { match -> match.groupValues.drop(1).first { it.isNotEmpty() } }
            .filter { it in snapshot.states }
            .forEach { into.addEntity(it, null) }
        }
      }
      PART_KEYS.forEach { key ->
        val parts = element[key]
        (parts as? JsonArray ?: listOfNotNull(parts))
          .filter { visibilityShows((it as? JsonObject)?.get("visibility"), snapshot) }
          .forEach { collectSeries(it, snapshot, registry, into) }
      }
      CARD_KEYS.forEach { key ->
        val cards = element[key]
        (cards as? JsonArray ?: listOfNotNull(cards)).filterIsInstance<JsonObject>().forEach { raw
          ->
          // What the card inside draws now: nothing while it is hidden, or another card (a
          // conditional's, an entity filter's rows).
          shownCard(CardConfig(raw.text("type") ?: return@forEach, raw), snapshot)?.let {
            val drawn = CardDesignTemplates.designCard(it, snapshot, registry)
            collectSeries(drawn.raw, snapshot, registry, into)
          }
        }
      }
    }
  }
}

private fun MutableMap<String, String?>.addEntity(id: String, name: String?) {
  if (ENTITY_ID.matches(id) && this[id] == null) this[id] = name
}

private fun JsonObject.text(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private val ENTITY_ID = Regex("[a-z0-9_]+\\.[a-z0-9_]+")

/** `'sensor.boiler'` in a template's function, or `states.sensor.boiler`. */
private val TEMPLATE_ENTITY =
  Regex("['\"]([a-z0-9_]+\\.[a-z0-9_]+)['\"]|\\bstates\\.([a-z0-9_]+\\.[a-z0-9_]+)")
