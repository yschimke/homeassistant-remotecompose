package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.objectOrNull
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.BreakpointAxis
import ee.schimke.ha.rc.CardSizeMode
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.LocalCardSizeMode
import ee.schimke.ha.rc.LocalFixedCanvasAxis
import ee.schimke.ha.rc.LocalWidgetCaptureSizeDp
import ee.schimke.ha.rc.RemoteMinSizeGate
import ee.schimke.ha.rc.RemoteSizeBreakpoint
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.components.EntityRowMinHeightDp
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaEntitiesData
import ee.schimke.ha.rc.components.HaEntitiesFit
import ee.schimke.ha.rc.components.HaEntityRowData
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.LocalHostEditsInputs
import ee.schimke.ha.rc.components.LocalHostPicksOptions
import ee.schimke.ha.rc.components.RemoteHaEntities
import ee.schimke.ha.rc.components.RemoteHaEntitiesFitted
import ee.schimke.ha.rc.components.RemoteHaEntityRow
import ee.schimke.ha.rc.components.RemoteHaInput
import ee.schimke.ha.rc.components.RemoteHaInputForm
import ee.schimke.ha.rc.components.entityLooks
import ee.schimke.ha.rc.defaultTapActionFor
import ee.schimke.ha.rc.design.DesignedCardConverter
import ee.schimke.ha.rc.encodeHaAction
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.icons.withIcons
import ee.schimke.ha.rc.parseHaAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * HA `entities` card — a titled list of entity rows. Each entry is either a bare `entity_id` or `{
 * entity, name?, icon?, tap_action? }`.
 *
 * HA's special rows — an entry with a `type` and no `entity` (`section`, `divider`, `weblink`,
 * `buttons`, `call-service` / `perform-action`, `cast`, `conditional`, `custom:*`) — are not drawn:
 * they are not entity rows, and drawing them as one gave a "—" row with a switch.
 *
 * Its layout is its card design, `entities.uid` ([EntitiesDesignParts]): the whole list on a
 * dashboard, [LauncherList] in a launcher cell (the first entity as a tile in one too narrow for a
 * list, [compactLauncherTile]) and [WearList] in a Wear slot.
 */
class EntitiesCardConverter : DesignedCardConverter() {
  override val cardType: String = CardTypes.ENTITIES

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int {
    val rows = entityRows(card).size
    val title = if (card.raw["title"] != null) 36 else 0
    return title + 16 + EntityRowMinHeightDp * rows // title + top-pad + one touch-target row each.
  }

