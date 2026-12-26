@file:Suppress("RestrictedApi")

package ee.schimke.ha.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import ee.schimke.composeai.rccreation.compose.capture.toRemoteImageVector
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.shapes.RemoteCircleShape
import ee.schimke.composeai.rccreation.compose.state.RemoteBoolean
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.RemoteValue
import ee.schimke.composeai.rccreation.compose.state.min as remoteMin
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rccreation.compose.text.RemoteTextStyle
import ee.schimke.composeai.rccreation.foundation.icon.RemoteBasicIcon
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.rc.RemoteHaAdaptiveMeasurement
import ee.schimke.ha.rc.cards.climateAccent
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaArcDialData
import ee.schimke.ha.rc.components.HaArcDialLive
import ee.schimke.ha.rc.components.HaButtonData
import ee.schimke.ha.rc.components.HaEntitiesData
import ee.schimke.ha.rc.components.HaEntityRowData
import ee.schimke.ha.rc.components.HaGaugeData
import ee.schimke.ha.rc.components.HaGlanceCellData
import ee.schimke.ha.rc.components.HaGlanceData
import ee.schimke.ha.rc.components.HaHeadingData
import ee.schimke.ha.rc.components.HaHeadingStyle
import ee.schimke.ha.rc.components.HaMeasureKind
import ee.schimke.ha.rc.components.HaPresentation
import ee.schimke.ha.rc.components.HaReading
import ee.schimke.ha.rc.components.HaStatusColors
import ee.schimke.ha.rc.components.HaTileData
import ee.schimke.ha.rc.components.HaToggleAccent
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.LocalTemplateBindings
import ee.schimke.ha.rc.components.ProvideCardChrome
import ee.schimke.ha.rc.components.ProvideHaUberTheme
import ee.schimke.ha.rc.components.RemoteHaArcDial
import ee.schimke.ha.rc.components.RemoteHaArcMeter
import ee.schimke.ha.rc.components.RemoteHaBarMeter
import ee.schimke.ha.rc.components.RemoteHaButton
import ee.schimke.ha.rc.components.RemoteHaEntities
import ee.schimke.ha.rc.components.RemoteHaEntityRow
import ee.schimke.ha.rc.components.RemoteHaGauge
import ee.schimke.ha.rc.components.RemoteHaGlance
import ee.schimke.ha.rc.components.RemoteHaHeading
import ee.schimke.ha.rc.components.RemoteHaMeasurement
import ee.schimke.ha.rc.components.RemoteHaMetric
import ee.schimke.ha.rc.components.RemoteHaTile
import ee.schimke.ha.rc.components.RemoteHaToggleButton
import ee.schimke.ha.rc.components.RemoteHaToggleSwitch
import ee.schimke.ha.rc.components.TemplateBindings
import ee.schimke.ha.rc.components.cardChrome
import ee.schimke.ha.rc.components.currentRemoteHaTheme
import ee.schimke.ha.rc.components.fraction
import ee.schimke.ha.rc.components.toDecimalRemoteString
import ee.schimke.ha.rc.formatValueWithUnit

// ---------------------------------------------------------------------------------------------
// The `ha-cards` palette's Home Assistant components.
//
// Each one is a `@RemoteComposable` over a Tier-1 `RemoteHa*` component from `:rc-components`,
// reshaped so that every argument is a value a UI-builder design can hold and the record-driven
// Remote Compose emitter can write: `String`, `Int` / `Float`, `Boolean`, and `RemoteColor` (a
// design's `#AARRGGBB` literal, written `Color(0x…).rc`). The `RemoteHa*` data classes carry
// `ImageVector`s, `RemoteString`s and `HaAction`s, none of which a design can spell, so the
// wrappers build them:
//
// - **Icons** are named by key ([HaCardIcons]).
// - **Live values.** A non-blank `entityId` turns the wrapper's initial values into the same named
//   bindings the dashboard converters emit (`<entityId>.state`, `<entityId>.is_on`, …), so a design
//   exported from here keeps up with Home Assistant the way a converted card does. Blank, the
//   values are constants: a static mock.
// - **Taps.** A toggleable entity toggles; any other entity opens its more-info dialog. No entity,
//   no action.
//
// The same reshaping the typed catalog's `Catalog*` wrappers do one tier up
// (ui-builder-catalog/…/HomeAssistantCatalog.kt), here at the Remote tier, so a design's export is
// Remote Compose source that drops into a Wear widget, a launcher widget or a dashboard card.
// ---------------------------------------------------------------------------------------------

