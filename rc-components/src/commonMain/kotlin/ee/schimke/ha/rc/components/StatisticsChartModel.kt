package ee.schimke.ha.rc.components

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * What a `statistics-graph` card draws: its series on shared time buckets, one value axis per unit.
 * Everything here is resolved from the recorder's answer; [RemoteHaStatisticsChart] only draws it.
 */
data class HaStatisticsChartData(
  val title: String?,
  val rangeLabel: String,
  val series: List<HaStatisticsSeries>,
  /**
   * One plot each, in order; a series names its own ([HaStatisticsSeries.axis]). A card without
   * room for them all drops the last axes, and the series on those are not [shown].
   */
  val axes: List<HaStatisticsAxis>,
  /** Bars from zero, rather than lines. */
  val bars: Boolean = false,
  /** Bars of one bucket stand on each other instead of side by side. */
  val stacked: Boolean = false,
  /** Labels under the plots, spread evenly from the first bucket to the last. */
  val timeLabels: List<String> = emptyList(),
  /** Each series' name and what it came to (off for HA's `hide_legend`). */
  val showLegend: Boolean = true,
) {
  /**
   * The series with a plot, each with its index in [series]. Bindings are named by that index, so a
   * card trimmed to its first plots still plays the values made for the whole one.
   */
  val shown: List<IndexedValue<HaStatisticsSeries>>
    get() = series.withIndex().filter { it.value.axis in axes.indices }

  val hasValues: Boolean
    get() = shown.any { it.value.hasValues }

  /**
   * Whether the card style's own chart draws this axis: one plain series with a value in every
   * bucket. A range, a gap, a value below a bar's zero line or a second series needs the shared
   * plot.
   */
  fun drawnByStyle(axis: Int): Boolean {
    val only = series.singleOrNull { it.axis == axis } ?: return false
    if (only.values.size < 2 || only.values.any { it == null }) return false
    return if (bars) only.values.all { it!! >= 0f } else only.low == null
  }
}

/** One series: a value per bucket, null where nothing was recorded. */
data class HaStatisticsSeries(
  val name: String,
  /** What it came to over the window: "856 kWh", "avg 21.5 °C · 18.7 – 23.4". */
  val summary: String,
  val color: Color,
  /** The line's points, or how far each bar reaches from zero. */
  val values: List<Float?>,
  /** The low end of each bucket's range, or of its bar's segment in a stack; null draws none. */
  val low: List<Float?>? = null,
  /** The high end of each bucket's range or segment. */
  val high: List<Float?>? = null,
  /** The index of its [HaStatisticsAxis]. */
  val axis: Int = 0,
) {
  val hasValues: Boolean
    get() = values.any { it != null }
}

/** A value axis: [min], the [span] above it, and a label per grid line from the bottom up. */
data class HaStatisticsAxis(val min: Float, val span: Float, val labels: List<String>)

/** Intervals on a value axis: five grid lines, the first at the axis's minimum. */
const val STATISTICS_AXIS_STEPS: Int = 4

private val NICE_STEPS = listOf(1.0, 1.2, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0)

/**
 * The axis [values] fit on: round grid lines, close around the values, or from zero ([fromZero])
 * for bars and meters, whose length is what is read.
 */
fun statisticsAxis(values: List<Float>, fromZero: Boolean): HaStatisticsAxis {
  var low = (values.minOrNull() ?: 0f).toDouble()
  var high = (values.maxOrNull() ?: 1f).toDouble()
  if (fromZero) {
    low = minOf(low, 0.0)
    high = maxOf(high, 0.0)
  }
  if (high - low < 1e-6) {
    // A flat line sits mid-plot rather than on an edge; no bars at all still get a scale.
    val around = maxOf(abs(high) * 0.05, 0.5)
    high += around
    if (!fromZero) low -= around
  }
  val exponent = floor(log10((high - low) / STATISTICS_AXIS_STEPS)).toInt()
  val (step, min) =
    (exponent..exponent + 2).firstNotNullOf { e ->
      val scale = 10.0.pow(e)
      NICE_STEPS.map { it * scale }
        .firstNotNullOfOrNull { step ->
          val from = floor(low / step + 1e-9) * step
          if (from + STATISTICS_AXIS_STEPS * step >= high - step * 1e-6) step to from else null
        }
    }
  return HaStatisticsAxis(
    min = min.toFloat(),
    span = (step * STATISTICS_AXIS_STEPS).toFloat(),
    labels = (0..STATISTICS_AXIS_STEPS).map { axisNumber(min + step * it, step) },
  )
}

