package ee.schimke.ha.model

import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/*
 * What a `statistic` or `statistics-graph` card asks Home Assistant's recorder for, and the answer
 * its converter draws. Two cards can show the same entity over different windows, so an answer is
 * kept per request ([HaSnapshot.cardStatistics], by [StatisticsRequest.key]) rather than per entity:
 * a host loads what [statisticsRequests] lists, and each converter finds its own card's answer
 * wherever the card sits, nested in a stack or not.
 */

/** Home Assistant's `statistics-graph` default window. */
const val DEFAULT_STATISTICS_DAYS: Int = 30

/** Ten years: a bound on what one card can ask the recorder for. */
private const val MAX_STATISTICS_DAYS: Int = 3660

/**
 * The most points a chart draws. A longer window at a finer period (hours over a month) is merged
 * into even groups ([cardStatistics]), since a phone has no room for more.
 */
const val MAX_STATISTICS_BUCKETS: Int = 62

/** The length of one recorder statistic, by the name its API uses. */
@Serializable
enum class StatisticsPeriod(val id: String, internal val length: Duration) {
  FiveMinutes("5minute", 5.minutes),
  Hour("hour", 1.hours),
  Day("day", 1.days),
  Week("week", 7.days),
  Month("month", 30.days);

  companion object {
    fun of(id: String?): StatisticsPeriod? = entries.firstOrNull { it.id == id }
  }
}

/** The time a card covers, before "now" is known. */
@Serializable
sealed interface StatisticsSpan {
  /** The last [days] days: a statistics graph's `days_to_show`. */
  @Serializable data class LastDays(val days: Int) : StatisticsSpan

  /**
   * A calendar `hour`, `day`, `week`, `month` or `year`, [offset] whole ones from the current one.
   * A week starts on [firstWeekday] (`mon` to `sun`); null is Home Assistant's default, Monday.
   */
  @Serializable
  data class Calendar(val unit: String, val offset: Int = 0, val firstWeekday: String? = null) :
    StatisticsSpan

  /** The [seconds] ending [offsetSeconds] from now (negative is earlier). */
  @Serializable data class Rolling(val seconds: Long, val offsetSeconds: Long = 0) : StatisticsSpan

  /**
   * From [start] to [end], as the config writes them: ISO dates or date-times. Either can be
   * missing: the total then covers everything recorded on that side.
   */
  @Serializable
  data class Fixed(val start: String?, val end: String?) : StatisticsSpan {
    fun startIn(zone: TimeZone): Instant? = start?.let { instantIn(it, zone) }

    fun endIn(zone: TimeZone): Instant? = end?.let { instantIn(it, zone) }
  }
}

/** One card's question to the recorder. */
@Serializable
data class StatisticsRequest(
  val ids: List<String>,
  val span: StatisticsSpan,
  /** The configured period; null picks one that suits the span ([periodFor]). */
  val period: StatisticsPeriod? = null,
  /** A line keeps finer detail than bars, which need room each. */
  val bars: Boolean = false,
  /** The unit a graph converts to, for the statistics it can convert. */
  val unit: String? = null,
  /** Whether the card shows one aggregate over the whole span (a `statistic` card). */
  val total: Boolean = false,
) {
  /** Identifies the request, whatever the time: the key of its answer. */
  val key: String
    get() =
      listOf(ids.joinToString(","), "$span", period?.id ?: "auto", "$bars", unit ?: "", "$total")
        .joinToString("|")

  /**
   * When the card's window starts and ends at [now], in the home's [zone]. A fixed span without a
   * start draws its last [DEFAULT_STATISTICS_DAYS] days.
   */
  fun window(now: Instant, zone: TimeZone): ClosedRange<Instant> =
    when (span) {
      is StatisticsSpan.LastDays -> (now - span.days.days)..now
      is StatisticsSpan.Calendar -> calendarWindow(span, now, zone)
      is StatisticsSpan.Rolling -> {
        val end = now + span.offsetSeconds.seconds
        (end - span.seconds.seconds)..end
      }
      is StatisticsSpan.Fixed -> {
        val end = span.endIn(zone) ?: now
        val start = span.startIn(zone) ?: (end - DEFAULT_STATISTICS_DAYS.days)
        minOf(start, end)..end
      }
    }

  /** The recorder period to read over [window]: the configured one, else one that suits it. */
  fun periodFor(window: ClosedRange<Instant>): StatisticsPeriod {
    period?.let {
      return it
    }
    val length = window.endInclusive - window.start
    return when {
      length <= 3.hours -> StatisticsPeriod.FiveMinutes
      length <= (if (bars || total) 2.days else 10.days) -> StatisticsPeriod.Hour
      length <= 62.days -> StatisticsPeriod.Day
      length <= 190.days -> StatisticsPeriod.Week
      else -> StatisticsPeriod.Month
    }
  }
}