/** The accents a design starts from: HA's light-on amber and its inactive grey. */
object HaCardColors {
  val Active: RemoteColor = Color(0xFFFFC107).rc
  val Inactive: RemoteColor = Color(0xFF8F8F8F).rc
}

private fun String.entityOrNull(): String? = trim().takeIf { it.isNotEmpty() }

private fun accent(
  toggleable: Boolean,
  isOn: Boolean,
  activeColor: RemoteColor,
  inactiveColor: RemoteColor,
) =
  HaToggleAccent(
    activeAccent = activeColor,
    inactiveAccent = inactiveColor,
    initiallyOn = isOn,
    toggleable = toggleable,
  )

private fun tapAction(entityId: String?, toggleable: Boolean): HaAction =
  when {
    entityId == null -> HaAction.None
    toggleable -> HaAction.Toggle(entityId)
    else -> HaAction.MoreInfo(entityId)
  }

/** `12.0` reads `12`, `21.5` stays `21.5`: how HA shows a gauge's reading. */
private fun Float.reading(): String =
  if (this == toInt().toFloat()) toInt().toString() else toString()

/**
 * The surface a dashboard card sits on: the HA theme's card background and divider, rounded, with
 * the 12dp inset the `RemoteHa*` cards use. The `ha-cards/dashboard-card` root exports as this.
 *
 * The `RemoteHa*` cards inside it draw no chrome of their own, as in HA's stack-in-card: a tile in
 * a dashboard card is one card, not a card in a card.
 */
@Composable
@RemoteComposable
fun HaCardSurface(
  modifier: RemoteModifier = RemoteModifier,
  content: @Composable @RemoteComposable () -> Unit,
) {
  val theme = currentRemoteHaTheme()
  RemoteBox(
    modifier =
      modifier.fillMaxWidth().then(cardChrome(theme.cardBackground, theme.divider)).padding(12.rdp),
  ) {
    ProvideCardChrome(enabled = false, content = content)
  }
}

/**
 * A dashboard section: cards stacked under a heading, as HA's sections view lays them out. Unlike
 * [HaCardSurface] it draws no surface and leaves the cards' chrome on, so each card in it, on its
 * own [HaCardSurface], stays a card of its own. The `ha-cards/dashboard-section` root exports as
 * this.
 */
@Composable
@RemoteComposable
fun HaDashboardSection(
  modifier: RemoteModifier = RemoteModifier,
  content: @Composable @RemoteComposable () -> Unit,
) {
  RemoteBox(modifier = modifier.fillMaxWidth()) { content() }
}

/** HA `tile` card: an icon (in a chip when toggleable) beside the entity's name and state. */
@Composable
@RemoteComposable
fun HaCardTile(
  name: String,
  state: String,
  modifier: RemoteModifier = RemoteModifier,
  entityId: String = "",
  icon: String = "light",
  toggleable: Boolean = false,
  isOn: Boolean = false,
  activeColor: RemoteColor = HaCardColors.Active,
  inactiveColor: RemoteColor = HaCardColors.Inactive,
) {
  val entity = entityId.entityOrNull()
  RemoteHaTile(
    HaTileData(
      entityId = entity,
      name = name,
      state = LiveValues.state(entity, state),
      icon = HaCardIcons.vector(icon),
      accent = accent(toggleable, isOn, activeColor, inactiveColor),
      tapAction = tapAction(entity, toggleable),
    ),
    modifier,
  )
}