/** A grid line's value, with the decimals its [step] needs and thousands as "k". */
private fun axisNumber(value: Double, step: Double): String {
  val (unit, suffix) =
    when {
      step >= 500_000 -> 1_000_000.0 to "M"
      step >= 500 -> 1_000.0 to "k"
      else -> 1.0 to ""
    }
  if (abs(value) < step / 2) return "0"
  val shown = step / unit
  val decimals =
    (0..6).first { d ->
      val scaled = shown * 10.0.pow(d)
      abs(scaled - kotlin.math.round(scaled)) < 1e-6 * maxOf(1.0, scaled) || d == 6
    }
  return fixed(value / unit, decimals) + suffix
}

private fun fixed(value: Double, decimals: Int): String {
  val scale = 10.0.pow(decimals)
  val scaled = kotlin.math.round(abs(value) * scale).toLong()
  val sign = if (value < 0 && scaled != 0L) "-" else ""
  if (decimals == 0) return "$sign$scaled"
  val whole = scaled / scale.toLong()
  return "$sign$whole.${(scaled % scale.toLong()).toString().padStart(decimals, '0')}"
}

/**
 * [series] stood on each other, bucket by bucket: positive values up from zero and negative ones
 * down, each segment's ends in [HaStatisticsSeries.low] and [HaStatisticsSeries.high]. Stack one
 * axis's series at a time.
 */
fun stackedSeries(series: List<HaStatisticsSeries>): List<HaStatisticsSeries> {
  val buckets = series.maxOfOrNull { it.values.size } ?: 0
  val up = FloatArray(buckets)
  val down = FloatArray(buckets)
  return series.map { s ->
    val ends =
      List(buckets) { i ->
        val v = s.values.getOrNull(i) ?: return@List null
        val from = if (v < 0f) down[i] else up[i]
        (if (v < 0f) down else up)[i] = from + v
        minOf(from, from + v) to maxOf(from, from + v)
      }
    s.copy(low = ends.map { it?.first }, high = ends.map { it?.second })
  }
}

/** The named texts and numbers a template of [data]'s chart plays, without the `card.` prefix. */
class StatisticsChartBindings(val strings: Map<String, String>, val floats: Map<String, Float>)

/** The values [RemoteHaStatisticsChart] binds, by the names it binds them to. */
fun statisticsChartBindings(data: HaStatisticsChartData): StatisticsChartBindings =
  StatisticsChartBindings(
    strings =
      buildMap {
        data.title?.let { put("title", it) }
        put("range", data.rangeLabel)
        data.timeLabels.forEachIndexed { i, label -> put("time$i", label) }
        data.axes.forEachIndexed { a, axis ->
          axis.labels.forEachIndexed { i, label -> put("axis$a.l$i", label) }
        }
        data.series.forEachIndexed { k, series ->
          put("s$k.name", series.name)
          put("s$k.summary", series.summary)
        }
      },
    floats =
      buildMap {
        data.axes.forEachIndexed { a, axis ->
          put("axis$a.min", axis.min)
          put("axis$a.span", axis.span)
        }
        data.series.forEachIndexed { k, series ->
          fun put(field: String, values: List<Float?>?) = values?.forEachIndexed { i, v ->
            if (v != null) put("s$k.$field$i", v)
          }
          put("v", series.values)
          put("lo", series.low)
          put("hi", series.high)
        }
      },
  )