  /**
   * A titled list of plain entity rows renders from a card design: per row, the [EntityDesign]
   * properties of its entity, plus the row count and the title's size bucket.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? =
    if (
      !PlainCards.isPlain(card) &&
        cardEntityIds(card).any { it.substringBefore('.') in INPUT_DOMAINS }
    )
      null
    else EntityDesign.list(card, snapshot, TEMPLATE_CONFIG_KEYS)

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? =
    EntityDesign.listTemplate(cardType, properties)

  override fun dataSignature(card: CardConfig, snapshot: HaSnapshot): String? =
    if (cardEntityIds(card).any { it.substringBefore('.') in INPUT_DOMAINS })
      cardDataSignature(cardEntityIds(card), snapshot)
    else null

  /**
   * A Wear slot: every container is the same width and the small and large ones differ only in
   * height, so the single gate is on height ([LocalFixedCanvasAxis]). Both tiers are a list of
   * whole rows — icon, name, state — never a strip of glance cells, whose unbounded labels ran into
   * each other across a 184dp slot and whose icon column overflowed its height.
   * * **Small** (`h < 80`, ~44dp of content): the first [WEAR_SMALL_ROWS] rows, no title.
   * * **Large** (`h ≥ 80`, ~96dp of content): the title over the first [WEAR_LARGE_ROWS] rows (one
   *   more without a title), at body size.
   *
   * Rows share the slot's height and centre in their share, so a short list fills the slot. The
   * rows' live on/off looks are created once, outside the gate, and shared by both tiers, so a
   * baked design template shows each entity's real state and no `<entity>.is_on` is registered
   * twice.
   */
  @Composable
  internal fun WearList(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) {
    val title = card.raw["title"]?.primitiveOrNull?.content
    val largeRows = if (title != null) WEAR_LARGE_ROWS else WEAR_LARGE_ROWS + 1
    val rows = rows(card, snapshot).take(maxOf(WEAR_SMALL_ROWS, largeRows))
    // Both tiers draw the same entities, so their live on/off looks are registered once, here,
    // and shared: a design template bakes them, and neither branch registers `is_on` twice.
    val looks = entityLooks(rows)
    RemoteSizeBreakpoint(
      thresholdsDp = intArrayOf(WEAR_LARGE_MIN_HEIGHT_DP),
      axis = BreakpointAxis.Height,
      modifier = modifier.fillMaxSize(),
    ) { tier ->
      when (tier) {
        0 ->
          RemoteHaEntitiesFitted(
            HaEntitiesData(title = null, rows = rows.take(WEAR_SMALL_ROWS)),
            HaEntitiesFit.Compact,
            RemoteModifier.fillMaxSize(),
            looks = looks,
          )
        else ->
          RemoteHaEntitiesFitted(
            HaEntitiesData(title = title, rows = rows.take(largeRows)),
            HaEntitiesFit.Compact,
            RemoteModifier.fillMaxSize(),
            largeText = true,
            looks = looks,
          )
      }
    }
  }

  /**
   * A launcher widget. One 2-D gate ([RemoteMinSizeGate], a single expression, so it survives
   * alpha010's #224 collapse of nested and `.and()` gates):
   * * **List** (narrower than [LAUNCHER_EXPANDED_MIN_WIDTH_DP], or too short for every row at
   *   [HaEntitiesFit.Expanded] height): the Wrap list with dense rows — four 15sp rows plus the
   *   title fill a `3×2` cell only with 4dp rather than 6dp row padding.
   * * **Expanded** (wide enough, and tall enough for the title plus every row at
   *   [HaEntitiesFit.Expanded]'s 36dp): the same rows spread over the widget's height with a bigger
   *   icon and the value a step up, so a `4×3` or `5×4` widget reads larger rather than showing a
   *   strip of glance cells in a mostly empty box.
   *
   * The height minimum comes from the row count, so a long list stays on the dense rows until the
   * widget can hold every row expanded. Width not height used to be the only axis because the
   * matrix and launcher pin width; the launcher capture knows both dimensions (it selects the tier
   * at capture time), and the matrix's fixed cells pin both.
   */
  @Composable
  internal fun LauncherList(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) {
    val title = card.raw["title"]?.primitiveOrNull?.content
    val captureSize = LocalWidgetCaptureSizeDp.current
    val sizedAtCapture = captureSize != null
    val rowCount = entityRows(card).size
    val fit = HaEntitiesFit.Expanded
    val minHeightDp =
      fit.verticalPaddingDp +
        (if (title != null) fit.titleHeightDp else 0) +
        rowCount * fit.rowMinHeightDp
    RemoteMinSizeGate(
      minWidthDp = LAUNCHER_EXPANDED_MIN_WIDTH_DP,
      minHeightDp = minHeightDp,
      modifier = modifier.fillMaxSize(),
    ) { roomy ->
      if (roomy) {
        val rows = rows(card, snapshot)
        RemoteHaEntitiesFitted(
          HaEntitiesData(title = title, rows = rows),
          fit,
          RemoteModifier.fillMaxSize(),
          // A launcher capture (live widget or design template) records only this tier, so its
          // rows can register `is_on` for the bake to fill. Recording both tiers (the matrix), the
          // dense list already registers them: these rows take the captured entities' state.
          looks = if (sizedAtCapture) entityLooks(rows) else null,
          // Each row's share of a tall widget: past 64 dp a row draws a size up, so the readings
          // grow with the widget instead of spreading thin.
          bigRows =
            captureSize?.let {
              (it.heightDp - minHeightDp + rowCount * fit.rowMinHeightDp) /
                rowCount.coerceAtLeast(1) >= BIG_ROW_SHARE_DP
            } == true,
        )
      } else if (captureSize != null && captureSize.heightDp >= NARROW_SPREAD_MIN_HEIGHT_DP) {
        // A tall widget too narrow for the expanded rows (a `2×3`): the compact rows, spread over
        // the height, rather than the dense list pinned to the top over an empty third.
        val rows = rows(card, snapshot)
        RemoteHaEntitiesFitted(
          HaEntitiesData(title = title, rows = rows),
          HaEntitiesFit.Compact,
          RemoteModifier.fillMaxSize(),
          largeText = true,
          looks = entityLooks(rows),
        )
      } else {
        FullList(
          card,
          snapshot,
          RemoteModifier.fillMaxWidth(),
          // A short launcher slot shows whole rows, then reveals more on resize. Keep the
          // dashboard/unsized adaptive document unchanged.
          maxRows =
            captureSize
              ?.takeIf { it.heightDp < 120 }
              ?.let { ((it.heightDp - 20) / 28).coerceAtLeast(1) } ?: Int.MAX_VALUE,
          forceTitle = captureSize == null || captureSize.heightDp >= 120,
          dense = true,
        )
      }
    }
  }