/** What Home Assistant says a statistic is, from `recorder/get_statistics_metadata`. */
@Serializable
data class StatisticInfo(
  val name: String? = null,
  /** The unit of the answer's numbers. */
  val unit: String? = null,
  /** A meter that counts up (energy used), read by its change; otherwise a measurement. */
  val counts: Boolean = false,
)

/** The recorder's answer to one [StatisticsRequest], on one shared time grid. */
@Serializable
data class CardStatistics(
  val period: StatisticsPeriod,
  /** How many of [period] each bucket holds: more than one when a long window was merged. */
  val step: Int = 1,
  /** The start of each bucket, in order. */
  val starts: List<Instant> = emptyList(),
  /** Each statistic's value in each of [starts]' buckets; null where nothing was recorded. */
  val buckets: Map<String, List<StatisticPoint?>> = emptyMap(),
  val info: Map<String, StatisticInfo> = emptyMap(),
  /** The aggregate over the whole span, when the request asked for one. */
  val total: StatisticPoint? = null,
  /** The zone [starts] are read in. */
  val timeZone: String = "UTC",
)

/** The requests of [dashboard]'s statistics cards, nested ones included, each once. */
fun statisticsRequests(dashboard: Dashboard): List<StatisticsRequest> {
  val requests = LinkedHashSet<StatisticsRequest>()
  dashboard.forEachCardConfig { raw -> statisticsRequest(raw)?.let(requests::add) }
  return requests.toList()
}

/** What the card configured by [raw] asks the recorder for; null for any other card. */
fun statisticsRequest(raw: JsonObject): StatisticsRequest? =
  when (raw.text("type")) {
    CardTypes.STATISTICS_GRAPH -> {
      val ids = raw.entityIds().distinct()
      if (ids.isEmpty()) null
      else
        StatisticsRequest(
          ids = ids,
          span =
            if (raw.flag("energy_date_selection")) ENERGY_SPAN
            else
              StatisticsSpan.LastDays(
                (raw["days_to_show"] as? JsonPrimitive)
                  ?.doubleOrNull
                  ?.toInt()
                  ?.coerceIn(1, MAX_STATISTICS_DAYS) ?: DEFAULT_STATISTICS_DAYS,
              ),
          period = StatisticsPeriod.of(raw.text("period")),
          bars = raw.text("chart_type").orEmpty().startsWith("bar"),
          unit = raw.text("unit"),
        )
    }
    CardTypes.STATISTIC ->
      raw.text("entity")?.let {
        StatisticsRequest(ids = listOf(it), span = statisticSpan(raw), total = true)
      }
    else -> null
  }

/**
 * A card that follows the energy dashboard's date picker shows today, the picker's own default:
 * there is no picker outside that dashboard.
 */
private val ENERGY_SPAN = StatisticsSpan.Calendar("day")

private fun statisticSpan(raw: JsonObject): StatisticsSpan {
  if (raw.flag("energy_date_selection")) return ENERGY_SPAN
  val period = raw["period"]
  if (period is JsonPrimitive) {
    val name = period.contentOrNull
    return if (name in CALENDAR_UNITS) StatisticsSpan.Calendar(name!!) else ENERGY_SPAN
  }
  val config = period as? JsonObject ?: return StatisticsSpan.Calendar("month")
  (config["calendar"] as? JsonObject)?.let { calendar ->
    val unit = calendar.text("period")?.takeIf { it in CALENDAR_UNITS } ?: "month"
    return StatisticsSpan.Calendar(
      unit,
      offset = (calendar["offset"] as? JsonPrimitive)?.intOrNull ?: 0,
      firstWeekday = calendar.text("first_weekday")?.takeIf { unit == "week" && it in WEEKDAYS },
    )
  }
  (config["rolling_window"] as? JsonObject)?.let { window ->
    val seconds = window["duration"].durationSeconds()
    if (seconds > 0) return StatisticsSpan.Rolling(seconds, window["offset"].durationSeconds())
  }
  (config["fixed_period"] as? JsonObject)?.let { fixed ->
    return StatisticsSpan.Fixed(
      fixed.text("start") ?: fixed.text("start_time"),
      fixed.text("end") ?: fixed.text("end_time"),
    )
  }
  return StatisticsSpan.Calendar("month")
}