/** One row of an HA `entities` card, or the whole `entity` card: icon, name and state. */
@Composable
@RemoteComposable
fun HaCardEntityRow(
  name: String,
  state: String,
  modifier: RemoteModifier = RemoteModifier,
  entityId: String = "",
  icon: String = "light",
  toggleable: Boolean = false,
  isOn: Boolean = false,
  activeColor: RemoteColor = HaCardColors.Active,
  inactiveColor: RemoteColor = HaCardColors.Inactive,
) {
  val entity = entityId.entityOrNull()
  RemoteHaEntityRow(
    HaEntityRowData(
      entityId = entity,
      name = name,
      state = LiveValues.state(entity, state),
      icon = HaCardIcons.vector(icon),
      accent = accent(toggleable, isOn, activeColor, inactiveColor),
      tapAction = tapAction(entity, toggleable),
    ),
    modifier,
  )
}

/**
 * HA `entities` card, simple form: an optional title over up to three rows. A row with a blank name
 * is left out, as is a blank title. For more rows, or rows bound to entities, stack
 * `ha-cards/entity-row`s in a card surface.
 */
@Composable
@RemoteComposable
fun HaCardEntities(
  title: String,
  modifier: RemoteModifier = RemoteModifier,
  row1Name: String = "",
  row1State: String = "",
  row1Icon: String = "light",
  row2Name: String = "",
  row2State: String = "",
  row2Icon: String = "light",
  row3Name: String = "",
  row3State: String = "",
  row3Icon: String = "light",
) {
  val rows =
    listOf(
        Triple(row1Name, row1State, row1Icon),
        Triple(row2Name, row2State, row2Icon),
        Triple(row3Name, row3State, row3Icon),
      )
      .filter { it.first.isNotBlank() }
      .map { (name, state, icon) ->
        HaEntityRowData(
          entityId = null,
          name = name,
          state = state.rs,
          icon = HaCardIcons.vector(icon),
          accent = accent(false, false, HaCardColors.Active, HaCardColors.Inactive),
        )
      }
  RemoteHaEntities(HaEntitiesData(title = title.ifBlank { null }, rows = rows), modifier)
}

/** HA `gauge` card: a half-circle dial for a reading between [min] and [max]. */
@Composable
@RemoteComposable
fun HaCardGauge(
  name: String,
  value: Float,
  modifier: RemoteModifier = RemoteModifier,
  min: Float = 0f,
  max: Float = 100f,
  unit: String = "",
  entityId: String = "",
) {
  val entity = entityId.entityOrNull()
  RemoteHaGauge(
    HaGaugeData(
      entityId = entity,
      name = name,
      valueText = LiveValues.state(entity, value.reading()),
      unit = unit.ifBlank { null },
      value = LiveValues.numericState(entity, value),
      min = min.toDouble(),
      max = max.toDouble(),
      tapAction = tapAction(entity, toggleable = false),
    ),
    modifier,
  )
}

/**
 * HA `thermostat` card: a climate entity as a 270° dial, the room temperature [current] on the arc
 * and the set point [target] marked on it, between [min] and [max]. [mode] is the HVAC mode
 * (`heat`, `cool`, `heat_cool`, `auto`, `dry`, `fan_only`, `off`): it names the chip and picks the
 * accent. A negative [target] draws no set point. Under the `console` uber theme the dial is a
 * knurled knob in a ring of lamps.
 *
 * Live through host-pushed bindings (live-card-updates.md, path 1): with [entityId] set, the
 * temperatures bind `<entityId>.current_temperature` and `<entityId>.target_temperature`, the fill
 * and marker fractions and both labels are computed from them in-document, and the chip binds
 * `<entityId>.state`. A temperature the entity stops reporting (a thermostat switched off drops its
 * set point) shows as a dash, with no marker. The accent stays the designed [mode]'s. A tap opens
 * more-info; there are no steppers on the dial (a design steps the set point with buttons that send
 * `temperature_up` / `temperature_down`, `HaCardButton`'s `action`).
 */
