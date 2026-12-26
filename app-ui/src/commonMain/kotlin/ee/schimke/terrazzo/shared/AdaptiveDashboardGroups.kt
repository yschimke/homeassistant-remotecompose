package ee.schimke.terrazzo.shared

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardKey
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.View
import ee.schimke.ha.model.cardVisible
import ee.schimke.ha.model.visibilityShows
import kotlinx.serialization.json.*

/** A heading and its content travel together; unrelated tall cards never reserve a whole row. */
internal data class DashboardGroup(
  val id: String,
  val title: String?,
  val cards: List<Pair<CardKey, CardConfig>>,
)

internal fun dashboardGroups(
  view: View,
  path: String?,
  viewIndex: Int,
  snapshot: HaSnapshot = HaSnapshot(),
): List<DashboardGroup> = buildList {
  val viewPath = view.path ?: "view-$viewIndex"
  fun partition(cards: List<CardConfig>, section: Int?, title: String?) {
    var heading = title
    var batch = mutableListOf<Pair<CardKey, CardConfig>>()
    var ordinal = 0
    fun flush() {
      if (batch.isNotEmpty()) {
        add(DashboardGroup("${section ?: "cards"}-${ordinal++}", heading, batch.toList()))
        batch = mutableListOf()
      }
    }
    val grouped = section != null || cards.any { it.type == "heading" }
    cards.forEachIndexed { index, card ->
      if (!cardVisible(card, snapshot)) return@forEachIndexed
      val label = (card.raw["heading"] as? JsonPrimitive)?.contentOrNull
      // Keep actionable headings in the content, so grouping cannot drop a control.
      if (
        card.type == "heading" &&
          label != null &&
          card.raw["tap_action"] == null &&
          card.raw["entity"] == null
      ) {
        flush()
        heading = label
      } else {
        batch += CardKey(path, viewPath, section, index, card.type) to card
        if (!grouped) flush()
      }
    }
    flush()
  }
  partition(view.cards, null, null)
  view.sections.forEachIndexed { index, section ->
    if (visibilityShows(section.visibility, snapshot))
      partition(section.cards, index, section.title)
  }
}

internal fun dashboardColumnCount(width: Float, maxColumns: Int?): Int =
  ((width + 16) / 360).toInt().coerceAtLeast(1).coerceAtMost((maxColumns ?: 4).coerceIn(1, 6))

/** The columns Home Assistant divides a section into, and a card's `grid_options` counts. */
internal const val SECTION_COLUMNS = 12

/** Narrower than this and a card has no room for its name. */
private const val MIN_CARD_SPAN = 4

/** A section's card and how many of its [SECTION_COLUMNS] it takes. */
internal data class PlacedCard(val key: CardKey, val card: CardConfig, val span: Int)

/**
 * [cards] in rows, as Home Assistant lays a section out: each takes the columns its `grid_options`
 * asks for, or else half the section for a tile and all of it for any other card. Outside a section
 * every card has its own row.
 */
internal fun sectionRows(cards: List<Pair<CardKey, CardConfig>>): List<List<PlacedCard>> =
  buildList {
    var row = mutableListOf<PlacedCard>()
    cards.forEach { (key, card) ->
      val placed =
        PlacedCard(key, card, if (key.sectionIndex == null) SECTION_COLUMNS else span(card))
      if (row.isNotEmpty() && row.sumOf { it.span } + placed.span > SECTION_COLUMNS) {
        add(row)
        row = mutableListOf()
      }
      row += placed
    }
    if (row.isNotEmpty()) add(row)
  }

private fun span(card: CardConfig): Int {
  val asked =
    ((card.raw["grid_options"] as? JsonObject)?.get("columns") as? JsonPrimitive)?.contentOrNull
  return when {
    asked == "full" -> SECTION_COLUMNS
    asked?.toIntOrNull() != null -> asked.toInt().coerceIn(MIN_CARD_SPAN, SECTION_COLUMNS)
    card.type == "tile" -> SECTION_COLUMNS / 2
    else -> SECTION_COLUMNS
  }
}

internal fun childCards(card: CardConfig): List<CardConfig> =
  (card.raw["cards"] as? JsonArray)
    ?.mapNotNull { raw ->
      val obj = raw as? JsonObject ?: return@mapNotNull null
      val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
      CardConfig(type, obj)
    }
    .orEmpty()
