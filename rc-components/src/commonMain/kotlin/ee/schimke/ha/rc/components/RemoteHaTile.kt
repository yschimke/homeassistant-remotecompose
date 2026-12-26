@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.compose.text.RemoteTextOverflow

/**
 * HA `tile` card — modern primary-info card (`home-assistant/frontend` → `hui-tile-card.ts`).
 *
 * ```
 *   ┌──────────────────────────────────┐
 *   │  [●] Name                        │
 *   │      State                       │
 *   └──────────────────────────────────┘
 * ```
 */
@Composable
@RemoteComposable
fun RemoteHaTile(data: HaTileData, modifier: RemoteModifier = RemoteModifier) {
  val theme = haTheme()
  val clickable =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  val iconTap = data.iconTapAction.toRemoteAction()
  val contentPadding = RemoteModifier.padding(horizontal = 12.rdp, vertical = 8.rdp)
  val look = entityLook(data.entityId, data.accent)
  val accent: RemoteColor = look.accent
  // Toggleable entities always get the chip (color varies with isOn);
  // read-only entities (no isOn binding) render icon plain.
  val renderChip = look.isOn != null

  RemoteBox(
    modifier =
      modifier
        .then(clickable)
        .fillMaxWidth()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .then(if (iconTap == null) contentPadding else RemoteModifier),
  ) {
    val content: @Composable () -> Unit = {
      if (data.features.isEmpty()) {
        TileInfoRow(data, look, renderChip)
      } else {
        RemoteColumn(modifier = RemoteModifier.fillMaxWidth()) {
          TileInfoRow(data, look, renderChip)
          TileFeaturesBelow(data, accent)
        }
      }
    }
    if (iconTap == null) {
      content()
    } else {
      RemoteBox(RemoteModifier.fillMaxWidth().then(contentPadding)) { content() }
      TileIconTarget(data, data.iconTapAction)
    }
  }
}

/**
 * The icon's own tap target, laid over the tile's corner rather than put on the icon: the icon is
 * 32 dp, and with the tile's margin around it the target is a full 48 dp or more. It draws nothing.
 */
@Composable
@RemoteComposable
private fun TileIconTarget(data: HaTileData, action: HaAction) {
  val layouts = haLayouts()
  val atEnd =
    data.followsStyleRow &&
      layouts.tile == HaTileComposition.Arranged &&
      layouts.tileArrangement.identityAtEnd
  val name = entityName(data.entityId, data.name)
  val label = if (action is HaAction.Toggle) "Toggle ".rs + name else name + " icon".rs
  val tap = action.toRemoteAction() ?: return
  RemoteRow(RemoteModifier.fillMaxWidth()) {
    if (atEnd) RemoteBox(RemoteModifier.weight(1f.rf))
    RemoteBox(
      RemoteModifier.size(tileIconTargetWidthDp().rdp, TileIconTargetHeightDp.rdp)
        .haClickable(tap, label = label),
    )
  }
}

/** A touch target's least height, and less than the tile's own, so it never makes a tile taller. */
private const val TileIconTargetHeightDp = 48

/** From the tile's edge past its icon: wider where a style draws a rail or a cap before it. */
@Composable
private fun tileIconTargetWidthDp(): Int =
  when (visualFamily()) {
    HaVisualFamily.Noctis,
    HaVisualFamily.Lcars -> 72
    else -> 56
  }

/** The feature beside the tile's name and state, or null when they are all under it. */
private val HaTileData.inlineFeature: HaTileFeature?
  get() = features.firstOrNull()?.takeIf { featuresPosition == HaTileFeaturePosition.Inline }

/**
 * Whether the row takes the card style's own composition. With a badge or a feature beside the name
 * every style draws the standard row, its icon at the start.
 */
private val HaTileData.followsStyleRow: Boolean
  get() = inlineFeature == null && badge == null

/**
 * The tile's icon, name and state — and, with [HaTileFeaturePosition.Inline], its first feature
 * beside them.
 */