@Composable
@RemoteComposable
fun HaCardThermostat(
  name: String,
  current: Float,
  modifier: RemoteModifier = RemoteModifier,
  target: Float = -1f,
  min: Float = 7f,
  max: Float = 35f,
  unit: String = "°C",
  mode: String = "heat",
  entityId: String = "",
) = BoundThermostat(name, current, modifier, target, min, max, unit, mode, entityId)

/**
 * [HaCardThermostat] with its [unit] and range ([min], [max]) bound to named values a host pushes
 * when [unitBinding], [minBinding] or [maxBinding] names one (a design's `state` property,
 * `climate.s0.unit`): a thermostat in °F reads its own unit, on its own range. Each seeds from its
 * literal.
 */
@Composable
@RemoteComposable
internal fun BoundThermostat(
  name: String,
  current: Float,
  modifier: RemoteModifier = RemoteModifier,
  target: Float = -1f,
  min: Float = 7f,
  max: Float = 35f,
  unit: String = "°C",
  mode: String = "heat",
  entityId: String = "",
  unitBinding: String? = null,
  minBinding: String? = null,
  maxBinding: String? = null,
) {
  val entity = entityId.entityOrNull()
  val hasTarget = target >= 0f
  val span = (max - min).coerceAtLeast(0.0001f)
  val unitLive = boundString(unitBinding, unit)
  val minLive = boundFloat(minBinding, min)
  // The span, never below 0.0001: -min(-(max − min), -0.0001).
  val spanLive = -remoteMin(-(boundFloat(maxBinding, max) - minLive), (-0.0001f).rf)
  val currentLive = LiveValues.namedFloat(entity, HaLiveBindings.CURRENT_TEMPERATURE, current)
  val targetLive =
    if (hasTarget) LiveValues.namedFloat(entity, HaLiveBindings.TARGET_TEMPERATURE, target)
    else null
  val modeLabel = mode.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
  // A host pushes HaLiveBindings.ABSENT for a temperature the entity doesn't report: show a dash
  // and hide the marker rather than a stale value.
  val currentPresent = currentLive.isGreaterThan(PresentAbove.rf)
  val targetPresent = targetLive?.isGreaterThan(PresentAbove.rf)
  RemoteHaArcDial(
    HaArcDialData(
      entityId = entity,
      name = name,
      valueFraction = ((current - min) / span).coerceIn(0f, 1f),
      targetFraction = if (hasTarget) ((target - min) / span).coerceIn(0f, 1f) else null,
      centerLabel = "${current.reading()}$unit",
      centerLabelAttribute = "current_temperature_label",
      supportingLabel = if (hasTarget) "Set to ${target.reading()}$unit" else null,
      supportingLabelAttribute = null,
      modeChip = null,
      accent = climateAccent(mode),
      showSteppers = false,
      centerIcon = null,
      tapAction = tapAction(entity, toggleable = false),
      live =
        HaArcDialLive(
          valueFraction =
            currentPresent.select(unitFraction(currentLive, minLive, spanLive), 0f.rf),
          targetFraction = targetLive?.let { unitFraction(it, minLive, spanLive) },
          centerLabel =
            currentPresent.select(currentLive.toDecimalRemoteString(1) + unitLive, "—".rs),
          supportingLabel =
            targetLive?.let {
              targetPresent!!.select("Set to ".rs + it.toDecimalRemoteString(1) + unitLive, "".rs)
            },
          modeLabel = LiveValues.state(entity, modeLabel),
          targetVisible = targetPresent,
        ),
    ),
    modifier,
  )
}

/** A pushed temperature above this is real; [HaLiveBindings.ABSENT] is far below it. */
private const val PresentAbove = -1000f

