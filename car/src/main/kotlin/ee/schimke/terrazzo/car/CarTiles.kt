package ee.schimke.terrazzo.car

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.cardVisible
import ee.schimke.ha.model.lovelaceConditions
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.model.visibilityShows
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.icons.HaIconMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One thing on a dashboard as a car shows it: an icon, a name, a value and at most one tap. */
data class CarTile(
  val entityId: String,
  val name: String,
  /** The state in words, as the dashboard's cards show it. */
  val value: String,
  /** The Material Design Icon's name, for the state it is in. */
  val icon: String,
  val on: Boolean,
  /** What a tap does now, or null for something only to read. */
  val control: CarControl? = null,
)

/** The tiles under one of the dashboard's headings, in the dashboard's order. */
data class CarGroup(val title: String?, val tiles: List<CarTile>)

/**
 * [dashboard] as groups of tiles. Google allows a home app no pictures in a car, so the cards
 * themselves can't be drawn there; what they are about can. Every entity the dashboard's visible
 * cards show becomes one tile, where it first appears, under the heading it stands below. The
 * author's names, icons, conditions and `visibility:` hold; cards that are only a chart, a camera
 * or text have nothing to show.
 */
fun carGroups(dashboard: Dashboard, snapshot: HaSnapshot): List<CarGroup> =
  CarTileWalk(snapshot).walk(dashboard)

private class CarTileWalk(private val snapshot: HaSnapshot) {
  private val found = LinkedHashMap<String, Pair<String?, CarTile>>()

  fun walk(dashboard: Dashboard): List<CarGroup> {
    for (view in dashboard.views) {
      val title = view.title?.takeIf { dashboard.views.size > 1 }
      view.badges.forEach { badge ->
        if (visibilityShows(badge["visibility"], snapshot)) entity(badge, title)
      }
      cards(view.cards, title)
      view.sections
        .filter { visibilityShows(it.visibility, snapshot) }
        .forEach { cards(it.cards, it.title?.ifBlank { null } ?: title) }
    }
    return found.values.groupBy({ it.first }, { it.second }).map { (title, tiles) ->
      CarGroup(title, tiles)
    }
  }

  /** [cards] in order: a heading names the ones after it. */
  private fun cards(cards: List<CardConfig>, title: String?) {
    var current = title
    for (card in cards) {
      if (!cardVisible(card, snapshot)) continue
      val shown = remoteComposeInnerCard(card) ?: card
      if (shown.type == "heading") current = shown.raw.text("heading") ?: current
      else card(shown, current)
    }
  }

  private fun card(card: CardConfig, title: String?) {
    val raw = card.raw
    if (card.type in WITHOUT_TILES) return
    if (card.type == "conditional") {
      if (lovelaceConditions(raw["conditions"], snapshot) != true) return
      cards(listOfNotNull(raw["card"].asCard()), title)
      return
    }
    val within = raw.text("title") ?: title
    entity(raw, within)
    (raw["entities"] as? JsonArray)?.forEach { row ->
      when (row) {
        is JsonPrimitive -> entity(JsonObject(mapOf("entity" to row)), within)
        is JsonObject -> if (visibilityShows(row["visibility"], snapshot)) entity(row, within)
        else -> Unit
      }
    }
    cards(
      (raw["cards"] as? JsonArray).orEmpty().mapNotNull { it.asCard() } +
        listOfNotNull(raw["card"].asCard()),
      within,
    )
  }

  /** The entity a card, a row or a badge [config] names, unless the dashboard showed it before. */
  private fun entity(config: JsonObject, title: String?) {
    val id = config.text("entity") ?: return
    val entity = snapshot.states[id] ?: return
    if (id in found || id.substringBefore('.') in WITHOUT_VALUES) return
    val name = config.text("name") ?: HaLiveBindings.name(entity)
    val control = carControl(entity, name, config, snapshot)
    // The state of one of these is when it was last used, if ever: what it does says more.
    val verb =
      control?.verb.takeIf {
        control?.domain in MOMENTARY || control?.domain == "script" && entity.state == "off"
      }
    found[id] =
      title to
        CarTile(
          entityId = id,
          name = name,
          value = verb ?: formatState(entity, snapshot),
          icon = HaIconMap.resolveNameForState(config.text("icon"), entity),
          on = HaLiveBindings.isOn(id, entity.state) && HaLiveBindings.isAvailable(entity.state),
          control = control,
        )
  }

  private fun JsonElement?.asCard(): CardConfig? {
    val raw = this as? JsonObject ?: return null
    return CardConfig(raw.text("type") ?: return null, raw)
  }

  private companion object {
    /** A picture has no words to show. */
    val WITHOUT_VALUES = setOf("camera", "image")

    /** Done on a tap and over: they are never on or off. */
    val MOMENTARY = setOf("button", "input_button", "scene")

    /** Charts, maps and logs: what their entities are now isn't what they are for. */
    val WITHOUT_TILES =
      setOf("history-graph", "statistics-graph", "statistic", "logbook", "map", "iframe")
  }
}

internal fun JsonObject.text(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/** One screen's worth of a dashboard, and what is left for the next. */
data class CarPage(val groups: List<CarGroup>, val hasMore: Boolean)

/**
 * The [index]th page of [groups] at [limit] tiles a page: how many the car draws is up to the car.
 * A page that isn't the last gives up one place for the way to the next. A group cut by a page's
 * end goes on under its own title.
 */
fun carPage(groups: List<CarGroup>, index: Int, limit: Int): CarPage {
  val size = maxOf(limit, 2)
  var rest = groups.flatMap { group -> group.tiles.map { group.title to it } }
  repeat(index) {
    if (rest.size > size) rest = rest.drop(size - 1) else return CarPage(emptyList(), false)
  }
  val hasMore = rest.size > size
  val shown = if (hasMore) rest.take(size - 1) else rest
  return CarPage(
    shown.groupBy({ it.first }, { it.second }).map { (title, tiles) -> CarGroup(title, tiles) },
    hasMore,
  )
}