private val WEEKDAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

private val CALENDAR_UNITS = setOf("hour", "day", "week", "month", "year")

/** A duration as Home Assistant writes one: `{days: 7}`, seconds, or `HH:MM[:SS]`. */
private fun kotlinx.serialization.json.JsonElement?.durationSeconds(): Long =
  when (this) {
    is JsonObject ->
      entries
        .sumOf { (unit, value) ->
          val amount = (value as? JsonPrimitive)?.doubleOrNull ?: 0.0
          amount *
            when (unit) {
              "weeks" -> 604_800
              "days" -> 86_400
              "hours" -> 3_600
              "minutes" -> 60
              "seconds" -> 1
              else -> 0
            }
        }
        .toLong()
    is JsonPrimitive -> doubleOrNull?.toLong() ?: clockSeconds(contentOrNull.orEmpty())
    else -> 0
  }

private fun clockSeconds(text: String): Long {
  val parts = text.trim().removePrefix("-").split(':').map { it.toLongOrNull() ?: return 0 }
  if (parts.size !in 2..3) return 0
  val seconds = parts[0] * 3_600 + parts[1] * 60 + (parts.getOrNull(2) ?: 0)
  return if (text.trim().startsWith('-')) -seconds else seconds
}

/**
 * [recorded] (each statistic's points, as the recorder returned them) as [request]'s answer: on one
 * time grid over [window], so every statistic lines up and a gap stays a gap, merged into even
 * groups while there are more than [MAX_STATISTICS_BUCKETS]. Without the recorder's own [total], a
 * request for one gets it from the points as recorded, where each reading counts the same.
 */
fun cardStatistics(
  request: StatisticsRequest,
  window: ClosedRange<Instant>,
  recorded: Map<String, List<StatisticPoint>>,
  info: Map<String, StatisticInfo> = emptyMap(),
  total: StatisticPoint? = null,
  zone: TimeZone,
): CardStatistics {
  val period = request.periodFor(window)
  val step =
    period.steps().firstOrNull { step ->
      (window.endInclusive - window.start) / (period.length * step) <= MAX_STATISTICS_BUCKETS
    } ?: period.steps().last()
  val starts = bucketStarts(window, period, step, zone)
  return CardStatistics(
    period = period,
    step = step,
    starts = starts,
    buckets =
      request.ids.associateWith { id ->
        val grouped = arrayOfNulls<MutableList<StatisticPoint>>(starts.size)
        for (point in recorded[id].orEmpty()) {
          // A host may hand over more than it was asked for, such as a saved history file.
          if (point.start >= window.endInclusive) continue
          val i = starts.indexOfLast { it <= point.start }
          if (i < 0) continue
          (grouped[i] ?: mutableListOf<StatisticPoint>().also { grouped[i] = it }) += point
        }
        grouped.map { it?.merged() }
      },
    info = info.filterKeys { it in request.ids },
    total = total ?: if (request.total) recorded.totalOf(request.ids.first(), window) else null,
    timeZone = zone.id,
  )
}

/** The group sizes a long window of this period merges into, each a whole part of the next unit. */
private fun StatisticsPeriod.steps(): List<Int> =
  when (this) {
    StatisticsPeriod.FiveMinutes -> listOf(1, 2, 3, 6, 12, 36, 72, 144, 288)
    StatisticsPeriod.Hour -> listOf(1, 2, 3, 4, 6, 12, 24, 48, 96, 168, 336)
    StatisticsPeriod.Day -> listOf(1, 2, 7, 14, 28, 56, 112)
    StatisticsPeriod.Week -> listOf(1, 2, 4, 13, 26)
    StatisticsPeriod.Month -> listOf(1, 3, 6)
  }

private fun Map<String, List<StatisticPoint>>.totalOf(
  id: String,
  window: ClosedRange<Instant>,
): StatisticPoint? =
  this[id]
    .orEmpty()
    .filter { it.start >= window.start && it.start < window.endInclusive }
    .takeIf { it.isNotEmpty() }
    ?.merged()
    // A running total isn't what the window came to.
    ?.copy(sum = null)