  @Composable
  internal fun FullList(
    card: CardConfig,
    snapshot: HaSnapshot,
    modifier: RemoteModifier,
    maxRows: Int,
    forceTitle: Boolean = true,
    dense: Boolean = false,
  ) {
    val title = if (forceTitle) card.raw["title"]?.primitiveOrNull?.content else null
    val rows = rows(card, snapshot).take(maxRows)
    val editedHere = if (LocalHostPicksOptions.current) setOf("input_text") else INPUT_DOMAINS
    if (
      LocalCardSizeMode.current == CardSizeMode.Wrap &&
        !LocalHostEditsInputs.current &&
        rows.any { it.entityId?.substringBefore('.') in editedHere }
    ) {
      RemoteHaInputForm(title, false, modifier) {
        rows.forEach { row ->
          val id = row.entityId
          val entity = snapshot.states[id]
          val domain = id?.substringBefore('.')
          val options =
            (entity?.attributes?.get("options") as? kotlinx.serialization.json.JsonArray)
              ?.mapNotNull { it.primitiveOrNull?.content }
              .orEmpty()
          if (
            id != null &&
              entity != null &&
              domain in editedHere &&
              entity.state !in setOf("unavailable", "unknown") &&
              (domain == "input_text" || options.isNotEmpty())
          ) {
            val action =
              HaAction.CallService(
                domain = domain!!,
                service = if (domain == "input_text") "set_value" else "select_option",
                entityId = id,
                serviceData =
                  kotlinx.serialization.json.buildJsonObject {
                    put(
                      if (domain == "input_text") "value" else "option",
                      kotlinx.serialization.json.JsonPrimitive("{{input.$id}}"),
                    )
                  },
              )
            RemoteHaInput(
              id,
              row.name,
              entity.state,
              if (domain == "input_text") emptyList() else options,
              submit = ee.schimke.ha.model.MESSAGE_SUBMIT + ":" + encodeHaAction(action),
            )
          } else RemoteHaEntityRow(row)
        }
      }
    } else
      RemoteHaEntities(
        HaEntitiesData(title = title, rows = rows),
        modifier = modifier,
        dense = dense,
      )
  }

