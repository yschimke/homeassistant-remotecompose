@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import ee.schimke.composeai.rccreation.compose.capture.toRemoteImageVector
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteAllStatesLayout
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.border
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.drawWithContent
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxHeight
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.modifier.width
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.RemoteTextUnit
import ee.schimke.composeai.rccreation.compose.state.min
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.compose.text.RemoteTextOverflow
import ee.schimke.composeai.rccreation.foundation.icon.RemoteBasicIcon

/**
 * 270° arc dial used by thermostat / humidifier / light cards.
 *
 * ```
 *      ╱──────────╲
 *     │  Heating   │
 *     │  27.5 °C   │   ← centre label (or icon for light)
 *     │ Set to 25 °C │  ← supporting label (target / brightness)
 *      ╲──────────╱
 *         (-)(+)
 * ```
 *
 * The arc starts at 135° (top-left), sweeps clockwise 270° to 45° (top-right). The fill represents
 * [HaArcDialData.valueFraction]; when [HaArcDialData.targetFraction] is set, a small marker dot is
 * drawn on the arc at that fraction (rendered as a near-zero-sweep arc with a round stroke cap,
 * which avoids capture-time trig on RemoteFloat).
 *
 * This is the full vertical card — used at the app preferred width and for larger launcher widget
 * sizes. Smaller surfaces fall through to [RemoteHaArcDialWide] (arc-left, text-right) which shows
 * the same mode chip, value, and target label in a horizontal layout.
 */
@Composable
@RemoteComposable
fun RemoteHaArcDial(
  data: HaArcDialData,
  modifier: RemoteModifier = RemoteModifier,
  /** Centre the dial and its steppers in the height given, for a launcher cell. */
  fillHeight: Boolean = false,
) {
  if (isIkeaLight(data)) {
    IkeaLightRemote(data, modifier)
    return
  }
  val theme = haTheme()
  val click =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier

  RemoteBox(
    modifier =
      modifier
        .then(click)
        .fillMaxWidth()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 14.rdp, vertical = 12.rdp),
  ) {
    RemoteColumn(
      modifier = if (fillHeight) RemoteModifier.fillMaxSize() else RemoteModifier.fillMaxWidth(),
      horizontalAlignment = RemoteAlignment.CenterHorizontally,
      verticalArrangement =
        if (fillHeight) RemoteArrangement.spacedBy(4.rdp, RemoteAlignment.CenterVertically)
        else RemoteArrangement.spacedBy(4.rdp),
    ) {
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = theme.primaryText,
        fontSize = HaType.BodyLarge,
        fontWeight = RemoteFontWeight.Medium,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      if (data.steppersBeside || dialLayout().sideSteppers) {
        RemoteRow(
          RemoteModifier.fillMaxWidth(),
          verticalAlignment = RemoteAlignment.CenterVertically,
        ) {
          RemoteBox(RemoteModifier.weight(1f.rf)) { DialBody(data, theme) }
          if (data.showSteppers) {
            RemoteColumn(RemoteModifier.width(120.rdp).padding(start = 6.rdp)) {
              Steppers(dialAccent(data), data.incrementAction, data.decrementAction, theme)
            }
          }
        }
      } else {
        DialBody(data, theme)
        if (data.showSteppers) {
          Steppers(dialAccent(data), data.incrementAction, data.decrementAction, theme)
        }
      }
    }
  }
}

/**
 * Horizontal arc-left / text-right variant — used for shorter widget cells (Wear L, compact
 * launcher tiles, 1×1 launcher chips) where the full vertical card doesn't fit. Arc canvas is sized
 * off the row height (square); the text column shows mode chip, value, and target stacked so the
 * full readout stays visible even at chip sizes. Steppers are omitted — cells that hit this tier
 * don't have vertical room for them.
 *
 * [compact] is the Wear small slot's form (a ~44dp content box, too short for three lines): the
 * mode over the value, set a step smaller, with tighter padding. The target line drops — the arc
 * still marks the target, so the reading keeps its intent (design principle 3: reflow, then drop
 * the least important part). [dialDp] is the dial's box: a Wear Large slot grows it to fill its
 * height.
 *
 * [showName] puts [HaArcDialData.name] at the top of the text column: without it two dials on one
 * watch read the same (card-information-hierarchy.md). The name is ranked above the mode chip, so
 * by default it takes the chip's line; [showMode] keeps the chip under the name where the column
 * has room for it and the chip says something the value and accent do not (a thermostat's `Idle`
 * while in heat mode, a humidifier's `Off`).
 */
