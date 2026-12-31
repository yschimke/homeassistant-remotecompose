@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.state.RemoteTextUnit
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.compose.text.RemoteTextOverflow

/**
 * `statistic` card — single hero value (mean / min / max / sum) for one entity, with optional
 * period label + unit suffix. [compact] sets the name in caption type and the value a size down,
 * and leaves out the period: two lines that fit a Wear Small slot. [tight] keeps every line at its
 * size and trims the vertical padding and gaps instead (6 + 17 + 2 + 43 + 2 + 16 + 6 ≈ 84 dp), so
 * the period still fits a one-row launcher widget rather than being cut off at its bottom. A
 * launcher cell centres the card (parts draw no chrome there), so the trimmed padding does not show
 * in a taller one. Both leave out the [HaStatisticCardData.trend], which takes the width the value
 * leaves in a card at its natural size.
 */
@Composable
@RemoteComposable
fun RemoteHaStatisticCard(
  data: HaStatisticCardData,
  modifier: RemoteModifier = RemoteModifier,
  compact: Boolean = false,
  tight: Boolean = false,
  hero: HaStatisticHero? = null,
) {
  val theme = haTheme()
  RemoteBox(
    modifier =
      modifier
        .fillMaxWidth()
        .then(cardTap(data.tapAction))
        .then(cardChrome(theme.cardBackground, theme.divider))
        .padding(
          horizontal = 14.rdp,
          vertical =
            (when {
                compact -> 4
                tight -> 6
                else -> 12
              })
              .rdp,
        ),
  ) {
    RemoteColumn(
      verticalArrangement =
        RemoteArrangement.spacedBy(
          (when {
              compact -> 0
              tight -> 2
              else -> 4
            })
            .rdp,
        ),
    ) {
      RemoteText(
        text = entityName(data.entityId, data.name),
        color = theme.secondaryText,
        fontSize = hero?.name ?: if (compact) HaType.Caption else HaType.Label,
        fontWeight = RemoteFontWeight.Medium,
        style = haTextStyle(),
        maxLines = 1,
        overflow = RemoteTextOverflow.Ellipsis,
      )
      RemoteRow(
        modifier = RemoteModifier.fillMaxWidth(),
        verticalAlignment = RemoteAlignment.Bottom,
      ) {
        RemoteText(
          text = data.valueLabel,
          color = theme.primaryText,
          fontSize = hero?.value ?: if (compact) HaType.ValueSmall else HaType.Display,
          fontWeight = haValueWeight(),
          style = haTextStyle(),
          maxLines = 1,
        )
        if (data.unit != null) {
          RemoteBox(
            modifier = RemoteModifier.padding(start = 4.rdp, bottom = (if (compact) 2 else 4).rdp),
          ) {
            RemoteText(
              text = entityText(data.entityId, "unit", data.unit),
              color = theme.secondaryText,
              fontSize = hero?.name ?: if (compact) HaType.Label else HaType.BodyLarge,
              style = haTextStyle(),
              maxLines = 1,
            )
          }
        }
        if (data.trend != null && !compact && !tight && hero == null) {
          StatisticTrend(data.trend, data.accent, RemoteModifier.weight(1f.rf))
        }
      }
      if (data.trend != null && hero != null) {
        StatisticTrend(
          data.trend,
          data.accent,
          RemoteModifier.fillMaxWidth(),
          startDp = 0,
          heightDp = hero.trendHeightDp,
        )
      }
      if (data.periodLabel != null && !compact) {
        RemoteText(
          text = cardText("period", data.periodLabel),
          color = haInk(data.accent),
          fontSize = HaType.Caption,
          style = haTextStyle(),
          maxLines = 1,
        )
      }
    }
  }
}

/**
 * How large a statistic is drawn in a launcher widget two rows tall or more: its [name] and unit,
 * its [value], and the trend under them across the whole width.
 */
data class HaStatisticHero(
  val name: RemoteTextUnit,
  val value: RemoteTextUnit,
  val trendHeightDp: Int,
) {
  companion object {
    /** The hero for a [widthDp] × [heightDp] cell, null for one too small for it. */
    fun forCell(widthDp: Int, heightDp: Int): HaStatisticHero? {
      if (HaHeroScale.forCell(widthDp, heightDp) == null) return null
      val (name, value, textDp) =
        when {
          widthDp < 240 -> Triple(HaType.Body, HaType.Display, 95)
          heightDp < 260 -> Triple(HaType.Title, 44.rsp, 115)
          else -> Triple(HaType.Headline, 56.rsp, 145)
        }
      // The rest of the height, after the 12 dp padding and the lines' gaps.
      return HaStatisticHero(name, value, (heightDp - 36 - textDp).coerceIn(24, 140))
    }
  }
}

/** The [trend] in the card style's own chart, on its own scale: a shape, not values to read off. */
@Composable
private fun StatisticTrend(
  trend: HaStatisticTrend,
  accent: Color,
  modifier: RemoteModifier,
  startDp: Int = 20,
  heightDp: Int = TREND_HEIGHT_DP,
) {
  val range = trend.range()
  val min = cardFloat("trend_min", range.min)
  val span = cardFloat("trend_span", range.span)
  val values = trend.points.mapIndexed { i, v -> cardFloat("trend$i", v) }
  val look = meterLook(accent.rc, haTheme().divider)
  val charts = chartRenderer()
  val grammar = haGrammar()
  RemoteBox(modifier = modifier.padding(start = startDp.rdp)) {
    RemoteCanvas(modifier = RemoteModifier.fillMaxWidth().height(heightDp.rdp)) {
      with(charts) {
        if (trend.bars) bars(look, grammar, values, min, span)
        else sparkline(look, grammar, values, min, span)
      }
    }
  }
}

private fun HaStatisticTrend.range(): SparklineRange =
  if (bars) barRange(points) else sparklineRange(points)

/** The numbers a template of [trend] plays, without the `card.` prefix. */
fun statisticTrendBindings(trend: HaStatisticTrend): Map<String, Float> = buildMap {
  val range = trend.range()
  put("trend_min", range.min)
  put("trend_span", range.span)
  trend.points.forEachIndexed { i, v -> put("trend$i", v) }
}

private const val TREND_HEIGHT_DP = 44

/**
 * A bar row's axis: anchored at zero when every value is non-negative, otherwise at the lowest so
 * negative-only series still fill the canvas; the span above it (1 when flat).
 */
fun barRange(points: List<Float>): SparklineRange {
  if (points.isEmpty()) return SparklineRange(0f, 1f)
  val minP = points.min()
  val base = if (minP >= 0f) 0f else minP
  return SparklineRange(base, (points.max() - base).takeIf { it > 0f } ?: 1f)
}