private fun List<StatisticPoint>.merged(): StatisticPoint {
  if (size == 1) return first()
  fun values(of: (StatisticPoint) -> Double?) = mapNotNull(of)
  return StatisticPoint(
    start = first().start,
    mean = values { it.mean }.takeIf { it.isNotEmpty() }?.average(),
    min = values { it.min }.minOrNull(),
    max = values { it.max }.maxOrNull(),
    sum = values { it.sum }.lastOrNull(),
    state = values { it.state }.lastOrNull(),
    change = values { it.change }.takeIf { it.isNotEmpty() }?.sum(),
  )
}

/** The bucket starts from the one [window] opens in up to its end, on [zone]'s calendar. */
private fun bucketStarts(
  window: ClosedRange<Instant>,
  period: StatisticsPeriod,
  step: Int,
  zone: TimeZone,
): List<Instant> {
  val first = window.start.toLocalDateTime(zone).date
  if (period < StatisticsPeriod.Day) {
    // From midnight, so a group of hours starts at the same hours every day.
    val group = period.length * step
    val midnight = first.atStartOfDayIn(zone)
    val skipped = ((window.start - midnight) / group).toLong()
    return generateSequence(midnight + group * skipped.toInt()) { it + group }
      .takeWhile { it < window.endInclusive }
      .toList()
  }
  val (from, unit) =
    when (period) {
      StatisticsPeriod.Week ->
        first.minus(first.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY) to DateTimeUnit.WEEK
      StatisticsPeriod.Month -> LocalDate(first.year, first.month, 1) to DateTimeUnit.MONTH
      else -> first to DateTimeUnit.DAY
    }
  return generateSequence(0) { it + 1 }
    .map { from.plus(it * step, unit).atStartOfDayIn(zone) }
    .takeWhile { it < window.endInclusive }
    .toList()
}

private fun calendarWindow(
  span: StatisticsSpan.Calendar,
  now: Instant,
  zone: TimeZone,
): ClosedRange<Instant> {
  val local = now.toLocalDateTime(zone)
  if (span.unit == "hour") {
    val start =
      LocalDateTime(local.date, kotlinx.datetime.LocalTime(local.hour, 0)).toInstant(zone) +
        span.offset.hours
    return start..minOf(start + 1.hours, maxOf(now, start))
  }
  val today = local.date
  val (current, unit) =
    when (span.unit) {
      "week" -> {
        val first = WEEKDAYS.indexOf(span.firstWeekday).coerceAtLeast(0)
        val since = (today.dayOfWeek.isoDayNumber - 1 - first).mod(7)
        today.minus(since, DateTimeUnit.DAY) to DateTimeUnit.WEEK
      }
      "month" -> LocalDate(today.year, today.month, 1) to DateTimeUnit.MONTH
      "year" -> LocalDate(today.year, 1, 1) to DateTimeUnit.YEAR
      else -> today to DateTimeUnit.DAY
    }
  val start = current.plus(span.offset, unit).atStartOfDayIn(zone)
  val end = current.plus(span.offset + 1, unit).atStartOfDayIn(zone)
  // The current period ends now, not at its last day: nothing is recorded beyond.
  return start..(if (now in start..end) now else end)
}

private fun instantIn(text: String, zone: TimeZone): Instant? =
  Instant.parseOrNull(text)
    ?: runCatching { LocalDateTime.parse(text.replace(' ', 'T')).toInstant(zone) }.getOrNull()
    ?: runCatching { LocalDate.parse(text).atStartOfDayIn(zone) }.getOrNull()

/**
 * The answer to [request] in this snapshot: the one a host loaded for it, else one made of the
 * plain per-entity [HaSnapshot.statistics]; null when neither has anything.
 */
fun HaSnapshot.statisticsFor(request: StatisticsRequest): CardStatistics? {
  cardStatistics[request.key]?.let {
    return it
  }
  val points = request.ids.associateWith { statistics[it].orEmpty() }
  val starts = points.values.flatten().map { it.start }.distinct().sorted()
  if (starts.isEmpty()) return null
  return CardStatistics(
    period = request.period ?: StatisticsPeriod.Hour,
    starts = starts,
    buckets =
      points.mapValues { (_, of) ->
        val byStart = of.associateBy { it.start }
        starts.map(byStart::get)
      },
  )
}