@Composable
@RemoteComposable
fun RemoteHaArcDialWide(
  data: HaArcDialData,
  modifier: RemoteModifier = RemoteModifier,
  compact: Boolean = false,
  dialDp: Int = 56,
  showName: Boolean = false,
  showMode: Boolean = !showName,
) {
  val theme = haTheme()
  val click =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  // NB: on tall cells (e.g. 3×3) this row sits high with dead space
  // below — it can't self-centre. A `RemoteRow`/`RemoteColumn` doesn't
  // propagate fill-height through the Fixed-mode size breakpoint, and a
  // `fillMaxSize` `RemoteBox` wrapper with `contentAlignment = Center`
  // is a no-op for a `fillMaxWidth` child in this alpha (the same
  // RemoteStateLayout/fill limitation tracked as known-gap #6 in
  // docs/architecture/adaptive-card-layouts.md). Left as-is until the
  // upstream fix lands.
  RemoteRow(
    modifier =
      modifier
        .then(click)
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 10.rdp, vertical = if (compact) 2.rdp else 8.rdp),
    verticalAlignment = RemoteAlignment.CenterVertically,
  ) {
    // The gap is the text column's padding, not spacedBy: the player shares a weighted row's width
    // out before spacing, so spacedBy ran the text off a narrow cell's edge.
    RemoteBox(
      modifier =
        if (isConsoleThermostat(data) || isIkeaLight(data))
          RemoteModifier.size((if (compact) 32 else dialDp).rdp)
        else RemoteModifier.fillMaxHeight().size(dialDp.rdp),
      contentAlignment = RemoteAlignment.Center,
    ) {
      if (isIkeaLight(data)) {
        IkeaControlFace(
          dialAccent(data),
          LiveValues.isOn(data.entityId, data.showSteppers)?.select(1f.rf, 0f.rf) ?: 0f.rf,
          RemoteModifier.fillMaxSize(),
        )
      } else {
        ArcCanvas(
          data = data,
          theme = theme,
          trackStrokePx = 6f,
          fillStrokePx = 6f,
          paddingPx = 3f,
        )
      }
    }
    RemoteColumn(
      modifier = RemoteModifier.weight(1f.rf).padding(start = 10.rdp),
      verticalArrangement = RemoteArrangement.Center,
      horizontalAlignment = RemoteAlignment.Start,
    ) {
      if (showName)
        RemoteText(
          text = entityName(data.entityId, data.name),
          color = theme.primaryText,
          fontSize = if (compact) HaType.Label else HaType.Body,
          fontWeight = RemoteFontWeight.Medium,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
      if (showMode) ModeChip(data, dialAccent(data))
      RemoteText(
        text = centerText(data),
        color = theme.primaryText,
        fontSize = if (compact) HaType.Title else HaType.ValueSmall,
        fontWeight = haValueWeight(),
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      if (!compact)
        supportingText(data)?.let { supporting ->
          RemoteText(
            text = supporting,
            color = dialAccent(data),
            fontSize = HaType.Label,
            style = haTextStyle(),
            maxLines = 1,
            overflow = RemoteTextOverflow.Ellipsis,
          )
        }
    }
  }
}

/**
 * The dial without its controls, grown to fill a launcher widget too small for the full card's
 * steppers (a `2×2` or `3×3` cell): the name over the dial, the dial taking every spare dp of the
 * cell (it is drawn from the live canvas, so it scales inside the tier with no breakpoint), and the
 * centre readout inside it as on the full card.
 *
 * The parts follow card-information-hierarchy.md: the value and the dial never drop; the name stays
 * unless [showName] is off (a dial inside a multi-entity container); the controls are the first
 * thing given up, and a tap on the card still acts. [compactCenter] is the short form for a dial
 * under about 140 dp: a smaller icon, and the mode chip and target give way before the value would
 * have to shrink or ellipsise.
 *
 * Families with their own body (the console thermostat, Cupertino's bar, the IKEA light) keep the
 * [RemoteHaArcDialWide] row here: their bodies are fixed-size drawings, not a canvas that scales.
 */
@Composable
@RemoteComposable
fun RemoteHaArcDialFill(
  data: HaArcDialData,
  modifier: RemoteModifier = RemoteModifier,
  showName: Boolean = true,
  compactCenter: Boolean = false,
  dialHeightDp: Int? = null,
) {
  if (dialBody(data) != HaDialBody.Ring) {
    RemoteHaArcDialWide(data, modifier, showName = showName)
    return
  }
  val theme = haTheme()
  val click =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  RemoteColumn(
    modifier =
      modifier
        .then(click)
        .fillMaxSize()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 12.rdp, vertical = 10.rdp),
    horizontalAlignment = RemoteAlignment.CenterHorizontally,
    verticalArrangement = RemoteArrangement.spacedBy(2.rdp, RemoteAlignment.CenterVertically),
  ) {
    if (showName)
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = theme.primaryText,
        fontSize = HaType.BodyLarge,
        fontWeight = RemoteFontWeight.Medium,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
    // A cell taller than it is wide ([dialHeightDp]) sizes the dial's box to the dial, so the name
    // and dial centre together rather than the name sitting on the top edge above a gap.
    RemoteBox(
      modifier =
        if (dialHeightDp != null) RemoteModifier.fillMaxWidth().height(dialHeightDp.rdp)
        else RemoteModifier.fillMaxWidth().weight(1f.rf),
      contentAlignment = RemoteAlignment.Center,
    ) {
      ArcCanvas(
        data = data,
        theme = theme,
        trackStrokePx = 10f,
        fillStrokePx = 10f,
        paddingPx = 4f,
      )
      RemoteColumn(
        horizontalAlignment = RemoteAlignment.CenterHorizontally,
        verticalArrangement = RemoteArrangement.spacedBy(if (compactCenter) 0.rdp else 2.rdp),
      ) {
        if (data.centerIcon != null) {
          RemoteBasicIcon(
            imageVector = data.centerIcon.toRemoteImageVector(),
            contentDescription = entityName(data.entityId, data.name),
            modifier = RemoteModifier.size((if (compactCenter) 28 else 40).rdp),
            tint = dialAccent(data),
          )
        }
        // A light's chip repeats its value (`On` beside `78%`): in the short form it is the
        // first text to go. A thermostat's mode says what its accent cannot, so it stays.
        if (!compactCenter || data.centerIcon == null) ModeChip(data, dialAccent(data))
        RemoteText(
          text = centerText(data),
          color = theme.primaryText,
          fontSize = if (compactCenter) HaType.Value else HaType.ValueLarge,
          fontWeight = haValueWeight(),
          style = haTextStyle(),
          maxLines = 1,
        )
        if (!compactCenter)
          supportingText(data)?.let { supporting ->
            RemoteText(
              text = supporting,
              color = dialAccent(data),
              fontSize = HaType.Label,
              style = haTextStyle(),
              maxLines = 1,
            )
          }
      }
    }
  }
}