/** ([value] − [min]) ÷ [span], clamped to 0..1, in-document. */
private fun unitFraction(value: RemoteFloat, min: RemoteFloat, span: RemoteFloat): RemoteFloat {
  val f = (value - min) / span
  return -remoteMin(-remoteMin(f, 1f.rf), 0f.rf)
}

/**
 * The text a design binds by name ([binding], a `state` property's variable), seeded with
 * [initial]; [initial] as a literal without one.
 */
internal fun boundString(binding: String?, initial: String): RemoteString =
  binding?.let { RemoteString.createNamedRemoteString(it, initial, RemoteValue.Domain.User) }
    ?: initial.rs

/** [boundString] for a number. */
internal fun boundFloat(binding: String?, initial: Float): RemoteFloat =
  binding?.let { RemoteFloat.createNamedRemoteFloat(it, initial, RemoteValue.Domain.User) }
    ?: initial.rf

/**
 * HA `glance` card: an optional title over up to three icon cells. Blank-named cells are left out.
 */
@Composable
@RemoteComposable
fun HaCardGlance(
  title: String,
  modifier: RemoteModifier = RemoteModifier,
  cell1Name: String = "",
  cell1State: String = "",
  cell1Icon: String = "light",
  cell2Name: String = "",
  cell2State: String = "",
  cell2Icon: String = "light",
  cell3Name: String = "",
  cell3State: String = "",
  cell3Icon: String = "light",
) {
  val cells =
    listOf(
        Triple(cell1Name, cell1State, cell1Icon),
        Triple(cell2Name, cell2State, cell2Icon),
        Triple(cell3Name, cell3State, cell3Icon),
      )
      .filter { it.first.isNotBlank() }
      .map { (name, state, icon) ->
        HaGlanceCellData(
          entityId = null,
          name = name,
          state = state.rs,
          icon = HaCardIcons.vector(icon),
          accent = accent(false, false, HaCardColors.Active, HaCardColors.Inactive),
        )
      }
  RemoteHaGlance(HaGlanceData(title = title.ifBlank { null }, cells = cells), modifier)
}

/** HA `heading` card: a section title, or a smaller subtitle. */
@Composable
@RemoteComposable
fun HaCardHeading(
  title: String,
  modifier: RemoteModifier = RemoteModifier,
  subtitle: Boolean = false,
) {
  RemoteHaHeading(
    HaHeadingData(
      title = title,
      style = if (subtitle) HaHeadingStyle.Subtitle else HaHeadingStyle.Title,
    ),
    modifier,
  )
}

/**
 * HA `button` card: a large icon with the name under it. Toggleable, the accent follows the
 * entity's live on/off state and a tap toggles it.
 *
 * With an [action] and an entity, a tap sends that named action on the entity instead
 * (`close_cover`; `CardEntityActions` lists them by domain): a garage door's Open, Stop and Close
 * buttons, each doing what it says rather than the card's toggle.
 */
@Composable
@RemoteComposable
fun HaCardButton(
  name: String,
  modifier: RemoteModifier = RemoteModifier,
  entityId: String = "",
  icon: String = "light",
  showName: Boolean = true,
  toggleable: Boolean = false,
  isOn: Boolean = false,
  activeColor: RemoteColor = HaCardColors.Active,
  inactiveColor: RemoteColor = HaCardColors.Inactive,
  action: String = "",
) {
  val entity = entityId.entityOrNull()
  val data =
    HaButtonData(
      entityId = entity,
      name = name,
      icon = HaCardIcons.vector(icon),
      accent = accent(toggleable, isOn, activeColor, inactiveColor),
      showName = showName,
      tapAction = tapAction(entity, toggleable),
      entityAction = action.trim().ifEmpty { null },
    )
  if (toggleable) RemoteHaToggleButton(data, modifier) else RemoteHaButton(data, modifier)
}

/**
 * The HA toggle switch an entities row ends in. Bound to an entity, it follows `<entityId>.is_on`
 * and a tap toggles the entity; unbound, it is fixed at [isOn].
 */