/** What a chart of [request] covers and how finely, e.g. "Last 30 days · by day". */
fun statisticsRangeLabel(request: StatisticsRequest, answer: CardStatistics?): String {
  val span = request.span.label()
  val by = answer?.let { bucketLabel(it.period, it.step) } ?: return span
  return "$span · $by"
}

private fun bucketLabel(period: StatisticsPeriod, step: Int): String =
  when (period) {
    StatisticsPeriod.FiveMinutes -> if (step == 12) "by hour" else everyMinutes(5 * step)
    StatisticsPeriod.Hour -> by("hour", step, whole = 24, wholeName = "day")
    StatisticsPeriod.Day -> by("day", step, whole = 7, wholeName = "week")
    StatisticsPeriod.Week -> by("week", step)
    StatisticsPeriod.Month -> by("month", step, whole = 3, wholeName = "quarter")
  }

private fun everyMinutes(minutes: Int): String =
  if (minutes % 60 == 0) "every ${minutes / 60} hours" else "every $minutes minutes"

private fun by(unit: String, step: Int, whole: Int = 0, wholeName: String = ""): String =
  when (step) {
    1 -> "by $unit"
    whole -> "by $wholeName"
    else -> "every $step ${unit}s"
  }

/** "This month", "Yesterday", "Last 7 days", "3 months ago". */
fun StatisticsSpan.label(): String =
  when (this) {
    is StatisticsSpan.LastDays -> if (days == 1) "Last 24 hours" else "Last $days days"
    is StatisticsSpan.Calendar ->
      when {
        unit == "day" && offset == 0 -> "Today"
        unit == "day" && offset == -1 -> "Yesterday"
        offset == 0 -> "This $unit"
        offset == -1 -> "Last $unit"
        offset < 0 -> "${-offset} ${unit}s ago"
        offset == 1 -> "Next $unit"
        else -> "In $offset ${unit}s"
      }
    is StatisticsSpan.Rolling -> {
      val length = lengthLabel(seconds)
      if (abs(offsetSeconds) < 60) "Last $length"
      else "$length, ${lengthLabel(abs(offsetSeconds))} ago"
    }
    is StatisticsSpan.Fixed -> {
      val from = start?.take(10)?.let(::dateLabel)
      val to = end?.take(10)?.let(::dateLabel)
      when {
        from != null && to != null -> "$from – $to"
        from != null -> "Since $from"
        to != null -> "Until $to"
        else -> "All time"
      }
    }
  }

private fun lengthLabel(seconds: Long): String {
  val (count, unit) =
    when {
      seconds % 86_400 == 0L && seconds > 86_400 -> seconds / 86_400 to "day"
      seconds % 3_600 == 0L -> seconds / 3_600 to "hour"
      seconds >= 60 -> seconds / 60 to "minute"
      else -> seconds to "second"
    }
  return if (count == 1L) "1 $unit" else "$count ${unit}s"
}

private fun dateLabel(iso: String): String? = runCatching {
  LocalDate.parse(iso)
}
  .getOrNull()
  ?.let { "${it.day} ${monthName(it)} ${it.year}" }

/** The label of the bucket at [index] on a time axis: a time, a day or a month. */
fun CardStatistics.axisLabel(index: Int): String {
  val start = starts.getOrNull(index) ?: return ""
  val zone = runCatching { TimeZone.of(timeZone) }.getOrDefault(TimeZone.UTC)
  val at = start.toLocalDateTime(zone)
  val length = starts.last() - starts.first()
  return when {
    period == StatisticsPeriod.Month -> "${monthName(at.date)} ${at.year}"
    period < StatisticsPeriod.Day && length < 2.days -> "${at.hour.two()}:${at.minute.two()}"
    else -> "${at.day} ${monthName(at.date)}"
  }
}

private fun Int.two(): String = toString().padStart(2, '0')

private fun monthName(date: LocalDate): String =
  listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[
    date.month.number - 1]

private fun JsonObject.text(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.flag(key: String): Boolean =
  (this[key] as? JsonPrimitive)?.booleanOrNull == true

private fun JsonObject.entityIds(): List<String> =
  (this["entities"] as? JsonArray).orEmpty().mapNotNull { row ->
    when (row) {
      is JsonPrimitive -> row.contentOrNull
      is JsonObject -> row.text("entity")
      else -> null
    }
  }