/**
 * The dial in a launcher widget one column wide (`57 dp` on Android's grid), where the
 * [RemoteHaArcDialWide] row leaves no room beside the dial for its value: the dial over the value,
 * set whole at label size, over the name when [showName] (card-information-hierarchy.md: at 1×1 the
 * name drops only for an evocative icon). The mode chip, target and controls give way first; a tap
 * on the card still acts.
 *
 * Families with their own body (the console thermostat, Cupertino's bar, the IKEA light) draw a
 * fixed-size face that does not shrink into the column: they keep the row.
 */
@Composable
@RemoteComposable
fun RemoteHaArcDialNarrow(
  data: HaArcDialData,
  modifier: RemoteModifier = RemoteModifier,
  showName: Boolean = true,
) {
  if (dialBody(data) != HaDialBody.Ring) {
    RemoteHaArcDialWide(data, modifier)
    return
  }
  val theme = haTheme()
  val click =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  RemoteColumn(
    modifier =
      modifier
        .then(click)
        .fillMaxSize()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 4.rdp, vertical = 6.rdp),
    horizontalAlignment = RemoteAlignment.CenterHorizontally,
    verticalArrangement = RemoteArrangement.Center,
  ) {
    // One column's width: a taller cell centres the group rather than spreading it.
    RemoteBox(
      modifier = RemoteModifier.size(NarrowDialDp.rdp),
      contentAlignment = RemoteAlignment.Center,
    ) {
      ArcCanvas(
        data = data,
        theme = theme,
        trackStrokePx = 5f,
        fillStrokePx = 5f,
        paddingPx = 3f,
      )
    }
    RemoteText(
      text = centerText(data),
      color = theme.primaryText,
      fontSize = HaType.Label,
      fontWeight = haValueWeight(),
      style = haTextStyle(),
      maxLines = 1,
    )
    if (showName)
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = theme.secondaryText,
        fontSize = HaType.Caption,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
  }
}

/**
 * The dial in a captured one-column launcher widget wide enough to hold its value inside
 * ([InsetDialMinWidthDp]): the value in the middle of a dial as wide as the cell, over the name
 * when [showName]. [dialDp] is the dial's box.
 */