  /** Every configured entity as a row. */
  @Composable
  private fun rows(card: CardConfig, snapshot: HaSnapshot): List<HaEntityRowData> =
    entityRows(card).map { (eid, row, toggle) ->
      val entity = eid?.let { snapshot.states[it] }
      val name =
        row?.get("name")?.primitiveOrNull?.content
          ?: entity?.attributes?.get("friendly_name")?.primitiveOrNull?.content
          ?: eid
          ?: "—"
      val tapCfg = row?.get("tap_action")?.objectOrNull
      val tapAction = if (tapCfg != null) parseHaAction(tapCfg, eid) else defaultTapActionFor(eid)
      val icons = HaIconMap.entityIcons(row?.get("icon")?.primitiveOrNull?.content, entity)
      HaEntityRowData(
        entityId = eid,
        name = name,
        state = LiveValues.state(eid, formatState(entity, snapshot)),
        icon = icons.icon,
        accent = HaStateColor.toggleAccentFor(eid, entity).withIcons(icons),
        tapAction = tapAction,
        toggle = toggle,
      )
    }

  /** A configured row drawn as an entity row; [toggle] is whether it ends in a switch. */
  internal data class EntityRow(val entityId: String?, val row: JsonObject?, val toggle: Boolean)

  internal companion object {
    private val INPUT_DOMAINS = setOf("input_text", "input_select", "select")

    /**
     * The card's `entities:` drawn as entity rows, in order. A special row (a `type` and no
     * `entity`) is dropped. A row switches only for an entity outside [READ_ONLY_DOMAINS] and
     * without a non-toggle row `type` ([NO_TOGGLE_ROW_TYPES]).
     */
    fun entityRows(card: CardConfig): List<EntityRow> {
      val entries: List<JsonElement> = card.raw["entities"] as? JsonArray ?: emptyList()
      return entries.mapNotNull { el ->
        val (eid, row) = normalize(el)
        val type = (row?.get("type") as? JsonPrimitive)?.contentOrNull
        if (eid == null && type != null) return@mapNotNull null
        val toggle =
          eid != null &&
            eid.substringBefore('.') !in (READ_ONLY_DOMAINS + INPUT_DOMAINS) &&
            type !in NO_TOGGLE_ROW_TYPES
        EntityRow(eid, row, toggle)
      }
    }

    private fun normalize(el: JsonElement): Pair<String?, JsonObject?> =
      when (el) {
        is JsonPrimitive -> el.content to null
        is JsonObject -> (el["entity"]?.primitiveOrNull?.content) to el
        else -> null to null
      }

    /**
     * Row types that name an entity but show a value, never a switch: `attribute` shows one of its
     * attributes, `simple-entity` its state text.
     */
    private val NO_TOGGLE_ROW_TYPES = setOf("attribute", "simple-entity")

    private val TEMPLATE_CONFIG_KEYS = setOf("type", "title", "entities")

    /**
     * Domains with an on/off state that nothing can switch: HA's entities card gives them its
     * simple row (the state text, "Detected" / "Clear") rather than the toggle row.
     */
    private val READ_ONLY_DOMAINS =
      setOf("binary_sensor", "sensor", "device_tracker", "person", "update")

    /**
     * Wear height gate: between the small slot (~44dp of content, 60dp in the matrix) and the large
     * one (~96dp, 112dp in the matrix).
     */
    private const val WEAR_LARGE_MIN_HEIGHT_DP = 80

    /** Compact rows (20dp: an 18dp icon beside a 13sp line) in the small slot's ~44dp. */
    private const val WEAR_SMALL_ROWS = 2

    /** Body-size rows (~23dp) under a ~22dp title in the large slot's ~96dp. */
    private const val WEAR_LARGE_ROWS = 3

    /**
     * Narrowest launcher widget that takes the expanded rows: a `4×N` cell (~288dp) and wider; a
     * `3×N` cell keeps the dense list.
     */
    /** Three launcher columns: room for an icon, a name and a switch on each expanded row. */
    private const val LAUNCHER_EXPANDED_MIN_WIDTH_DP = 200

    /** The row share, in dp, past which an expanded row draws a size up. */
    private const val BIG_ROW_SHARE_DP = 64

    /** From this height a launcher widget too narrow for the expanded rows spreads compact ones. */
    private const val NARROW_SPREAD_MIN_HEIGHT_DP = 200
  }
}
