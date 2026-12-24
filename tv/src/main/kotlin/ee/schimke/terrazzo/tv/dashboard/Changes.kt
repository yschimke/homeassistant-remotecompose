package ee.schimke.terrazzo.tv.dashboard

import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.formatState
import kotlin.time.Instant

/** An entity turning to [state], in the words its card uses, [at] a time. */
internal data class Change(val name: String, val state: String, val at: Instant)

/** Whether [points] are numbers a chart can draw, rather than states like "on" or "open". */
internal fun isReadings(points: List<HistoryPoint>): Boolean =
  points.count { it.state.toFloatOrNull() != null } > 1

/**
 * The newest changes in [history], up to the states in [snapshot]. A period's first point is where
 * it began, not a change, and an entity dropping off the network and coming back is none either.
 */
internal fun recentChanges(
  history: Map<String, List<HistoryPoint>>,
  snapshot: HaSnapshot,
): List<Change> =
  history
    .flatMap { (id, points) ->
      val entity = snapshot.states[id] ?: return@flatMap emptyList()
      val now = entity.lastChanged?.let { HistoryPoint(it, entity.state) }
      (points + listOfNotNull(now))
        .filterNot { it.state in ABSENT }
        .sortedBy { it.ts }
        .zipWithNext()
        .filter { (before, after) ->
          before.state != after.state && after.state.toFloatOrNull() == null
        }
        .map { (_, after) ->
          Change(
            snapshot.nameOf(id),
            formatState(entity.copy(state = after.state), snapshot),
            after.ts,
          )
        }
    }
    .sortedByDescending { it.at }
    .take(MAX_CHANGES)

private val ABSENT = setOf("unavailable", "unknown")
private const val MAX_CHANGES = 5