@Composable
@RemoteComposable
fun RemoteHaArcDialInset(
  data: HaArcDialData,
  dialDp: Int,
  modifier: RemoteModifier = RemoteModifier,
  showName: Boolean = true,
) {
  if (dialBody(data) != HaDialBody.Ring) {
    RemoteHaArcDialWide(data, modifier)
    return
  }
  val theme = haTheme()
  val click =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  RemoteColumn(
    modifier =
      modifier
        .then(click)
        .fillMaxSize()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 4.rdp, vertical = 4.rdp),
    horizontalAlignment = RemoteAlignment.CenterHorizontally,
    verticalArrangement = RemoteArrangement.Center,
  ) {
    RemoteBox(
      modifier = RemoteModifier.size(dialDp.rdp),
      contentAlignment = RemoteAlignment.Center,
    ) {
      ArcCanvas(data, theme, trackStrokePx = 8f, fillStrokePx = 8f, paddingPx = 3f)
      InsetValue(data, theme, dialDp)
    }
    if (showName)
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = theme.secondaryText,
        fontSize = HaType.Caption,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
  }
}

/** The narrowest cell whose dial holds a value such as `19.5°C` inside its ring. */
const val InsetDialMinWidthDp: Int = 80

/** A dial at least this wide sets the value inside it a step larger. */
private const val InsetDialRoomyDp = 72

/** The value alone in the middle of a [dialDp] dial. */
@Composable
@RemoteComposable
private fun InsetValue(data: HaArcDialData, theme: RemoteHaTheme, dialDp: Int) {
  RemoteText(
    text = centerText(data),
    color = theme.primaryText,
    fontSize = if (dialDp >= InsetDialRoomyDp) HaType.Title else HaType.Body,
    fontWeight = haValueWeight(),
    style = haTextStyle(),
    maxLines = 1,
  )
}

/**
 * The dial in a wide launcher widget: the dial at the cell's height on the left, and to its right
 * the reading and the steppers, so a wide cell carries its controls rather than blank margins.
 *
 * [dialDp] is the dial's box. From [SideDialReadoutMinDp] the readout is inside the dial, as on the
 * dashboard card, and the name sits over the steppers; a smaller one (a widget one row tall) keeps
 * the readout beside it, the steppers at the row's end. A cell [widthDp] wide with no room for a
 * reading between the two (three launcher columns) has the value alone inside the dial, and the
 * name and target over the steppers.
 *
 * Families with their own body keep the [RemoteHaArcDialWide] row, as in [RemoteHaArcDialFill].
 */
