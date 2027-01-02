@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.ha.design.CardBindingRecipe
import ee.schimke.ha.design.CardBindingRecipes
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.objectOrNull
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.BreakpointAxis
import ee.schimke.ha.rc.CardSizeMode
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.CardWidthClass
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.HaIconIdentity
import ee.schimke.ha.rc.HaNamedColor
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.LocalFixedCanvasAxis
import ee.schimke.ha.rc.LocalWidgetCaptureSizeDp
import ee.schimke.ha.rc.RemoteMinSizeGate
import ee.schimke.ha.rc.RemoteSizeBreakpoint
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaHeroScale
import ee.schimke.ha.rc.components.HaHostColors
import ee.schimke.ha.rc.components.HaMeasureKind
import ee.schimke.ha.rc.components.HaReading
import ee.schimke.ha.rc.components.HaTileBadge
import ee.schimke.ha.rc.components.HaTileData
import ee.schimke.ha.rc.components.HaTileFeature
import ee.schimke.ha.rc.components.HaTileFeaturePosition
import ee.schimke.ha.rc.components.HaType
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.RemoteHaIconChip
import ee.schimke.ha.rc.components.RemoteHaIconHero
import ee.schimke.ha.rc.components.RemoteHaTile
import ee.schimke.ha.rc.components.RemoteHaTileCompact
import ee.schimke.ha.rc.components.RemoteHaTileCompactWithFeature
import ee.schimke.ha.rc.components.RemoteHaTileHeroWithFeatures
import ee.schimke.ha.rc.components.RemoteHaWideHero
import ee.schimke.ha.rc.components.TileCompactFeatureMinHeightDp
import ee.schimke.ha.rc.components.TileFeatureGapDp
import ee.schimke.ha.rc.components.TileFeatureHeightDp
import ee.schimke.ha.rc.components.TileTwoLineMinHeightDp
import ee.schimke.ha.rc.components.tileFeatureRows
import ee.schimke.ha.rc.components.tileNaturalHeightDp
import ee.schimke.ha.rc.components.toPaddedRemoteString
import ee.schimke.ha.rc.defaultTapActionFor
import ee.schimke.ha.rc.design.DesignedCardConverter
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.icons.withIcons
import ee.schimke.ha.rc.parseHaAction
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * `tile` card — builds [HaTileData] from config + snapshot.
 *
 * In [CardSizeMode.Wrap] the card always renders the full HA-style tile. In [CardSizeMode.Fixed]
 * (launcher / wear widgets) the converter wraps its output in a [RemoteSizeBreakpoint] icon-+-state
 * ladder (adaptive-card-layouts.md §"Icon + state row/tile"):
 *
 * * **Narrow** (`w < 96 dp`, e.g. a `1×1` launcher cell) → [RemoteHaIconChip], the tinted state
 *   icon centred over a single state line. Keeps the icon identity at the smallest size instead of
 *   dropping to a bare text chip (Principle 1).
 * * **Full** (otherwise) → the HA-reference [RemoteHaTile], wrapped in [CenteredCell] so a tall
 *   cell (`3×2`) centres the row rather than gluing it to the top over a blank half (Principles
 *   7–8).
 *
 * On a Wear slot ([LocalFixedCanvasAxis] is [BreakpointAxis.Height]) every container is wide enough
 * for the full tile, but the small one (a ~44dp content box) is shorter than the name-over-state
 * stack needs ([TileTwoLineMinHeightDp]). The ladder there gates on height instead: below it the
 * tile takes [RemoteHaTileCompact] (the name a step smaller over the body-sized state, tighter
 * padding); at or above it, the full tile.
 *
 * Beyond icon, name and state the tile follows HA's `hui-tile-card` ([TileContent]):
 * * the secondary line honours `state_content`, defaulting by domain (a climate tile reads "Heat ·
 *   22.8 °C");
 * * a climate tile carries the `hvac_action` badge (a flame while heating, a neutral clock while
 *   idle);
 * * `color:` replaces the active state colour with an HA named colour or hex; the inactive look
 *   stays neutral;
 * * `features:` draw under the tile (`target-temperature`, `climate-hvac-modes` and the other
 *   climate mode selects) on the dashboard, and in a Fixed-mode cell only when it has the room
 *   ([RemoteMinSizeGate]); compact and Wear tiers drop them first.
 *
 * Those are baked (formatted labels, the action payloads' stepped set points), so such a tile
 * re-encodes on data changes ([dataSignature]); a plain tile keeps the `<id>.state` binding.
 */
class TileCardConverter : DesignedCardConverter() {
  companion object {
    /** Domains whose plain tiles render from card designs. */
    val TEMPLATE_DOMAINS: List<String> = EntityDesign.DOMAINS

    /** Config keys a templated tile may carry; anything else renders through the converter. */
    private val TEMPLATE_CONFIG_KEYS =
      setOf("type", "entity", "name", "icon", "color", STATE_POSITION)
    private val PLAIN_CONFIG_KEYS = TEMPLATE_CONFIG_KEYS + TileContent.CONTENT

    /** Set for a plain tile whose secondary line is the `<id>.state_label` its host pushes. */
    private const val LABELLED = "labelled"
    private const val STATE_LABEL = "state_label"

    /**
     * `state_position: below`, a wall panel's own key (`wall_api.py`), not Home Assistant's: the
     * state goes under the name, where the two don't fit beside each other.
     */
    const val STATE_POSITION = "state_position"
    private const val BELOW = "below"

    const val DOMAIN = EntityDesign.DOMAIN

    /** The other structural properties of a tile key, for a card design's tile component. */
    const val DEVICE_CLASS = EntityDesign.DEVICE_CLASS
    const val ICON = EntityDesign.ICON
    const val COLOR = "color"
    const val CARD_ICON = EntityDesign.CARD_ICON
    const val UNIT = EntityDesign.UNIT

    /** The narrowest launcher cell that shows a tile's features (the full tile's own minimum). */
    private const val FeaturesMinWidthDp = 96

    /** The narrowest cell a slider still has a throw to set a value by. */
    private const val FeaturesSliderMinWidthDp = 120

    /** The narrowest cell that holds a control beside the name and state. */
    private const val FeaturesInlineMinWidthDp = 240

    /** What a hero over a tile's controls needs: a 56 dp icon beside a name and a value. */
    private const val FeaturesHeroMinHeightDp = 64

    /** The margin under a launcher tile's last control. */
    private const val FeaturesBottomDp = 8
  }

  override val cardType: String = CardTypes.TILE

  /**
   * Two [HaType.Body][ee.schimke.ha.rc.components.HaType.Body] lines (name over state, ~20dp each)
   * inside the tile's 8dp vertical padding. A host that fixes the canvas from this number (the
   * monitoring service, a launcher widget with no reported height) must fit the state line too.
   */
  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int {
    val features = features(card, snapshot)
    if (features.isEmpty()) return TileTwoLineMinHeightDp
    return tileNaturalHeightDp(tileFeatureRows(features, TileContent.featuresPosition(card)).size)
  }

  /**
   * A tile that bakes its secondary line, badge or features re-encodes when its entity changes; a
   * plain tile's state is the `<id>.state` binding.
   */
  override fun dataSignature(card: CardConfig, snapshot: HaSnapshot): String? {
    val entityId = entityIdOf(card) ?: return null
    if (!TileContent.bakes(card, entityId, snapshot.states[entityId])) return null
    // The unit system its temperatures are written in is baked too.
    return cardDataSignature(setOf(entityId), snapshot) + "|" + snapshot.temperatureUnit.orEmpty()
  }

  override fun naturalWidthClass(card: CardConfig, snapshot: HaSnapshot): CardWidthClass =
    CardWidthClass.Compact

  /** Icon plus a name and state line that still read: HA's own tile minimum is about this. */
  override fun gridMinCellWidthDp(card: CardConfig, snapshot: HaSnapshot): Int = 140

  /**
   * A plain tile (`entity` plus optional `name` / `icon`) renders from a card design, with the
   * [EntityDesign] properties of its entity. The name and the state are bindings. A sensor whose
   * reading draws a meter glyph adds its unit ([EntityDesign.UNIT]): with `device_class` it picks
   * the glyph's kind and scale (°C or °F), so the template bakes the same reading the converter
   * would. Both are attributes, never the state, so a value never changes the template.
   *
   * A plain tile ([PlainCards]) has a design with its `state_content` too: the line is written here
   * and pushed ([designBindings]), and a climate tile's badge is part of the shape.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? =
    EntityDesign.single(card, snapshot, configKeys(card), EntityDesign.TILE_DOMAINS) {
      // A configured colour is baked as the active accent, so it is part of the shape.
      string(
        COLOR,
        (card.raw["color"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf {
          it.isNotEmpty() && ';' !in it
        },
      )
      val entityId = entityIdOf(card)
      val entity = entityId?.let { snapshot.states[it] }
      if (entityId != null && entity != null && measureKind(entityId, entity) != null) {
        string(EntityDesign.UNIT, entity.unit())
      }
      if (label(card, snapshot) != null) enum(LABELLED, 1)
      if (isStateBelow(card)) string(STATE_POSITION, BELOW)
      if (PlainCards.isPlain(card) && TileContent.badge(entity) != null) {
        string(
          EntityDesign.HVAC_ACTION,
          entity?.attributes?.get(EntityDesign.HVAC_ACTION)?.primitiveOrNull?.contentOrNull,
        )
      }
    }

  private fun isStateBelow(card: CardConfig): Boolean =
    card.raw[STATE_POSITION]?.primitiveOrNull?.contentOrNull == BELOW

  private fun configKeys(card: CardConfig): Set<String> =
    if (PlainCards.isPlain(card)) PLAIN_CONFIG_KEYS else TEMPLATE_CONFIG_KEYS

  /** A plain tile's secondary line where its document can't work it out from the state. */
  private fun label(card: CardConfig, snapshot: HaSnapshot): String? {
    if (!PlainCards.isPlain(card)) return null
    val entityId = entityIdOf(card) ?: return null
    val content = TileContent.stateContent(card, entityId) ?: return null
    if (TileContent.isLivePositionLine(content, entityId)) return null
    return TileContent.secondaryText(content, snapshot.states[entityId], snapshot.temperatureUnit)
  }

  /**
   * A template that draws a meter glyph carries [CardBindingRecipes.TILE], so a non-numeric slot
   * state rests the glyph at 0 instead of NaN; a cover's carries [CardBindingRecipes.COVER], for
   * the position in its state line. Every other tile template stays recipe-free.
   */
  override fun designRecipe(properties: DesignProperties): CardBindingRecipe? {
    val slot = designTemplate(properties)?.snapshot?.states?.values?.firstOrNull() ?: return null
    // A cover's state line reads its position ([coverStateLine]), which slot bindings don't carry.
    if (properties[DOMAIN] == "cover") return CardBindingRecipes.COVER
    return CardBindingRecipes.TILE.takeIf { measureKind(slot.entityId, slot) != null }
  }

  /** The recipe the card's own template carries ([designRecipe]), evaluated for [snapshot]. */
  override fun designBindings(card: CardConfig, snapshot: HaSnapshot): CardSnapshotBindings? {
    val recipe =
      designProperties(card, snapshot)?.let { designRecipe(it) }?.evaluate(card, snapshot)
    val label = label(card, snapshot) ?: return recipe
    val slot = CardDesignSlots.slotId(CardDesignSlots.domainOf(entityIdOf(card).orEmpty()), 0)
    val own =
      CardSnapshotBindings(
        mapOf("$slot.$STATE_LABEL" to label),
        emptyMap(),
        emptyMap(),
        emptyMap(),
      )
    return if (recipe == null) own else recipe + own
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? =
    EntityDesign.singleTemplate(cardType, properties) {
      properties[COLOR]?.let { put("color", it) }
      properties[STATE_POSITION]?.let { put(STATE_POSITION, it) }
      // Any content that isn't the plain state: the line itself is pushed.
      if (properties[LABELLED] == "1") put(TileContent.CONTENT, "last_changed")
    }

  /**
   * A launcher cell for a tile with features. A captured widget knows its size and takes the form
   * that fits it ([LauncherFeatures]). Otherwise one 2-D gate (alpha010 plays a single gate, #224):
   * a cell with room for every feature row shows the full tile with its features; anything smaller
   * shows the compact tile — icon, name and state, no features. The compact branch is the
   * state-layout sibling, so it resolves its colours at encode time and draws no clipped chip (see
   * [RemoteHaTileCompact]).
   */
  @Composable
  internal fun FeaturesGate(data: HaTileData, modifier: RemoteModifier, chipKeepsName: Boolean) {
    // Features do not make a one-cell widget wide enough for the name/state row.
    // This capture contains only the chip, so its on/off binding cannot collide with a sibling.
    if (LocalWidgetCaptureSizeDp.current?.widthDp?.let { it < 96 } == true) {
      RemoteHaIconChip(data, modifier.fillMaxSize(), bindState = true, showName = chipKeepsName)
      return
    }
    LocalWidgetCaptureSizeDp.current?.let { cell ->
      LauncherFeatures(data, cell.widthDp, cell.heightDp, modifier)
      return
    }
    val rows = tileFeatureRows(data.features, data.featuresPosition).size
    RemoteMinSizeGate(
      minWidthDp = FeaturesMinWidthDp,
      minHeightDp = tileNaturalHeightDp(rows),
      modifier = modifier.fillMaxSize(),
    ) { roomy ->
      if (roomy) CenteredCell { RemoteHaTile(data, RemoteModifier.fillMaxWidth()) }
      else CenteredCell { RemoteHaTileCompact(data, RemoteModifier.fillMaxWidth()) }
    }
  }

  /**
   * A captured launcher widget's tile with features. The state leads and the controls follow it
   * down to one row (docs/architecture/card-information-hierarchy.md):
   * - two rows and up: a hero over as many feature rows as leave it room;
   * - one wide row: the first control beside the name and state;
   * - one narrow row: the first control under them, where the row is tall enough;
   * - otherwise the compact tile.
   */
  @Composable
  private fun LauncherFeatures(
    data: HaTileData,
    widthDp: Int,
    heightDp: Int,
    modifier: RemoteModifier,
  ) {
    val controls =
      data.features.filter { feature ->
        feature !is HaTileFeature.Slider || widthDp >= FeaturesSliderMinWidthDp
      }
    val rowDp = TileFeatureGapDp + TileFeatureHeightDp
    val rows = ((heightDp - FeaturesHeroMinHeightDp - FeaturesBottomDp) / rowDp).coerceAtLeast(0)
    val shown = data.copy(features = controls.take(rows))
    when {
      controls.isEmpty() ->
        CenteredCell { RemoteHaTileCompact(data, RemoteModifier.fillMaxWidth()) }
      shown.features.isNotEmpty() -> {
        val heroDp = heightDp - shown.features.size * rowDp - FeaturesBottomDp
        RemoteHaTileHeroWithFeatures(shown, modifier.fillMaxSize()) { hero ->
          val scale = HaHeroScale.forCell(widthDp, heroDp)
          if (scale != null && widthDp >= FeaturesInlineMinWidthDp)
            RemoteHaIconHero(data, scale, hero)
          else
            RemoteHaWideHero(
              data,
              if (widthDp >= FeaturesInlineMinWidthDp)
                HaHeroScale(iconDp = 56, name = HaType.Title, state = HaType.ValueLarge)
              else HaHeroScale(iconDp = 36, name = HaType.Label, state = HaType.ValueSmall),
              hero,
            )
        }
      }
      widthDp >= FeaturesInlineMinWidthDp ->
        CenteredCell {
          RemoteHaTile(
            data.copy(
              features = controls.take(1),
              featuresPosition = HaTileFeaturePosition.Inline,
            ),
            RemoteModifier.fillMaxWidth(),
          )
        }
      heightDp >= TileCompactFeatureMinHeightDp ->
        CenteredCell {
          RemoteHaTileCompactWithFeature(data, controls.first(), RemoteModifier.fillMaxWidth())
        }
      else -> CenteredCell { RemoteHaTileCompact(data, RemoteModifier.fillMaxWidth()) }
    }
  }

  private fun entityIdOf(card: CardConfig): String? = card.raw["entity"]?.primitiveOrNull?.content

  /** Whether the 1×1 icon chip keeps the name: the icon is generic ([HaIconIdentity]). */
  @Composable
  internal fun chipKeepsName(card: CardConfig, snapshot: HaSnapshot): Boolean =
    HaIconIdentity.chipShowsName(card, entityIdOf(card)?.let { snapshot.states[it] })

  internal fun features(card: CardConfig, snapshot: HaSnapshot) =
    TileContent.features(
      card,
      entityIdOf(card)?.let { snapshot.states[it] },
      snapshot.temperatureUnit,
    )

  @Composable
  internal fun tileData(card: CardConfig, snapshot: HaSnapshot): HaTileData {
    val entityId = entityIdOf(card)
    val entity = entityId?.let { snapshot.states[it] }
    val name =
      card.raw["name"]?.primitiveOrNull?.content
        ?: entity?.attributes?.get("friendly_name")?.primitiveOrNull?.content
        ?: entityId
        ?: "(no entity)"
    val tapCfg = card.raw["tap_action"]?.objectOrNull
    val tapAction =
      if (tapCfg != null) parseHaAction(tapCfg, entityId) else defaultTapActionFor(entityId)
    val icons = HaIconMap.entityIcons(card.raw["icon"]?.primitiveOrNull?.content, entity)

    // A baked secondary line never goes under `<id>.state`, which the host pushes `formatState`
    // to (live-card-updates.md); such a tile re-encodes instead.
    val content = TileContent.stateContent(card, entityId)
    val state =
      if (content == null) LiveValues.state(entityId, formatState(entity, snapshot))
      else if (TileContent.isLivePositionLine(content, entityId))
        coverStateLine(entityId, entity, snapshot)
      else
        LiveValues.named(
          entityId,
          STATE_LABEL,
          TileContent.secondaryText(content, entity, snapshot.temperatureUnit),
        )
    // HA: a configured colour is the active colour; inactive stays the neutral look.
    val reading = sensorReading(entityId, entity, name, state)
    val stateAccent =
      HaStateColor.toggleAccentFor(entityId, entity).let {
        if (reading?.kind == HaMeasureKind.Battery)
          it.copy(activeAccent = HaStateColor.batteryAccent(reading.value))
        else it
      }
    val accent =
      HaNamedColor.resolve(card.raw["color"]?.primitiveOrNull?.content)?.let {
        stateAccent.copy(
          activeAccent = HaHostColors.state(entityId, HaHostColors.ACTIVE, it),
          inactiveAccent = HaStateColor.inactiveAccentFor(entityId, null),
        )
      } ?: stateAccent

    return HaTileData(
      entityId = entityId,
      name = name,
      state = state,
      icon = icons.icon,
      accent = accent.withIcons(icons),
      tapAction = tapAction,
      badge = TileContent.badge(entity)?.let { HaTileBadge(it.icon, it.color, it.description) },
      features = TileContent.features(card, entity, snapshot.temperatureUnit),
      featuresPosition = TileContent.featuresPosition(card),
      reading = reading,
      stateBelow = isStateBelow(card),
    )
  }

  /**
   * [data] with HA's two tap targets, as `hui-tile-card` has them: the icon toggles the entity (or
   * runs `icon_tap_action`) and the rest of the tile opens its details. An entity that doesn't
   * toggle opens its details from either, so it stays one target, and so does a tile whose
   * `tap_action` is configured without an `icon_tap_action`.
   */
  internal fun withIconTap(card: CardConfig, data: HaTileData): HaTileData {
    val entityId = data.entityId ?: return data
    val body =
      if (card.raw["tap_action"]?.objectOrNull != null) data.tapAction
      else HaAction.MoreInfo(entityId)
    val iconConfig = card.raw["icon_tap_action"]?.objectOrNull
    val icon = if (iconConfig != null) parseHaAction(iconConfig, entityId) else data.tapAction
    return data.copy(
      tapAction = body,
      iconTapAction = if (icon == body) HaAction.None else icon,
    )
  }

  /**
   * A cover's default secondary line, HA's `state` · `current_position` ("Open · 70 %"), computed
   * in-document from `<id>.state` ([formatState]) and `<id>.current_position`
   * ([HaLiveBindings.attributeFloats], [HaLiveBindings.ABSENT] without one), so it follows the
   * cover with no re-encode and a card design's template, captured from a placeholder, plays the
   * live state. As [TileContent.secondaryText] has it, a position of 0 (or none) is left out.
   */
  private fun coverStateLine(
    entityId: String?,
    entity: EntityState?,
    snapshot: HaSnapshot,
  ): RemoteString {
    val state = LiveValues.state(entityId, formatState(entity, snapshot))
    val seed =
      entity?.let {
        HaLiveBindings.attributeFloats(it.entityId, it.attributes)[HaLiveBindings.CURRENT_POSITION]
      } ?: HaLiveBindings.ABSENT
    val position = LiveValues.namedFloat(entityId, HaLiveBindings.CURRENT_POSITION, seed)
    return state +
      position
        .isGreaterThan(0f.rf)
        .select(" · ".rs + position.toPaddedRemoteString(1) + " %".rs, "".rs)
  }

  /**
   * A measurable sensor's [HaReading], so the uber theme can draw its meter glyph in the icon's
   * slot (docs/design/everyday-cards.md §1). The text is the tile's own state binding (never a
   * second `<id>.state`) and the value `<id>.numeric_state`, which the host pushes for any numeric
   * state: path 1, no re-encode.
   *
   * Whether there is a glyph follows the entity's attributes ([measureKind]), never its state: a
   * tile captured while its sensor is unavailable — or a card design's placeholder, whose state is
   * `off` — still bakes the glyph, seeded with [meterSeed] until a numeric value is pushed.
   */
  private fun sensorReading(
    entityId: String?,
    entity: EntityState?,
    name: String,
    text: RemoteString,
  ): HaReading? {
    if (entityId == null || entity == null) return null
    val kind = measureKind(entityId, entity) ?: return null
    val unit = entity.unit()
    val range = kind.defaultRange(unit)
    return HaReading(
      entityId = entityId,
      name = name,
      text = text,
      value = LiveValues.numericState(entityId, meterSeed(entity)),
      unit = unit,
      min = range.start,
      max = range.endInclusive,
      kind = kind,
    )
  }

  /**
   * The value a metered tile's glyph is captured with: the state's number, else 0 — the same
   * fallback [CardBindingRecipes.TILE] pushes to a design template's slot, so a tile reads the same
   * from either path while its sensor is unavailable.
   */
  internal fun meterSeed(entity: EntityState): Float =
    entity.state.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f

  /**
   * The meter kind a sensor tile draws, from `device_class` and the unit; null outside `sensor`,
   * for kinds with no meaningful scale (an energy total) and for an unclassified reading.
   */
  private fun measureKind(entityId: String, entity: EntityState): HaMeasureKind? {
    if (!entityId.startsWith("sensor.")) return null
    val deviceClass = entity.attributes["device_class"]?.primitiveOrNull?.contentOrNull
    if (deviceClass == "energy") return null
    return HaMeasureKind.of(deviceClass, entity.unit()).takeIf { it != HaMeasureKind.Generic }
  }

  private fun EntityState.unit(): String? =
    attributes["unit_of_measurement"]?.primitiveOrNull?.contentOrNull
}