@Composable
@RemoteComposable
private fun TileInfoRow(data: HaTileData, look: HaEntityLook, renderChip: Boolean) {
  val theme = haTheme()
  val accent: RemoteColor = look.accent
  val inline = data.inlineFeature
  if (data.followsStyleRow) {
    val layouts = haLayouts()
    val identity: @Composable () -> Unit = {
      TileIdentity(data, look, renderChip) { TileIcon(data, look, renderChip) }
    }
    if (layouts.tile == HaTileComposition.Family && FamilyTileInfo(data, look, identity)) return
    if (layouts.tile == HaTileComposition.Arranged) {
      ArrangedTileInfo(data, look, layouts.tileArrangement, identity)
      return
    }
  }
  RemoteRow(
    modifier = if (inline != null) RemoteModifier.fillMaxWidth() else RemoteModifier,
    verticalAlignment = RemoteAlignment.CenterVertically,
  ) {
    val badge = data.badge
    if (badge != null) {
      TileIconWithBadge(badge, iconSlotDp = if (renderChip) 32 else 24) {
        TileIcon(data, look, renderChip)
      }
    } else {
      TileIdentity(data, look, renderChip) { TileIcon(data, look, renderChip) }
    }
    RemoteColumn(
      modifier =
        if (inline != null) RemoteModifier.weight(1f.rf).padding(start = 10.rdp)
        else RemoteModifier.padding(start = 10.rdp),
    ) {
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = look.dim(theme.primaryText),
        fontSize = HaType.Body,
        fontWeight = RemoteFontWeight.Medium,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      // The state is what a tile is read for, so it is body-sized and in the primary ink; the
      // name keeps the emphasis through its weight. (A caption-sized grey state was the smallest,
      // lowest-contrast text on the card.)
      RemoteText(
        text = data.state,
        color = look.dim(theme.primaryText),
        fontSize = HaType.Body,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
    }
    if (inline != null) {
      RemoteBox(modifier = RemoteModifier.weight(1f.rf).padding(start = TileFeatureGapDp.rdp)) {
        TileFeature(inline, accent, TileInlineFeatureHeightDp, data.name)
      }
    }
  }
}

/**
 * The tile's state icon: in a tinted chip for an entity with on/off chrome, else plain. An on/off
 * entity swaps between its two glyphs through [look]'s `is_on` ([HaStateIcon]).
 */
@Composable
@RemoteComposable
private fun TileIcon(data: HaTileData, look: HaEntityLook, renderChip: Boolean) {
  // Decorative: the tile draws the name beside it.
  val accent = look.accent
  val layouts = haLayouts()
  if (renderChip && layouts.tileChip == HaTileChip.Paddle && look.isOn != null) {
    IkeaControlFace(accent, look.isOn.select(1f.rf, 0f.rf), RemoteModifier.size(32.rdp))
  } else if (renderChip && layouts.tileChip == HaTileChip.KeyFace) {
    ConsoleControlFace(
      look.isOn?.select(accent, ConsoleSlot.rc) ?: accent,
      RemoteModifier.size(32.rdp),
      look.isOn?.select(1f.rf, 0f.rf),
    )
  } else if (renderChip) {
    RemoteBox(
      modifier =
        RemoteModifier.size(32.rdp)
          .clip(haControlShape(18, round = true))
          .background(accent.copy(alpha = accent.alpha * 0.2f.rf)),
      contentAlignment = RemoteAlignment.Center,
    ) {
      HaStateIcon(
        icon = data.icon,
        accent = data.accent,
        look = look,
        tint = accent,
        contentDescription = null,
        modifier = RemoteModifier.size(20.rdp),
      )
    }
  } else if (layouts.serviceTileKey && data.tapAction is HaAction.CallService) {
    RemoteBox(
      modifier = RemoteModifier.size(24.rdp).then(haKeyChrome(accent)),
      contentAlignment = RemoteAlignment.Center,
    ) {
      HaStateIcon(
        icon = data.icon,
        accent = data.accent,
        look = look,
        tint = accent,
        contentDescription = null,
        modifier = RemoteModifier.size(18.rdp),
      )
    }
  } else {
    HaStateIcon(
      icon = data.icon,
      accent = data.accent,
      look = look,
      tint = accent,
      contentDescription = null,
      modifier = RemoteModifier.size(24.rdp),
    )
  }
}

/**
 * The tile for a short Fixed-mode canvas (the Wear small slot, whose content box is ~44dp): the
 * same icon, name and state, with the name a step down to [HaType.Label] and the padding tightened,
 * because the full tile's two body lines and padding need [TileTwoLineMinHeightDp]. The state keeps
 * its body size — it is what the tile is read for — and the name stays whole rather than being
 * ellipsised beside it on one line (design principle 5: compact is designed, not clipped).
 *
 * A state-layout sibling of [RemoteHaTile], so like [RemoteHaIconChip] it resolves the accent and
 * the unavailable dimming from the encode-time state rather than registering `<entity>.is_on` /
 * `is_available` again (a duplicate named `RemoteBoolean` blanks the other branch in
 * alpha010, #224); the state text stays live.
 */
@Composable
@RemoteComposable
fun RemoteHaTileCompact(data: HaTileData, modifier: RemoteModifier = RemoteModifier) {
  val theme = haTheme()
  val clickable =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  val look = entityLook(data.entityId, data.accent, live = false)
  val accent: RemoteColor = look.accent

  RemoteBox(
    modifier =
      modifier
        .then(clickable)
        .fillMaxWidth()
        .then(cardChrome(theme.cardBackground, theme.divider))
        // A Label line (~17dp) over a Body line (~20dp) inside 3dp: ~43dp of the slot's ~44.
        .padding(horizontal = 12.rdp, vertical = 3.rdp),
  ) {
    RemoteRow(verticalAlignment = RemoteAlignment.CenterVertically) {
      // A capture-selected launcher tier can bind state without colliding with hidden siblings.
      RemoteBox(
        modifier =
          RemoteModifier.size(24.rdp)
            .then(if (data.tapAction != HaAction.None) haKeyChrome(accent) else RemoteModifier),
        contentAlignment = RemoteAlignment.Center,
      ) {
        HaStateIcon(
          icon = data.icon,
          accent = data.accent,
          look = look,
          tint = accent,
          // Decorative: the name is drawn beside it.
          contentDescription = null,
          modifier = RemoteModifier.size(24.rdp),
        )
      }
      RemoteColumn(modifier = RemoteModifier.padding(start = 10.rdp)) {
        RemoteText(
          text = entityName(data.entityId, data.name),
          color = look.dim(theme.primaryText),
          fontSize = HaType.Label,
          fontWeight = RemoteFontWeight.Medium,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
        RemoteText(
          text = data.state,
          color = look.dim(theme.primaryText),
          fontSize = HaType.Body,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
      }
    }
  }
}

/**
 * The height [RemoteHaTile]'s name-over-state stack needs: two [HaType.Body] lines (~20dp each)
 * inside its 8dp vertical padding. A Fixed-mode canvas shorter than this takes
 * [RemoteHaTileCompact].
 */
const val TileTwoLineMinHeightDp: Int = 56

/**
 * Icon-only identity tier for the icon-+-state family (`tile`, `entity`, `sensor`, `statistic`).
 * Centres the tinted state icon in the cell with a single state line beneath it — the "minimum
 * viable identity" rung (P1: icon + value; P2 name dropped) that Fixed-mode converters fall to on
 * the smallest launcher cells.
 *
 * This is the compact tier the family was missing: the previous `Full → CompactStateChip` ladder
 * hid the icon first and rendered a bare text chip (`21.4 °C`) on a `1×1` cell — a direct violation
 * of Principle 1 (_identity before density_) and the "hiding the icon first" anti-pattern. The chip
 * keeps the icon at every size; the text chip is demoted to the genuine last resort (only reached
 * when even a ~40 dp icon can't fit). It [fillMaxSize]s and self-centres so the cell is never
 * half-empty (Principle 8), the way [RemoteHaArcDialWide] does — a wrapper `contentAlignment` is a
 * no-op for `fillMaxWidth` children in alpha010.
 *
 * Reuses [HaTileData] so every member of the family can feed the same tier; the icon is tinted by
 * the entity's state colour.
 *
 * Two deliberate alpha010 concessions vs the full tile's icon treatment, both because this
 * composable is a **state-layout sibling** of the full tier and a hidden branch can corrupt the
 * visible one:
 *
 * * **Static accent, no live `isOn` `select`.** The full tier already registers `<entity>.is_on`;
 *   re-registering that named `RemoteBoolean` here collides and blanks the other branch (a
 *   duplicate named `RemoteString` like `state` is fine — a duplicate `RemoteBoolean` is not). The
 *   accent, and the unavailable dimming, are resolved from the encode-time state instead.
 * * **No clipped circle backing.** A `.clip(RemoteCircleShape)` + `background` box in this branch
 *   likewise blanks the sibling full tier at playback. The tinted glyph alone carries the identity
 *   — the circle halo is the cosmetic part, and dropping it costs nothing semantically.
 *
 * [bindState] is safe when capture selected only this tier (launcher templates): it lets the bake
 * apply the real on/off tint instead of the placeholder entity's state.
 *
 * Both are cosmetic — the icon, not its tint animation or halo, is what says what kind of card this
 * is. Revisit the circle / live colour once the alpha010 state-layout bugs (#224) lift.
 *
 * [showName] keeps the name between the icon and the state, a type step below the state
 * ([HaType.Caption], ellipsised), for a generic icon (a thermometer, a bulb) that would leave two
 * such widgets alike; the icon shrinks a little to make room. Without it the icon carries the
 * identity alone, for an evocative icon or a configured `icon:` (card-information-hierarchy.md, the
 * icon exception). The state is never dropped for the name.
 *
 * [valueFirst] is for a measured reading in a cell wide enough to set it large ([ChipValueMinDp]):
 * the value at [HaType.ValueSmall] straight under a smaller icon, and the name last.
 */
@Composable
@RemoteComposable
fun RemoteHaIconChip(
  data: HaTileData,
  modifier: RemoteModifier = RemoteModifier,
  bindState: Boolean = false,
  showName: Boolean = false,
  valueFirst: Boolean = false,
) {
  val theme = haTheme()
  val clickable =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  val look = entityLook(data.entityId, data.accent, live = bindState)
  val accent: RemoteColor = look.accent

  RemoteColumn(
    modifier = modifier.then(clickable).fillMaxSize().padding(4.rdp),
    verticalArrangement = RemoteArrangement.Center,
    horizontalAlignment = RemoteAlignment.CenterHorizontally,
  ) {
    // 4 + 28 + 4 + a Caption line (~16dp) + a Label line (~17dp) + 4 is ~73dp with the name: inside
    // a 1×1 cell's 84dp. Without it the icon keeps its 32dp.
    val iconDp = if (valueFirst && showName) 24 else if (showName) 28 else 32
    // A capture-selected launcher tier can bind state without colliding with hidden siblings.
    RemoteBox(
      modifier =
        RemoteModifier.size(iconDp.rdp)
          .then(if (data.tapAction != HaAction.None) haKeyChrome(accent) else RemoteModifier),
      contentAlignment = RemoteAlignment.Center,
    ) {
      HaStateIcon(
        icon = data.icon,
        accent = data.accent,
        look = look,
        tint = accent,
        // Decorative when the name is drawn under it.
        contentDescription = if (showName) null else entityName(data.entityId, data.name),
        modifier = RemoteModifier.size(iconDp.rdp),
      )
    }
    val name: @Composable @RemoteComposable (Int) -> Unit = { topDp ->
      RemoteBox(modifier = RemoteModifier.padding(top = topDp.rdp)) {
        RemoteText(
          text = entityName(data.entityId, data.name),
          color = look.dim(theme.secondaryText),
          fontSize = HaType.Caption,
          fontWeight = RemoteFontWeight.Medium,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
      }
    }
    if (showName && !valueFirst) name(4)
    RemoteBox(
      modifier = RemoteModifier.padding(top = (if (valueFirst) 2 else if (showName) 0 else 6).rdp),
    ) {
      // The value: primary ink, a step above a caption, or as large as the cell holds.
      RemoteText(
        text = data.state,
        color = look.dim(theme.primaryText),
        fontSize = if (valueFirst) HaType.ValueSmall else HaType.Label,
        fontWeight = if (valueFirst) haValueWeight() else RemoteFontWeight.Normal,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
    }
    if (showName && valueFirst) name(0)
  }
}

/** The narrowest cell that holds a reading such as `21.4 °C` whole at [HaType.ValueSmall]. */
const val ChipValueMinDp: Int = 80

/** A tile row rearranged by [arrangement] ([HaTileComposition.Arranged]). */
@Composable
private fun ArrangedTileInfo(
  data: HaTileData,
  look: HaEntityLook,
  arrangement: HaTileArrangement,
  identity: @Composable () -> Unit,
) {
  val theme = haTheme()
  val label: @Composable () -> Unit = {
    RemoteText(
      entityName(data.entityId, data.name),
      color = look.dim(theme.primaryText),
      fontSize = HaType.Body,
      style = haTextStyle(),
      maxLines = 1,
      overflow = RemoteTextOverflow.Ellipsis,
    )
  }
  val state: @Composable () -> Unit = {
    RemoteText(
      data.state,
      color = look.dim(theme.primaryText),
      fontSize = HaType.BodyLarge,
      fontWeight = haValueWeight(),
      style = haTextStyle(),
      maxLines = 1,
      overflow = RemoteTextOverflow.Ellipsis,
    )
  }
  RemoteRow(RemoteModifier.fillMaxWidth(), verticalAlignment = RemoteAlignment.CenterVertically) {
    if (!arrangement.identityAtEnd) identity()
    RemoteColumn(RemoteModifier.weight(1f.rf).padding(horizontal = 10.rdp)) {
      if (arrangement.stateFirst) {
        state()
        label()
      } else {
        label()
        if (!arrangement.stateTrailing) state()
      }
    }
    if (arrangement.stateTrailing) state()
    if (arrangement.identityAtEnd) identity()
  }
}