@Composable
@RemoteComposable
fun RemoteHaArcDialSide(
  data: HaArcDialData,
  dialDp: Int,
  widthDp: Int,
  modifier: RemoteModifier = RemoteModifier,
  showName: Boolean = true,
) {
  if (dialBody(data) != HaDialBody.Ring) {
    RemoteHaArcDialWide(data, modifier, showName = showName)
    return
  }
  val theme = haTheme()
  val click =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier
  val readoutInside = dialDp >= SideDialReadoutMinDp
  val valueInside =
    !readoutInside && data.showSteppers && widthDp < dialDp + SideDialSteppersDp + SideDialReadingDp
  val name: @Composable @RemoteComposable (RemoteTextUnit) -> Unit = { size ->
    RemoteText(
      text = entityName(data.entityId, data.name),
      color = if (readoutInside) theme.primaryText else theme.secondaryText,
      fontSize = size,
      fontWeight = RemoteFontWeight.Medium,
      style = haTextStyle(),
      maxLines = 1,
      overflow = RemoteTextOverflow.Ellipsis,
    )
  }
  RemoteRow(
    modifier =
      modifier
        .then(click)
        .fillMaxSize()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 14.rdp, vertical = 8.rdp),
    verticalAlignment = RemoteAlignment.CenterVertically,
  ) {
    RemoteBox(
      modifier = RemoteModifier.size(dialDp.rdp),
      contentAlignment = RemoteAlignment.Center,
    ) {
      val stroke = if (readoutInside) 12f else 8f
      ArcCanvas(data, theme, trackStrokePx = stroke, fillStrokePx = stroke, paddingPx = 4f)
      if (readoutInside) {
        RemoteColumn(
          horizontalAlignment = RemoteAlignment.CenterHorizontally,
          verticalArrangement = RemoteArrangement.spacedBy(2.rdp),
        ) {
          if (data.centerIcon != null)
            RemoteBasicIcon(
              imageVector = data.centerIcon.toRemoteImageVector(),
              contentDescription = entityName(data.entityId, data.name),
              modifier = RemoteModifier.size(36.rdp),
              tint = dialAccent(data),
            )
          ModeChip(data, dialAccent(data))
          RemoteText(
            text = centerText(data),
            color = theme.primaryText,
            fontSize = HaType.ValueLarge,
            fontWeight = haValueWeight(),
            style = haTextStyle(),
            maxLines = 1,
          )
          SupportingLine(data)
        }
      } else if (valueInside) InsetValue(data, theme, dialDp)
    }
    if (valueInside) {
      RemoteColumn(
        modifier = RemoteModifier.weight(1f.rf).padding(start = 12.rdp),
        horizontalAlignment = RemoteAlignment.CenterHorizontally,
        verticalArrangement = RemoteArrangement.Center,
      ) {
        if (showName) name(HaType.Caption)
        SupportingLine(data, HaType.Caption)
        Steppers(dialAccent(data), data.incrementAction, data.decrementAction, theme)
      }
    } else if (readoutInside) {
      RemoteColumn(
        modifier = RemoteModifier.weight(1f.rf).padding(start = 12.rdp),
        horizontalAlignment = RemoteAlignment.CenterHorizontally,
        verticalArrangement = RemoteArrangement.spacedBy(12.rdp, RemoteAlignment.CenterVertically),
      ) {
        if (showName) name(HaType.Title)
        if (data.showSteppers)
          Steppers(dialAccent(data), data.incrementAction, data.decrementAction, theme)
      }
    } else {
      RemoteColumn(
        modifier = RemoteModifier.weight(1f.rf).padding(start = 12.rdp),
        verticalArrangement = RemoteArrangement.Center,
      ) {
        if (showName) name(HaType.Label) else ModeChip(data, dialAccent(data))
        RemoteText(
          text = centerText(data),
          color = theme.primaryText,
          fontSize = HaType.ValueLarge,
          fontWeight = haValueWeight(),
          style = haTextStyle(),
          maxLines = 1,
        )
        SupportingLine(data)
      }
      if (data.showSteppers) {
        StepperButton(
          Icons.Filled.Remove,
          "Decrease",
          data.decrementAction,
          dialAccent(data),
          theme,
        )
        RemoteBox(RemoteModifier.width(8.rdp))
        StepperButton(
          Icons.Filled.Add,
          "Increase",
          data.incrementAction,
          dialAccent(data),
          theme,
        )
      }
    }
  }
}

/** The smallest dial that holds the whole readout (mode, value, target) inside its ring. */
const val SideDialReadoutMinDp: Int = 120

/**
 * What a [RemoteHaArcDialSide] row needs beside its dial: padding, a gap and two 48 dp steppers.
 */
const val SideDialSteppersDp: Int = 28 + 12 + 104

/** The width of a reading such as `20.8°C` beside the dial. */
private const val SideDialReadingDp = 96

/** The target under the reading, in the accent; nothing for a dial without one. */
@Composable
@RemoteComposable
private fun SupportingLine(data: HaArcDialData, fontSize: RemoteTextUnit = HaType.Label) {
  supportingText(data)?.let { supporting ->
    RemoteText(
      text = supporting,
      color = dialAccent(data),
      fontSize = fontSize,
      style = haTextStyle(),
      maxLines = 1,
    )
  }
}

/** The [RemoteHaArcDialNarrow] dial: a `57 dp` launcher column less its padding. */
private const val NarrowDialDp = 48