@Composable
@RemoteComposable
fun HaCardToggle(
  isOn: Boolean,
  modifier: RemoteModifier = RemoteModifier,
  entityId: String = "",
  activeColor: RemoteColor = HaCardColors.Active,
  inactiveColor: RemoteColor = HaCardColors.Inactive,
) {
  val entity = entityId.entityOrNull()
  RemoteHaToggleSwitch(
    isOn = LiveValues.isOn(entity, isOn) ?: RemoteBoolean(isOn),
    activeAccent = activeColor,
    inactiveAccent = inactiveColor,
    modifier = modifier,
    tapAction = tapAction(entity, toggleable = true),
  )
}

/** An HA entity icon by key ([HaCardIcons]), tinted. */
@Composable
@RemoteComposable
fun HaCardIcon(
  icon: String,
  modifier: RemoteModifier = RemoteModifier,
  color: RemoteColor = HaCardColors.Active,
  sizeDp: Int = 24,
) {
  RemoteBasicIcon(
    imageVector = HaCardIcons.vector(icon).toRemoteImageVector(),
    contentDescription = icon.rs,
    modifier = modifier.size(sizeDp.rdp),
    tint = color,
  )
}

/** A sensor value with a compact label and unit, bound to an entity when supplied. */
@Composable
@RemoteComposable
fun HaCardMetric(
  label: String,
  value: String,
  modifier: RemoteModifier = RemoteModifier,
  unit: String = "",
  entityId: String = "",
  valueColor: RemoteColor? = null,
) {
  RemoteHaMetric(label, value, unit, entityId.entityOrNull(), valueColor, modifier)
}

/** A compact live status label for a row, card header or widget summary. */
@Composable
@RemoteComposable
fun HaCardStatusChip(
  status: String,
  modifier: RemoteModifier = RemoteModifier,
  entityId: String = "",
  isOn: Boolean = false,
  activeColor: RemoteColor = HaCardColors.Active,
  inactiveColor: RemoteColor = HaCardColors.Inactive,
) {
  val entity = entityId.entityOrNull()
  val color =
    (LiveValues.isOn(entity, isOn) ?: RemoteBoolean(isOn)).select(activeColor, inactiveColor)
  RemoteRow(
    modifier = modifier.padding(horizontal = 8.rdp, vertical = 4.rdp),
    verticalAlignment = RemoteAlignment.CenterVertically,
  ) {
    RemoteBox(modifier = RemoteModifier.size(8.rdp).clip(RemoteCircleShape).background(color))
    RemoteText(
      text = LiveValues.state(entity, status),
      modifier = RemoteModifier.padding(start = 6.rdp),
      color = color,
      fontSize = 12.rsp,
      style = RemoteTextStyle.Default,
    )
  }
}

// ── Measurements: the reading → meter → typed-measurement hierarchy ────────────────────────────
//
// card-component-system.md's three layers, one builder entry per rung:
//
// - `ha-cards/arc-meter`, `ha-cards/bar-meter` — Layer 2 visual meters: a value on a scale, no
//   text, for composing a card of your own.
// - `ha-cards/thermometer`, `ha-cards/battery` — Layer 3 typed measurements.
// - `ha-cards/measurement` — Layer 3 picked by kind (`auto` reads the unit), the one to reach for
//   when a design shows "some sensor".
//
// Every measurement takes a `presentation`: one of the ladder's rungs (`glyph`, `chip`, `compact`,
// `standard`, `expanded`) or `adaptive`, which picks compact or expanded from the cell the widget
// is played in and lets the visual grow with it.

/**
 * The design spelling of "use the kind's typical scale": `min` equal to `max` (both 0 by default).
 */
private fun rangeOrNull(min: Float, max: Float): Pair<Double?, Double?> =
  if (min == max) null to null else min.toDouble() to max.toDouble()

