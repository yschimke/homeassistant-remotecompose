package ee.schimke.ha.rc.cards

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.components.HaStateRun
import ee.schimke.ha.rc.components.MAX_STATE_RUNS
import ee.schimke.ha.rc.components.paddedStateRuns
import kotlin.time.Instant

/**
 * A text state's history as the runs a history graph's bar draws (`Heating`, then `Idle`). Unlike a
 * sparkline, which spreads its samples evenly, a bar is true to time: how long a state lasted is
 * what it says.
 */
internal object StateHistory {
  /** Whether [points] draw a bar: states that are words, at least one of them a value. */
  fun hasBar(points: List<HistoryPoint>): Boolean =
    points.none { it.state.toFloatOrNull() != null } &&
      points.any { HaLiveBindings.isAvailable(it.state) }

  /** [points] of [entity] from [start] to [end], as at most [MAX_STATE_RUNS] coloured runs. */
  fun runs(
    points: List<HistoryPoint>,
    entity: EntityState?,
    start: Instant,
    end: Instant,
  ): List<HaStateRun> {
    if (!hasBar(points)) return emptyList()
    return spans(points, start, end).map {
      HaStateRun(it.start, HaStateColor.timelineFor(entity, it.state))
    }
  }

  /** The bar bindings of [runs], under [slot]: every run the bar draws, used or not. */
  fun bindings(slot: String, runs: List<HaStateRun>): Map<String, Float> = buildMap {
    if (runs.isEmpty()) return@buildMap
    paddedStateRuns(runs).forEachIndexed { i, run ->
      put("$slot.run_start.$i", run.start)
      put("$slot.run_color.$i.r", run.color.red)
      put("$slot.run_color.$i.g", run.color.green)
      put("$slot.run_color.$i.b", run.color.blue)
      put("$slot.run_color.$i.a", run.color.alpha)
    }
  }

  /** A state from [start], a fraction of the window, until the next span's. */
  internal data class Span(val start: Float, val state: String)

  /**
   * The states of [points] across the window, repeats joined. A state from before the window holds
   * from its edge. Past [limit] spans the shortest go first, each given to the one before it: a
   * flicker is lost, never how the day went.
   */
  internal fun spans(
    points: List<HistoryPoint>,
    start: Instant,
    end: Instant,
    limit: Int = MAX_STATE_RUNS,
  ): List<Span> {
    val window = (end - start).inWholeMilliseconds.toFloat()
    if (window <= 0f) return emptyList()
    val spans = mutableListOf<Span>()
    for (point in points.sortedBy { it.ts }) {
      val at = ((point.ts - start).inWholeMilliseconds / window).coerceIn(0f, 1f)
      // Two states at one place: the later is the one that held.
      if (spans.lastOrNull()?.start == at) spans.removeAt(spans.lastIndex)
      if (spans.lastOrNull()?.state != point.state) spans += Span(at, point.state)
    }
    while (spans.size > limit) {
      val shortest =
        spans.indices.minBy { i -> (spans.getOrNull(i + 1)?.start ?: 1f) - spans[i].start }
      val removed = spans.removeAt(shortest)
      if (shortest == 0) spans[0] = spans[0].copy(start = removed.start)
      else if (spans.getOrNull(shortest)?.state == spans[shortest - 1].state)
        spans.removeAt(shortest)
    }
    return spans
  }
}
