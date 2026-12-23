package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardSizeMode
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.LocalCardSizeMode
import ee.schimke.ha.rc.LocalWidgetCaptureSizeDp
import ee.schimke.ha.rc.components.HaGlanceCellData
import ee.schimke.ha.rc.components.HaGlanceCellForm
import ee.schimke.ha.rc.components.HaGlanceData
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.RemoteHaGlance
import ee.schimke.ha.rc.defaultTapActionFor
import ee.schimke.ha.rc.design.DesignedCardConverter
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.icons.withIcons
import ee.schimke.ha.rc.parseHaAction
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * HA `glance` card — titled grid of compact entity cells. Each entry is either a bare `entity_id`
 * or `{ entity, name?, icon?, tap_action? }`.
 *
 * Its layout is its card design, `glance.uid` ([GlanceDesignParts]): the grid on a dashboard and in
 * a launcher cell, the first entity as a tile in a one-cell launcher widget, and in a Wear slot the
 * cells without the title (and, in the Small container, without their names).
 */
class GlanceCardConverter : DesignedCardConverter() {
  override val cardType: String = CardTypes.GLANCE

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int {
    val title = if (card.raw["title"] != null) 40 else 0
    return title + 112 // HA glance cell is ~112dp tall (icon + name + state).
  }

  /**
   * A titled list of plain entity rows renders from a card design: per row, the [EntityDesign]
   * properties of its entity, plus the row count and the title's size bucket.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? =
    EntityDesign.list(card, snapshot, TEMPLATE_CONFIG_KEYS)

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? =
    EntityDesign.listTemplate(cardType, properties)

  /** The cells [card] shows, one per entity it lists. */
  @Composable
  internal fun cellsOf(card: CardConfig, snapshot: HaSnapshot): List<HaGlanceCellData> {
    val entries: List<JsonElement> = card.raw["entities"]?.jsonArray ?: emptyList()
    return entries.mapNotNull { el ->
      val (eid, row) = normalize(el)
      val entity = eid?.let { snapshot.states[it] }
      val name =
        row?.get("name")?.jsonPrimitive?.content
          ?: entity?.attributes?.get("friendly_name")?.jsonPrimitive?.content
          ?: eid
          ?: "—"
      val tapCfg = row?.get("tap_action")?.jsonObject
      val tapAction = if (tapCfg != null) parseHaAction(tapCfg, eid) else defaultTapActionFor(eid)
      val icons = HaIconMap.entityIcons(row?.get("icon")?.jsonPrimitive?.content, entity)
      HaGlanceCellData(
        entityId = eid,
        name = name,
        state = LiveValues.state(eid, formatState(entity, snapshot)),
        icon = icons.icon,
        accent = HaStateColor.toggleAccentFor(eid, entity).withIcons(icons),
        tapAction = tapAction,
      )
    }
  }

  /**
   * The glance grid: its title over its cells. In a fixed canvas (a launcher widget or a Wear slot)
   * the host pins a canvas taller than one row of cells; the grid fills it rather than gluing the
   * cells to the top over a blank half-cell, and a launcher widget, knowing its size, holds as many
   * cells to a row as are wide enough for a name and as many rows as its height holds. Density
   * before identity: a title that leaves no room for a row of cells goes first.
   */
  @Composable
  internal fun Grid(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) {
    val title = card.raw["title"]?.jsonPrimitive?.content
    val cells = cellsOf(card, snapshot)
    val fillHeight = LocalCardSizeMode.current == CardSizeMode.Fixed
    val size = LocalWidgetCaptureSizeDp.current
    val grid = size?.let { gridFor(it.widthDp, it.heightDp, title != null, cells.size) }
    RemoteHaGlance(
      HaGlanceData(
        title = title?.takeIf { grid == null || grid.showTitle },
        cells = grid?.let { cells.take(it.perRow * it.rows) } ?: cells,
      ),
      modifier = modifier,
      fillHeight = fillHeight,
      cellsPerRow = grid?.perRow ?: GLANCE_MAX_CELLS_PER_ROW,
      cellForm = grid?.form ?: HaGlanceCellForm.Reference,
    )
  }

  internal companion object {
    val TEMPLATE_CONFIG_KEYS = setOf("type", "title", "entities")

    /**
     * The most cells a glance row holds, as on the dashboard, and in a widget four columns wide.
     */
    const val GLANCE_MAX_CELLS_PER_ROW = 3
    const val GLANCE_WIDE_MAX_CELLS_PER_ROW = 4
    const val GLANCE_WIDE_MIN_WIDTH_DP = 320

    /** The narrowest a cell can be and still show a short name: `Kitchen` at label size. */
    const val GLANCE_MIN_CELL_WIDTH_DP = 60

    /** A cell's height: name, icon, state and their spacing. */
    const val GLANCE_CELL_HEIGHT_DP = 76

    /** The least room a cell needs for its large icon and state. */
    const val GLANCE_LARGE_CELL_WIDTH_DP = 72
    const val GLANCE_LARGE_CELL_HEIGHT_DP = 104

    /** The card's padding either side, and a title's line under it. */
    const val GLANCE_PADDING_DP = 24
    const val GLANCE_TITLE_DP = 28

    /** How a launcher widget lays its cells out. */
    class Grid(
      val perRow: Int,
      val rows: Int,
      val showTitle: Boolean,
      val form: HaGlanceCellForm,
    )

    /**
     * The grid of [count] cells in a [widthDp] × [heightDp] widget: as many as it holds, at least
     * one, in rows of even length. Entities before identity: a title that costs a row of cells the
     * card has goes first.
     */
    fun gridFor(widthDp: Int, heightDp: Int, titled: Boolean, count: Int): Grid {
      val width = widthDp - GLANCE_PADDING_DP
      val height = heightDp - GLANCE_PADDING_DP
      val mostPerRow =
        if (widthDp >= GLANCE_WIDE_MIN_WIDTH_DP) GLANCE_WIDE_MAX_CELLS_PER_ROW
        else GLANCE_MAX_CELLS_PER_ROW
      val fitPerRow = (width / GLANCE_MIN_CELL_WIDTH_DP).coerceIn(1, mostPerRow)
      val needed = ceilDiv(count.coerceAtLeast(1), fitPerRow)
      val underTitle = (height - GLANCE_TITLE_DP) / GLANCE_CELL_HEIGHT_DP
      val alone = (height / GLANCE_CELL_HEIGHT_DP).coerceAtLeast(1)
      val showTitle = titled && underTitle >= 1 && underTitle >= minOf(needed, alone)
      val rows = minOf(needed, if (showTitle) underTitle else alone)
      // Five cells in two rows are three and two, not four and one.
      val perRow = minOf(fitPerRow, ceilDiv(count.coerceAtLeast(1), rows))
      val rowHeight = (height - if (showTitle) GLANCE_TITLE_DP else 0) / rows
      val large =
        width / perRow >= GLANCE_LARGE_CELL_WIDTH_DP && rowHeight >= GLANCE_LARGE_CELL_HEIGHT_DP
      return Grid(
        perRow,
        rows,
        showTitle,
        if (large) HaGlanceCellForm.WidgetLarge else HaGlanceCellForm.Widget,
      )
    }

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b
  }

  private fun normalize(el: JsonElement): Pair<String?, JsonObject?> =
    when (el) {
      is JsonPrimitive -> el.content to null
      is JsonObject -> (el["entity"]?.jsonPrimitive?.content) to el
      else -> null to null
    }
}