private fun reading(
  name: String,
  value: Float,
  unit: String,
  entityId: String,
  kind: HaMeasureKind,
  min: Float,
  max: Float,
  attribute: String = "",
): HaReading {
  val (lower, upper) = rangeOrNull(min, max)
  val u = unit.ifBlank { null }
  val entity = entityId.entityOrNull()
  val bound = attribute.trim()
  if (entity != null && bound.isNotEmpty()) {
    // A domain whose state isn't its number (a cover's `open`, a climate's `heat`) publishes the
    // number as its own float binding (HaLiveBindings.attributeFloats): read that, and format the
    // text in-document from it, so both follow the same value.
    val range = kind.defaultRange(u)
    val scaleStart = lower ?: range.start
    val live = LiveValues.namedFloat(entity, bound, value)
    // A host pushes HaLiveBindings.ABSENT for an attribute the entity stops reporting (a thermostat
    // switched off drops its set point): a dash and an empty meter, as HaCardThermostat shows,
    // never the sentinel. One fraction digit at most, whatever the seed: 21.5 reads 21.5, 21 reads
    // 21.
    val present = live.isGreaterThan(PresentAbove.rf)
    return HaReading(
      entityId = entity,
      name = name,
      text = present.select(live.toDecimalRemoteString(1) + (u?.let { " $it" } ?: "").rs, "—".rs),
      value = present.select(live, scaleStart.toFloat().rf),
      unit = u,
      min = scaleStart,
      max = upper ?: range.endInclusive,
      kind = kind,
    )
  }
  return HaReading.live(
    entityId = entityId.entityOrNull(),
    name = name,
    // The host's canonical formatter, so an entity-bound seed reads exactly what the first live
    // `<id>.state` push will (21.555 → 21.56 °C), and a static one reads like Home Assistant.
    formatted = formatValueWithUnit(value.toString(), u),
    numeric = value,
    unit = u,
    kind = kind,
    min = lower,
    max = upper,
  )
}

@Composable
private fun Measurement(reading: HaReading, presentation: String, modifier: RemoteModifier) {
  val tap = tapAction(reading.entityId, toggleable = false)
  if (presentation.trim().equals(ADAPTIVE, ignoreCase = true)) {
    RemoteHaAdaptiveMeasurement(reading, modifier, tap)
  } else {
    RemoteHaMeasurement(reading, HaPresentation.parse(presentation), modifier, tap)
  }
}

/** The `presentation` value that picks a rung from the cell's live size. */
const val ADAPTIVE = "adaptive"

/** Every `presentation` a design may write: the ladder's rungs, lower-case, then [ADAPTIVE]. */
val HaCardPresentations: List<String> =
  HaPresentation.entries.map { it.name.lowercase() } + ADAPTIVE

/** Every `kind` a design may write: `auto` (classify by unit) then each [HaMeasureKind]. */
val HaCardMeasureKinds: List<String> =
  listOf("auto") + HaMeasureKind.entries.map { it.name.lowercase() }

/**
 * A sensor reading drawn the way its kind deserves: a temperature as a thermometer, a battery as a
 * battery, a percentage as a bar, anything else on an arc. `kind = "auto"` classifies by [unit].
 */
@Composable
@RemoteComposable
fun HaCardMeasurement(
  name: String,
  value: Float,
  modifier: RemoteModifier = RemoteModifier,
  unit: String = "",
  entityId: String = "",
  kind: String = "auto",
  presentation: String = HaCardPresentationDefault,
  min: Float = 0f,
  max: Float = 0f,
  attribute: String = "",
) {
  val measureKind =
    if (kind.trim().equals("auto", ignoreCase = true)) HaMeasureKind.of(null, unit.ifBlank { null })
    else HaMeasureKind.parse(kind)
  Measurement(
    reading(name, value, unit, entityId, measureKind, min, max, attribute),
    presentation,
    modifier,
  )
}

