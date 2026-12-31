@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.StatisticInfo
import ee.schimke.ha.model.StatisticPoint
import ee.schimke.ha.model.StatisticsPeriod
import ee.schimke.ha.model.label
import ee.schimke.ha.model.statisticsFor
import ee.schimke.ha.model.statisticsRequest
import ee.schimke.ha.rc.CardSizeMode
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.LocalWidgetCaptureSizeDp
import ee.schimke.ha.rc.cardTapAction
import ee.schimke.ha.rc.components.CARD_BINDING_PREFIX
import ee.schimke.ha.rc.components.HaStatisticCardData
import ee.schimke.ha.rc.components.HaStatisticHero
import ee.schimke.ha.rc.components.HaStatisticTrend
import ee.schimke.ha.rc.components.HaTileData
import ee.schimke.ha.rc.components.HaToggleAccent
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.RemoteHaIconChip
import ee.schimke.ha.rc.components.RemoteHaStatisticCard
import ee.schimke.ha.rc.components.statisticTrendBindings
import ee.schimke.ha.rc.design.DesignedCardConverter
import ee.schimke.ha.rc.icons.HaIconMap
import kotlin.time.Instant

/**
 * `statistic` card — one statistic of one entity over the card's `period`: what a meter counted
 * (`change`), or a measurement's mean, lowest or highest, with its course over the period beside
 * it. The value is the recorder's own aggregate (`CardStatistics.total`), else one made of the
 * points at hand, else the entity's current state, so the card is useful before the recorder has
 * answered.
 *
 * In [CardSizeMode.Fixed] the converter runs the shared icon-+-state ladder
 * (adaptive-card-layouts.md §"Icon + state row/tile"): a narrow cell drops to the
 * [RemoteHaIconChip] identity tier (tinted icon + value, name + period dropped), while the full
 * [RemoteHaStatisticCard] keeps the trend + period and is [CenteredCell]-wrapped so a tall cell
 * fills rather than top-glues. That ladder is its card design, `statistic.uid`
 * ([ValueDesignParts]).
 */
class StatisticCardConverter : DesignedCardConverter() {
  override val cardType: String = CardTypes.STATISTIC

  // Baked, non-bindable content (see CardConverter.dataSignature): the trend's length is the
  // document's structure, so a new answer re-encodes it.
  override fun dataSignature(card: CardConfig, snapshot: HaSnapshot): String =
    statisticsSignature(card, snapshot)

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int = 110

  /**
   * A statistic card renders from a card design: the aggregate is `<slot>.statistic`, the unit
   * `<slot>.unit`, the period line `card.period` and the trend's points `card.trend<i>`. Structure:
   * the entity's [EntityDesign] properties (accent), whether there is a unit, and the trend's kind
   * and length.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? {
    val statistic = statisticOf(card, snapshot)
    return EntityDesign.single(card, snapshot, TEMPLATE_CONFIG_KEYS) {
      enum(HAS_UNIT, if (statistic.unit != null) 1 else 0)
      statistic.trend?.let {
        enum(TREND, it.points.size)
        if (it.bars) enum(METER, 1)
      }
    }
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? {
    val input = EntityDesign.singleTemplate(cardType, properties) ?: return null
    val id = input.snapshot.states.keys.single()
    val points =
      List(properties[TREND]?.toIntOrNull() ?: 0) { k ->
        val v = k + 1.0
        StatisticPoint(
          Instant.fromEpochMilliseconds(k * 3_600_000L),
          mean = v,
          min = v,
          max = v,
          change = v,
        )
      }
    val answer =
      CardStatistics(
        period = StatisticsPeriod.Hour,
        starts = points.map { it.start },
        buckets = mapOf(id to points),
        info =
          mapOf(
            id to
              StatisticInfo(
                unit = if (properties[HAS_UNIT] == "1") "unit" else null,
                counts = properties[METER] == "1",
              ),
          ),
      )
    val request = statisticsRequest(input.card.raw) ?: return null
    return input.copy(
      snapshot = input.snapshot.copy(cardStatistics = mapOf(request.key to answer)),
    )
  }

  override fun designBindings(card: CardConfig, snapshot: HaSnapshot): CardSnapshotBindings {
    val id =
      card.raw.string("entity")
        ?: return CardSnapshotBindings(emptyMap(), emptyMap(), emptyMap(), emptyMap())
    val slot = CardDesignSlots.slotId(CardDesignSlots.domainOf(id), 0)
    val statistic = statisticOf(card, snapshot)
    val strings = buildMap {
      put("$slot.statistic", statistic.value)
      statistic.unit?.let { put("$slot.unit", it) }
      put("$CARD_BINDING_PREFIX.period", statistic.period)
    }
    val floats =
      statistic.trend?.let(::statisticTrendBindings).orEmpty().mapKeys {
        "$CARD_BINDING_PREFIX.${it.key}"
      }
    return CardSnapshotBindings(strings, emptyMap(), emptyMap(), floats)
  }

  /**
   * The statistic card: [compact] for a Wear Small container, [tight] for a one-row launcher widget
   * (`2×1`, 84 dp), just tall enough for the name, the value and the period with the padding
   * trimmed.
   */
  @Composable
  internal fun FullStatistic(
    card: CardConfig,
    snapshot: HaSnapshot,
    modifier: RemoteModifier,
    compact: Boolean = false,
    tight: Boolean = false,
  ) {
    val entityId = card.raw.string("entity")
    val statistic = statisticOf(card, snapshot)
    val hero =
      LocalWidgetCaptureSizeDp.current?.let { HaStatisticHero.forCell(it.widthDp, it.heightDp) }
    RemoteHaStatisticCard(
      HaStatisticCardData(
        entityId = entityId,
        name = statistic.name,
        // Its own binding: the aggregate isn't the entity's state.
        valueLabel = LiveValues.named(entityId, "statistic", statistic.value),
        unit = statistic.unit,
        periodLabel = statistic.period,
        accent = statistic.color,
        trend = statistic.trend,
        tapAction = cardTapAction(card, entityId),
      ),
      modifier = modifier,
      compact = compact,
      tight = tight && hero == null,
      hero = hero,
    )
  }