@Composable
private fun DialBody(data: HaArcDialData, theme: RemoteHaTheme) {
  if (isConsoleThermostat(data)) {
    ConsoleThermostatBody(data, theme)
    return
  }
  if (dialBody(data) == HaDialBody.CupertinoBar) {
    val fraction =
      animateRemoteFloat(
        data.live?.valueFraction
          ?: LiveValues.namedFloat(
            data.entityId,
            "value_fraction",
            data.valueFraction.coerceIn(0f, 1f),
          ),
        haMotion().spatial,
      )
    val rawTarget =
      if (data.live != null) data.live.targetFraction
      else
        data.targetFraction?.let {
          LiveValues.namedFloat(data.entityId, "target_fraction", it.coerceIn(0f, 1f))
        }
    val target = rawTarget?.let { animateRemoteFloat(it, haMotion().spatial) }
    val targetInk =
      data.live?.targetVisible?.select(theme.primaryText, Color.Transparent.rc) ?: theme.primaryText
    RemoteColumn(
      RemoteModifier.fillMaxWidth(),
      horizontalAlignment = RemoteAlignment.CenterHorizontally,
    ) {
      ModeChip(data, dialAccent(data))
      RemoteBox(
        RemoteModifier.size(78.rdp, 120.rdp)
          .clip(haControlShape(28))
          .background(theme.placeholderBackground)
          .padding(8.rdp),
      ) {
        RemoteHaBarMeter(fraction, dialAccent(data), RemoteModifier.fillMaxSize(), vertical = true)
        if (target != null)
          RemoteCanvas(RemoteModifier.fillMaxSize()) {
            fillRound(targetInk, 0f.rf, (height - 2f.rf) * (1f.rf - target), width, 2f.rf, 1f.rf)
          }
        if (data.centerIcon != null)
          RemoteBox(RemoteModifier.fillMaxSize(), contentAlignment = RemoteAlignment.BottomCenter) {
            RemoteBasicIcon(
              data.centerIcon.toRemoteImageVector(),
              contentDescription = null,
              modifier = RemoteModifier.size(30.rdp),
              tint = theme.primaryText,
            )
          }
      }
      RemoteText(
        centerText(data),
        color = theme.primaryText,
        fontSize = HaType.ValueLarge,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      supportingText(data)?.let {
        RemoteText(
          it,
          color = theme.secondaryText,
          fontSize = HaType.Label,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
      }
    }
    return
  }
  RemoteBox(modifier = RemoteModifier.size(180.rdp), contentAlignment = RemoteAlignment.Center) {
    ArcCanvas(
      data = data,
      theme = theme,
      trackStrokePx = 12f,
      fillStrokePx = 12f,
      paddingPx = 4f,
    )
    RemoteColumn(
      horizontalAlignment = RemoteAlignment.CenterHorizontally,
      verticalArrangement = RemoteArrangement.spacedBy(2.rdp),
    ) {
      if (data.centerIcon != null) {
        RemoteBasicIcon(
          imageVector = data.centerIcon.toRemoteImageVector(),
          contentDescription = entityName(data.entityId, data.name),
          modifier = RemoteModifier.size(40.rdp),
          tint = dialAccent(data),
        )
      }
      ModeChip(data, dialAccent(data))
      RemoteText(
        text = centerText(data),
        color = theme.primaryText,
        fontSize = HaType.ValueLarge,
        fontWeight = haValueWeight(),
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      supportingText(data)?.let { supporting ->
        RemoteText(
          text = supporting,
          color = dialAccent(data),
          fontSize = HaType.Label,
          style = haTextStyle(),
          maxLines = 1,
        )
      }
    }
  }
}

/** The body this dial shows under the active theme's [HaComponentSlot.DialLayout]. */
@Composable
private fun dialBody(data: HaArcDialData): HaDialBody = dialLayout().body(data.centerLabelAttribute)

@Composable
private fun isIkeaLight(data: HaArcDialData): Boolean = dialBody(data) == HaDialBody.IkeaLight

/** A thermostat is a room display beside a set-point control, never a display on a moving cap. */
@Composable
private fun isConsoleThermostat(data: HaArcDialData): Boolean =
  dialBody(data) == HaDialBody.ConsoleThermostat

@Composable
private fun ConsoleThermostatBody(data: HaArcDialData, theme: RemoteHaTheme) {
  RemoteColumn(
    horizontalAlignment = RemoteAlignment.CenterHorizontally,
    verticalArrangement = RemoteArrangement.spacedBy(8.rdp),
  ) {
    RemoteColumn(
      modifier =
        RemoteModifier.size(180.rdp, 62.rdp).drawWithContent {
          // A fixed monochrome instrument window, recessed behind a metal lip.
          fillRound(ConsoleSlot.rc, 0f.rf, 0f.rf, width, height, 3f.rf)
          fillRound(ConsoleSlotLip.rc, 1f.rf, 1f.rf, width - 2f.rf, height - 2f.rf, 2f.rf)
          fillRect(Color(0xFFADB9A1).rc, 4f.rf, 4f.rf, width - 8f.rf, height - 8f.rf)
          fillRect(Color.Black.copy(alpha = 0.12f).rc, 4f.rf, 4f.rf, width - 8f.rf, 3f.rf)
          drawContent()
        },
      horizontalAlignment = RemoteAlignment.CenterHorizontally,
      verticalArrangement = RemoteArrangement.Center,
    ) {
      RemoteText(
        "TEMPERATURE".rs,
        color = Color(0xFF354033).rc,
        fontSize = HaType.Micro,
        style = haTextStyle(),
      )
      RemoteText(
        text = centerText(data),
        color = Color(0xFF202B22).rc,
        fontSize = HaType.ValueLarge,
        fontWeight = haValueWeight(),
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
    }
    RemoteRow(
      verticalAlignment = RemoteAlignment.CenterVertically,
      horizontalArrangement = RemoteArrangement.spacedBy(12.rdp),
    ) {
      RemoteBox(RemoteModifier.size(116.rdp)) { ArcCanvas(data, theme, 6f, 6f, 3f) }
      RemoteColumn(verticalArrangement = RemoteArrangement.spacedBy(4.rdp)) {
        RemoteText(
          "SET POINT".rs,
          color = theme.secondaryText,
          fontSize = HaType.Micro,
          style = haTextStyle(),
        )
        RemoteText(
          supportingText(data) ?: "—".rs,
          color = theme.primaryText,
          fontSize = HaType.ValueSmall,
          style = haTextStyle(),
          maxLines = 1,
        )
        ModeChip(data, dialAccent(data))
      }
    }
  }
}

@Composable
@RemoteComposable
private fun ModeChip(data: HaArcDialData, accent: RemoteColor) {
  data.live?.modeLabel?.let {
    ChipText(it, accent)
    return
  }
  val chip = data.modeChip ?: return
  when (chip) {
    is HaModeChip.Static ->
      ChipText(LiveValues.attribute(chip.entityId, chip.attribute, chip.initial), accent)
    is HaModeChip.Toggle -> {
      // NB: a `RemoteStateLayout` here collapses to its captured
      // branch when nested inside a Fixed-mode size breakpoint
      // (#224), so callers that render through `RenderArcDial`
      // should prefer [HaModeChip.Static]. This live-boolean form
      // is correct only for the un-nested (Wrap) full card.
      val isOn = LiveValues.isOn(chip.entityId, chip.initiallyOn)
      if (isOn != null) {
        RemoteAllStatesLayout(isOn) { on ->
          ChipText((if (on) chip.onLabel else chip.offLabel).rs, accent)
        }
      } else {
        ChipText((if (chip.initiallyOn) chip.onLabel else chip.offLabel).rs, accent)
      }
    }
  }
}

@Composable
@RemoteComposable
private fun ChipText(text: RemoteString, accent: RemoteColor) {
  RemoteText(
    text = text,
    color = accent,
    fontSize = HaType.Label,
    fontWeight = RemoteFontWeight.Medium,
    style = haTextStyle(),
    maxLines = 1,
    // A long mode ("Humidifying") in a narrow text column ellipsises rather than being cut.
    overflow = RemoteTextOverflow.Ellipsis,
  )
}

/**
 * Common arc rendering. Sizes itself off the box it sits inside via `fillMaxSize`, so callers
 * control the arc footprint by sizing the surrounding container (e.g. 180 dp box in the vertical
 * card vs. 56 dp box in the wide variant). Stroke widths are passed as pixel-space floats — small
 * variants want thinner strokes so the dial doesn't read as a clumsy donut at chip sizes.
 */
@Composable
private fun ArcCanvas(
  data: HaArcDialData,
  theme: RemoteHaTheme,
  trackStrokePx: Float,
  fillStrokePx: Float,
  paddingPx: Float,
) {
  val v = data.valueFraction.coerceIn(0f, 1f)
  val rawValueFraction =
    data.live?.valueFraction ?: LiveValues.namedFloat(data.entityId, "value_fraction", v)
  val animatedValueFraction = animateRemoteFloat(rawValueFraction, haMotion().spatial)

  val target = data.targetFraction
  val rawTargetFraction =
    if (data.live != null) {
      data.live.targetFraction
    } else if (target != null) {
      LiveValues.namedFloat(data.entityId, "target_fraction", target.coerceIn(0f, 1f))
    } else null
  val animatedTargetFraction =
    if (rawTargetFraction != null) animateRemoteFloat(rawTargetFraction, haMotion().spatial)
    else null
  val accent = dialAccent(data)
  val family = familyVisuals()
  val look = meterLook(accent, theme.divider)
  val mechanical = isConsoleThermostat(data)
  // A theme's own ring (a kit's, from its grammar) wins over its family's; the grammar's ring is
  // the cards' own.
  val themedRing =
    themedDialRenderer()
      ?: GrammarRenderers.Dial.takeIf { family.dialRing == HaDialRingKind.Grammar }
  val grammar = haGrammar()

  RemoteCanvas(modifier = RemoteModifier.fillMaxSize()) {
    val w = width
    val h = height
    val pad = (trackStrokePx.coerceAtLeast(fillStrokePx) / 2f) + paddingPx
    val padTwice = (pad * 2f).rf
    val byHeight = h - padTwice
    val byWidth = w - padTwice
    val side = min(byHeight, byWidth)
    val left = (w - side) / 2f.rf
    val top = (h - side) / 2f.rf
    if (themedRing != null) {
      render(
        themedRing,
        HaDialSpec(
          HaVisualSpec(look, animatedValueFraction, grammar),
          animatedTargetFraction,
          data.live?.targetVisible,
          DialBox(left, top, side),
          trackStrokePx,
        ),
      )
      return@RemoteCanvas
    }
    // A skeuomorphic theme turns the dial into a rotary control: a knob inside a lamp ring.
    if (family.dialRing == HaDialRingKind.Knob) {
      consoleDial(
        accent,
        animatedValueFraction,
        animatedTargetFraction,
        left,
        top,
        side,
        data.live?.targetVisible,
        mechanical = mechanical,
      )
      return@RemoteCanvas
    }
    // Every other family draws its own instrument (Dials.kt).
    familyDial(
      family.family,
      look,
      animatedValueFraction,
      animatedTargetFraction,
      data.live?.targetVisible,
      DialBox(left, top, side),
      trackStrokePx,
    )
  }
}

/** The centre readout: the live expression, else `<entityId>.attributes.<centerLabelAttribute>`. */
private fun centerText(data: HaArcDialData): RemoteString =
  data.live?.centerLabel
    ?: LiveValues.attribute(data.entityId, data.centerLabelAttribute, data.centerLabel)

/** The supporting readout (the target), or null when the dial shows none. */
private fun supportingText(data: HaArcDialData): RemoteString? {
  data.live?.let {
    return it.supportingLabel
  }
  val label = data.supportingLabel ?: return null
  val attribute = data.supportingLabelAttribute ?: return null
  return LiveValues.attribute(data.entityId, attribute, label)
}

@Composable
private fun Steppers(
  accent: RemoteColor,
  incrementAction: HaAction,
  decrementAction: HaAction,
  theme: RemoteHaTheme,
) {
  // Each 48 dp target (Android's minimum) holds a 36 dp button: the 12 dp spacing keeps the
  // buttons 24 dp apart, as they were drawn before their targets grew.
  RemoteRow(
    modifier = RemoteModifier.fillMaxWidth(),
    horizontalArrangement = RemoteArrangement.spacedBy(12.rdp, RemoteAlignment.CenterHorizontally),
  ) {
    StepperButton(Icons.Filled.Remove, "Decrease", decrementAction, accent, theme)
    StepperButton(Icons.Filled.Add, "Increase", incrementAction, accent, theme)
  }
}

@Composable
private fun StepperButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  action: HaAction,
  accent: RemoteColor,
  theme: RemoteHaTheme,
) {
  // The target carries the label: the glyph inside is two boxes down, and decorative.
  val click =
    action.toRemoteAction()?.let { RemoteModifier.haClickable(it, label.rs) } ?: RemoteModifier
  RemoteBox(
    modifier = RemoteModifier.then(click).size(StepperTargetDp.rdp),
    contentAlignment = RemoteAlignment.Center,
  ) {
    RemoteBox(
      modifier =
        RemoteModifier.size(36.rdp)
          .clip(haControlShape(18, round = true))
          .border(1.rdp, theme.divider, haControlShape(18, round = true))
          // The IKEA key chrome too: haKeyChrome resolves to it for that family.
          .then(haKeyChrome(accent)),
      contentAlignment = RemoteAlignment.Center,
    ) {
      RemoteBasicIcon(
        imageVector = icon.toRemoteImageVector(),
        contentDescription = if (action is HaAction.None) label.rs else null,
        modifier = RemoteModifier.size(20.rdp),
        tint = accent,
      )
    }
  }
}

/** A stepper's touch target: Android's 48 dp minimum, around its 36 dp button. */
private const val StepperTargetDp = 48

/**
 * The dial's accent. A live capture paints [HaArcDialData.accent]. A design template whose card
 * picks its accent from the entity's state ([HaArcDialData.accentChoices]) selects among the
 * choices in-document by `<entityId>.accent_index`, so the state never decides a colour at capture
 * time.
 */
@Composable
private fun dialAccent(data: HaArcDialData): RemoteColor {
  val choices = data.accentChoices
  if (choices.isNullOrEmpty() || LocalTemplateBindings.current == null) return haInk(data.accent)
  val index =
    entityInt(data.entityId, "accent_index", choices.indexOf(data.accent).coerceAtLeast(0))
  var color = choices.last().rc
  for (i in choices.indices.reversed().drop(1)) {
    color = index.isEqualTo(i.ri).select(choices[i].rc, color)
  }
  return haInk(color)
}