/** A temperature as a thermometer, filled blue → green → red along HA's comfort ramp. */
@Composable
@RemoteComposable
fun HaCardThermometer(
  name: String,
  value: Float,
  modifier: RemoteModifier = RemoteModifier,
  unit: String = "°C",
  entityId: String = "",
  presentation: String = HaCardPresentationDefault,
  min: Float = 0f,
  max: Float = 0f,
  attribute: String = "",
) {
  Measurement(
    reading(name, value, unit, entityId, HaMeasureKind.Temperature, min, max, attribute),
    presentation,
    modifier,
  )
}

/** A battery level as a battery, green above 30 %, amber below, red below 15 %. */
@Composable
@RemoteComposable
fun HaCardBattery(
  name: String,
  value: Float,
  modifier: RemoteModifier = RemoteModifier,
  entityId: String = "",
  presentation: String = HaCardPresentationDefault,
) {
  Measurement(
    reading(name, value, "%", entityId, HaMeasureKind.Battery, 0f, 0f),
    presentation,
    modifier,
  )
}

/** The `presentation` a measurement starts at in a design. */
const val HaCardPresentationDefault = "standard"

/**
 * A bare half-circle meter: [value] on [min]..[max], no text. Bound to an entity it follows
 * `<entityId>.numeric_state`, or `<entityId>.<attribute>` with [attribute] (a cover's
 * `current_position`). Size it with the modifier; it keeps its 2 : 1 shape inside.
 */
@Composable
@RemoteComposable
fun HaCardArcMeter(
  value: Float,
  modifier: RemoteModifier = RemoteModifier,
  min: Float = 0f,
  max: Float = 100f,
  entityId: String = "",
  color: RemoteColor = HaStatusColors.None.rc,
  attribute: String = "",
) {
  val reading = reading("", value, "", entityId, HaMeasureKind.Generic, min, max, attribute)
  RemoteHaArcMeter(reading.fraction(), color, modifier)
}

/** A bare bar meter: [value] on [min]..[max], horizontal or [vertical], no text. */
@Composable
@RemoteComposable
fun HaCardBarMeter(
  value: Float,
  modifier: RemoteModifier = RemoteModifier,
  min: Float = 0f,
  max: Float = 100f,
  entityId: String = "",
  vertical: Boolean = false,
  color: RemoteColor = HaStatusColors.None.rc,
  attribute: String = "",
) {
  val reading = reading("", value, "", entityId, HaMeasureKind.Generic, min, max, attribute)
  RemoteHaBarMeter(reading.fraction(), color, modifier, vertical = vertical)
}

/**
 * An uber theme (card-component-system.md §6) for everything inside: the palette, card shape,
 * typeface, meter form and ink of [theme] — one of [HaUberTheme.all]'s ids — in light or [dark]
 * mode. A theme with only one mode uses it either way.
 */
@Composable
@RemoteComposable
fun HaCardUberTheme(
  theme: String,
  modifier: RemoteModifier = RemoteModifier,
  dark: Boolean = false,
  content: @Composable @RemoteComposable () -> Unit,
) {
  ProvideHaUberTheme(HaUberTheme.byId(theme), dark) {
    RemoteBox(modifier = modifier) { content() }
  }
}

/**
 * A card design template (card-design-server.md): everything inside binds its text the way the
 * design library's templates do. An entity's name becomes the `<entityId>.name` value and a card's
 * title `card.title`, values a host pushes, rather than the literal text; with entities named by
 * slot (`light.s0`) an exported design binds what a library template for the card does, so the app
 * can publish it as one. Outside it, names and titles are the text a design gives them.
 */
@Composable
@RemoteComposable
fun HaCardTemplate(
  modifier: RemoteModifier = RemoteModifier,
  content: @Composable @RemoteComposable () -> Unit,
) {
  val bindings = remember { TemplateBindings() }
  CompositionLocalProvider(LocalTemplateBindings provides bindings) {
    RemoteBox(modifier = modifier) { content() }
  }
}

/** Every `theme` a design may write: [HaUberTheme.all]'s ids. */
val HaCardUberThemes: List<String> = HaUberTheme.all.map { it.id }
