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
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxHeight
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.width
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.min
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.selectIfGe
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.compose.text.RemoteTextOverflow

/**
 * HA `gauge` card — half-circle dial.
 *
 * ```
 *      ╱──────────╲
 *     │   45 °C    │   ← arc (grey track + severity overlay) + value text
 *      ╲──────────╱
 *        Coolant
 *      0       100
 * ```
 *
 * The arc sweep is derived from the named `<entityId>.numeric_state` binding (animated through
 * [animateRemoteFloat]) so live value updates tween without re-encoding. Severity bands tint the
 * value arc green / yellow / red (matching HA's `gauge.severity` config); the document picks the
 * active band from the live value, so a reading crossing a band needs no re-encode.
 */
@Composable
@RemoteComposable
fun RemoteHaGauge(data: HaGaugeData, modifier: RemoteModifier = RemoteModifier) {
  val theme = haTheme()
  val clickable =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier

  // Live numeric value from the entity binding, animated so each host
  // update tweens between successive values instead of snapping.
  val fraction = animatedGaugeFraction(data)
  val severityColor = gaugeSeverityColor(data)

  RemoteBox(
    modifier =
      modifier
        .then(clickable)
        .fillMaxWidth()
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(horizontal = 14.rdp, vertical = 12.rdp),
  ) {
    val layout = haLayouts().gauge
    if (layout == HaReadingLayout.ValueInside) {
      HomeAssistantGaugeReading(data, fraction, severityColor)
    } else if (layout == HaReadingLayout.Community) {
      CommunityReadingLayout(
        entityName(data.entityId, data.name),
        data.valueText,
        if (data.unit != null) cardText("range", gaugeRangeText(data.min, data.max, data.unit))
        else null,
        fraction,
        severityColor,
        RemoteModifier.fillMaxWidth().height(144.rdp),
      ) { meter ->
        RemoteHaArcMeter(fraction, severityColor, meter, zones = gaugeZones(data))
      }
    } else {
      RemoteColumn(
        modifier = RemoteModifier.fillMaxWidth(),
        verticalArrangement = RemoteArrangement.spacedBy(4.rdp),
        horizontalAlignment = RemoteAlignment.CenterHorizontally,
      ) {
        RemoteHaArcMeter(
          zones = gaugeZones(data),
          fraction = fraction,
          color = severityColor,
          modifier = RemoteModifier.fillMaxWidth().height(72.rdp),
          strokeWidthPx = 10f,
        )

        RemoteText(
          text = data.valueText,
          color = theme.primaryText,
          fontSize = HaType.Value,
          fontWeight = haValueWeight(),
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
        RemoteText(
          text = entityName(data.entityId, data.name),
          color = theme.secondaryText,
          fontSize = HaType.Body,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
        if (data.unit != null) {
          RemoteText(
            text = cardText("range", gaugeRangeText(data.min, data.max, data.unit)),
            color = theme.secondaryText,
            fontSize = HaType.Caption,
            style = haTextStyle(),
            maxLines = 1,
            overflow = RemoteTextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/** The built-in HA layout puts the live reading inside the half gauge and its name below. */
@Composable
@RemoteComposable
private fun HomeAssistantGaugeReading(
  data: HaGaugeData,
  fraction: RemoteFloat,
  color: RemoteColor,
) {
  val theme = haTheme()
  RemoteColumn(
    modifier = RemoteModifier.fillMaxWidth(),
    verticalArrangement = RemoteArrangement.spacedBy(12.rdp),
    horizontalAlignment = RemoteAlignment.CenterHorizontally,
  ) {
    RemoteBox(
      modifier = RemoteModifier.fillMaxWidth().height(120.rdp),
      contentAlignment = RemoteAlignment.BottomCenter,
    ) {
      RemoteHaArcMeter(
        fraction = fraction,
        color = color,
        modifier = RemoteModifier.fillMaxSize(),
        zones = gaugeZones(data),
      )
      RemoteText(
        text = data.valueText,
        modifier = RemoteModifier.padding(bottom = 4.rdp),
        color = theme.primaryText,
        fontSize = HaType.Display,
        fontWeight = haValueWeight(),
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
    }
    RemoteText(
      text = entityName(data.entityId, data.name),
      color = theme.primaryText,
      fontSize = HaType.Body,
      style = haTextStyle(),
      maxLines = 1,
      overflow = RemoteTextOverflow.Ellipsis,
    )
  }
}

/**
 * Stacked Fixed-mode gauge variant — the dominant Fixed-mode tier. Renders the arc as a backdrop
 * (top-anchored half-circle, capped so its visible base lands at ~60 % of the cell height) and
 * overlays value · name · range in the open interior below. One composable covers everything from a
 * 1×1 launcher chip up to a 3×2 dashboard tile and Wear L — the same proportional crop scales
 * naturally across sizes; secondary text lines ellipsise on cells that can't fit them. Very short
 * cells (Wear S) skip the stacked overlay and fall through to [RemoteHaGaugeWide].
 */
@Composable
@RemoteComposable
fun RemoteHaGaugeStacked(
  data: HaGaugeData,
  modifier: RemoteModifier = RemoteModifier,
  narrow: Boolean = false,
  hero: HaHeroScale? = null,
  arcHeightDp: Int? = null,
) {
  val theme = haTheme()
  val fraction = animatedGaugeFraction(data)
  val severityColor = gaugeSeverityColor(data)
  val clickable =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier

  // A cell much taller than it is wide ([arcHeightDp], a one-column launcher widget): the backdrop
  // arc is as wide as the cell and would float in its middle over text pinned to the bottom edge,
  // so the arc and its text stack and centre together.
  if (arcHeightDp != null) {
    RemoteColumn(
      modifier =
        modifier
          .fillMaxSize()
          .then(clickable)
          .then(cardChrome(theme.cardBackground, theme.divider))
          .padding(HaSpace.XS.rdp),
      verticalArrangement = RemoteArrangement.spacedBy(4.rdp, RemoteAlignment.CenterVertically),
      horizontalAlignment = RemoteAlignment.CenterHorizontally,
    ) {
      RemoteHaArcMeter(
        zones = gaugeZones(data),
        fraction = fraction,
        color = severityColor,
        modifier = RemoteModifier.fillMaxWidth().height(arcHeightDp.rdp),
        strokeWidthPx = 8f,
      )
      RemoteText(
        text = data.valueText,
        color = theme.primaryText,
        fontSize = HaType.Label,
        fontWeight = haValueWeight(),
        style = haTextStyle(),
        maxLines = 1,
      )
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = theme.secondaryText,
        fontSize = HaType.Caption,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
    }
    return
  }

  RemoteBox(
    modifier =
      modifier
        .then(clickable)
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding((if (narrow) HaSpace.XS else HaSpace.M).rdp),
    contentAlignment = RemoteAlignment.BottomCenter,
  ) {
    // Arc fills the box, but the diameter is capped so the
    // visible half (= diameter / 2) only reaches about half of the
    // cell height. That leaves the lower half for the text
    // overlay regardless of the cell's aspect ratio, and keeps the
    // value off the meter when the text is drawn a little larger.
    RemoteHaArcMeter(
      zones = gaugeZones(data),
      fraction = fraction,
      color = severityColor,
      modifier = RemoteModifier.fillMaxSize(),
      strokeWidthPx = 8f,
      baseline = 0.52f,
    )
    RemoteColumn(
      modifier = RemoteModifier.fillMaxWidth(),
      verticalArrangement = RemoteArrangement.spacedBy(2.rdp),
      horizontalAlignment = RemoteAlignment.CenterHorizontally,
    ) {
      RemoteText(
        text = data.valueText,
        color = theme.primaryText,
        fontSize =
          when {
            narrow -> HaType.Label
            hero != null -> hero.state
            else -> HaType.ValueSmall
          },
        fontWeight = haValueWeight(),
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      // A narrow cell keeps the value whole at a smaller size, then the name a step below it
      // (ellipsised: a gauge's arc is generic, so the name stays at 1×1), and lets the range go
      // (card-information-hierarchy.md).
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = theme.secondaryText,
        fontSize =
          when {
            narrow -> HaType.Caption
            hero != null -> HaType.Body
            else -> HaType.Label
          },
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      if (data.unit != null && !narrow) {
        RemoteText(
          text = cardText("range", gaugeRangeText(data.min, data.max, data.unit)),
          color = theme.secondaryText,
          fontSize = HaType.Micro,
          style = haTextStyle(),
          maxLines = 1,
          overflow = RemoteTextOverflow.Ellipsis,
        )
      }
    }
  }
}

/**
 * Wide-thin Fixed-mode gauge variant. Half-arc on the left at square aspect, value + name stacked
 * on the right. Targets the very short `200×60` Wear S chip where the [RemoteHaGaugeStacked]
 * backdrop doesn't have enough vertical room to host the arc + text overlay.
 */
@Composable
@RemoteComposable
fun RemoteHaGaugeWide(data: HaGaugeData, modifier: RemoteModifier = RemoteModifier) {
  val theme = haTheme()
  val fraction = animatedGaugeFraction(data)
  val severityColor = gaugeSeverityColor(data)
  val clickable =
    data.tapAction.toRemoteAction()?.let { RemoteModifier.haClickable(it) } ?: RemoteModifier

  RemoteRow(
    modifier =
      modifier
        .then(clickable)
        .then(cardChrome(theme.cardBackground, theme.divider))
        // 2dp, not more: the Wear small slot's content box is ~44dp, and the value (Title) over
        // the name (Caption) is ~39dp of it (lines are ~1.33× their size).
        .padding(horizontal = 8.rdp, vertical = 2.rdp),
    verticalAlignment = RemoteAlignment.Bottom,
  ) {
    // Arc canvas sized off the row height so the half-arc grows
    // with taller cells (Wear L vs Wear S). The text column gets
    // the rest of the width via `weight()` so value / name aren't
    // clipped on narrower 2×1 chips; the gap is its padding, as spacedBy isn't taken out of the
    // weighted share and would push the column past the row's end.
    RemoteHaArcMeter(
      zones = gaugeZones(data),
      fraction = fraction,
      color = severityColor,
      modifier = RemoteModifier.fillMaxHeight().width(72.rdp),
      strokeWidthPx = 6f,
    )
    RemoteColumn(
      modifier = RemoteModifier.weight(1f.rf).padding(start = 8.rdp),
      verticalArrangement = RemoteArrangement.Center,
      horizontalAlignment = RemoteAlignment.Start,
    ) {
      RemoteText(
        text = data.valueText,
        color = theme.primaryText,
        fontSize = HaType.Title,
        fontWeight = RemoteFontWeight.SemiBold,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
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
}

@Composable
private fun animatedGaugeFraction(data: HaGaugeData): RemoteFloat {
  // min / max are template bindings (card.min / card.max), so the fraction is computed in-document.
  val min = cardFloat("min", data.min.toFloat())
  val max = cardFloat("max", data.max.toFloat())
  // The fraction animates, not the raw value: motion tokens are for `0..1` (a spring's stop
  // threshold, and Material's bounds at the ends of the scale).
  return animateRemoteFloat(normalizedFraction(data.value, min, max), haMotion().spatial)
}

/**
 * The value arc's colour, picked in-document from the live value: the band whose threshold is the
 * highest one the value reaches ([HaGaugeBands]), or the no-severity blue when it reaches none. An
 * unset threshold is [UnsetThreshold], which no value reaches.
 */
@Composable
private fun gaugeSeverityColor(data: HaGaugeData): RemoteColor {
  val bands = data.severity
  val value = data.value
  val green = cardFloat("severity_green", bands.green?.toFloat() ?: UnsetThreshold)
  val yellow = cardFloat("severity_yellow", bands.yellow?.toFloat() ?: UnsetThreshold)
  val red = cardFloat("severity_red", bands.red?.toFloat() ?: UnsetThreshold)
  val below = (-UnsetThreshold).rf
  // reached(t) is t when the value reaches it, else far below every threshold.
  fun reached(t: RemoteFloat) = selectIfGe(value, t, t, below)
  val top = maxOf(maxOf(reached(green), reached(yellow)), reached(red))
  // Equal thresholds resolve red, then yellow, then green, as the converter always did.
  return top
    .isEqualTo(red)
    .select(
      HaHostColors.variable("error-color", SeverityCritical),
      top
        .isEqualTo(yellow)
        .select(
          HaHostColors.variable("warning-color", SeverityWarning),
          top
            .isEqualTo(green)
            .select(
              HaHostColors.variable("success-color", SeverityNormal),
              HaHostColors.variable("info-color", SeverityNone),
            ),
        ),
    )
}

private fun maxOf(a: RemoteFloat, b: RemoteFloat): RemoteFloat = -min(-a, -b)

/** Threshold for a severity band the card doesn't set: no reading reaches it. */
private const val UnsetThreshold = 1e30f

private val SeverityNone = HaStatusColors.None
private val SeverityNormal = HaStatusColors.Normal
private val SeverityWarning = HaStatusColors.Warning
private val SeverityCritical = HaStatusColors.Critical

/**
 * The gauge's range line, e.g. `0 – 100 °C`. A design template computes the same line from its
 * binding recipe on every host (ha-model's `CardBindingRecipe.rangeText`), so the two must agree:
 * whole numbers bare, others to one decimal rounding half up, always with a `.`.
 */
fun gaugeRangeText(min: Double, max: Double, unit: String?): String =
  "${formatRange(min)} – ${formatRange(max)} ${unit.orEmpty()}"

private fun formatRange(d: Double): String {
  if (!d.isFinite()) return d.toString()
  if (d == d.toLong().toDouble()) return d.toLong().toString()
  val tenths = kotlin.math.floor(d * 10 + 0.5).toLong()
  val sign = if (tenths < 0) "-" else ""
  return "$sign${kotlin.math.abs(tenths) / 10}.${kotlin.math.abs(tenths) % 10}"
}

/**
 * The gauge's hot zone for the visual families that draw one (a Trinitron red peak zone, LCD hot
 * segments): from the red band's threshold, when red is the band at the top of the scale. Computed
 * in-document from the same `card.*` floats [gaugeSeverityColor] reads, because a templated gauge
 * is captured without its severity config and receives it as bindings at playback.
 */
@Composable
private fun gaugeZones(data: HaGaugeData): HaMeterZones {
  val bands = data.severity
  val min = cardFloat("min", data.min.toFloat())
  val max = cardFloat("max", data.max.toFloat())
  val green = cardFloat("severity_green", bands.green?.toFloat() ?: UnsetThreshold)
  val yellow = cardFloat("severity_yellow", bands.yellow?.toFloat() ?: UnsetThreshold)
  val red = cardFloat("severity_red", bands.red?.toFloat() ?: UnsetThreshold)
  // An unset band is UnsetThreshold (above every value); count it as below red here.
  fun setOrLow(t: RemoteFloat) = selectIfGe(t, (UnsetThreshold / 10f).rf, (-UnsetThreshold).rf, t)
  val others = maxOf(setOrLow(green), setOrLow(yellow))
  // Red lower than another band (low is bad) or unset (clamps to 1) marks no hot end.
  val hotFrom = selectIfGe(others, red, 1f.rf, normalizedFraction(red, min, max))
  return HaMeterZones(hotFromLive = hotFrom)
}