  /**
   * Identity-tier payload shaped as [HaTileData] so the shared [RemoteHaIconChip] can render the
   * icon + statistic value.
   */
  @Composable
  internal fun iconChipData(card: CardConfig, snapshot: HaSnapshot): HaTileData {
    val entityId = card.raw.string("entity")
    val entity = entityId?.let { snapshot.states[it] }
    val statistic = statisticOf(card, snapshot)
    val accent = statistic.color.rc
    return HaTileData(
      entityId = entityId,
      name = statistic.name,
      // The aggregate's own binding, as in the full tier: it isn't the entity's state.
      state = LiveValues.named(entityId, "statistic", statistic.value),
      icon = HaIconMap.resolve(card.raw.string("icon"), entity),
      accent = HaToggleAccent(activeAccent = accent, inactiveAccent = accent, toggleable = false),
    )
  }
}

/** What a `statistic` card says. */
private class Statistic(
  val name: String,
  val value: String,
  val unit: String?,
  val period: String,
  val color: Color,
  val trend: HaStatisticTrend?,
)

private fun statisticOf(card: CardConfig, snapshot: HaSnapshot): Statistic {
  val raw = card.raw
  val id = raw.string("entity")
  val request = statisticsRequest(raw)
  val answer = request?.let(snapshot::statisticsFor)
  val entity = id?.let { snapshot.states[it] }
  val points = id?.let { answer?.buckets?.get(it) }.orEmpty()
  val counts = id != null && answer.counts(id)
  // `stat_type` is required in Home Assistant; without one a card shows what its statistic is for.
  val type = raw.string("stat_type") ?: if (counts) "change" else "mean"
  val total = answer?.total?.valueOf(type)
  val number = total ?: aggregate(statisticValues(points, type).filterNotNull(), type)
  // The course is the meter's counts or the measurement's mean, whichever total the card names.
  val course = statisticValues(points, if (counts) "change" else "mean").filterNotNull()
  return Statistic(
    name = raw.string("name") ?: id?.let { answer.nameOf(it, snapshot) } ?: "Statistic",
    value =
      number?.let { statisticNumber(it, id?.let(snapshot::precisionOf), course + it) }
        ?: entity?.state?.takeUnless { it == "unknown" || it == "unavailable" }
        ?: "—",
    unit = raw.string("unit") ?: id?.let { answer.unitOf(it, snapshot) },
    period = listOfNotNull(request?.span?.label(), TYPE_LABELS[type]).joinToString(" · "),
    color = if (entity == null) EXTERNAL_STATISTIC_COLOR else HaStateColor.activeFor(entity),
    trend =
      course
        .takeIf { it.size >= MIN_TREND_POINTS }
        ?.let { HaStatisticTrend(it.map(Double::toFloat), bars = counts) },
  )
}

/** An aggregate's own [type] of value: there is no series here to measure it against. */
private fun StatisticPoint.valueOf(type: String): Double? =
  when (type) {
    "min" -> min
    "max" -> max
    "state" -> state
    "sum" -> sum
    "change" -> change
    else -> mean
  }

private fun aggregate(values: List<Double>, type: String): Double? =
  when (type) {
    "min" -> values.minOrNull()
    "max" -> values.maxOrNull()
    "change" -> values.takeIf { it.isNotEmpty() }?.sum()
    "sum",
    "state" -> values.lastOrNull()
    else -> values.takeIf { it.isNotEmpty() }?.average()
  }

/** What the value is; a meter's change needs no word, being simply how much. */
private val TYPE_LABELS = mapOf("mean" to "average", "min" to "lowest", "max" to "highest")

/** Fewer points than this say nothing about a course. */
private const val MIN_TREND_POINTS = 3

private val TEMPLATE_CONFIG_KEYS =
  setOf("type", "entity", "name", "unit", "stat_type", "period", "energy_date_selection")
private const val HAS_UNIT = "has_unit"
private const val TREND = "trend"
private const val METER = "meter"
