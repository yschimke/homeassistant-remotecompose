package ee.schimke.terrazzo.core.session

import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.ListRequests
import ee.schimke.ha.model.listRequests
import ee.schimke.ha.model.withLiveHistoryTail
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonArray

/**
 * [this] — the snapshot a dashboard was loaded with — moved onto the entity states of [live]. Keeps
 * what a `state_changed` feed doesn't carry (history, statistics, forecasts, themes, locale), and
 * the device registry when [live] has none; each history series ends at its entity's live state, so
 * a history graph's line keeps moving between loads.
 */
fun HaSnapshot.withLiveStates(live: HaSnapshot): HaSnapshot =
  copy(states = live.states, devices = live.devices.ifEmpty { devices }).withLiveHistoryTail()

/**
 * The snapshot a dashboard loaded with [loaded] should show as [HaSession.liveStates] changes:
 * [loaded] merged with each live snapshot ([withLiveStates]), emitted only when it differs from
 * what was last shown. Cards then pick the change up through their named bindings or
 * `dataSignature` re-encode (docs/architecture/live-card-updates.md). Never completes; a session
 * without a live feed never emits.
 *
 * With the [dashboard] shown, what is on its to-do lists and calendars is read again whenever one
 * of those entities changes (an item ticked off, an event starting) and every [LIST_REFRESH], since
 * a new event changes no state.
 */
fun HaSession.liveDashboardSnapshots(
  loaded: HaSnapshot,
  dashboard: Dashboard? = null,
): Flow<HaSnapshot> = flow {
  val requests = dashboard?.let(::listRequests) ?: ListRequests()
  var shown = loaded
  combine(liveStates, liveListItems(loaded, requests)) { live, items ->
      live?.let { loaded.copy(listItems = items).withLiveStates(it) }
    }
    .collect { next ->
      if (next != null && next != shown) {
        shown = next
        emit(next)
      }
    }
}

/**
 * [loaded]'s list items, then [requests]' as they change. One that can't be read stays as it was.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun HaSession.liveListItems(
  loaded: HaSnapshot,
  requests: ListRequests,
): Flow<Map<String, JsonArray>> = flow {
  var items = loaded.listItems
  emit(items)
  if (requests.isEmpty()) return@flow
  suspend fun FlowCollector<Map<String, JsonArray>>.read() {
    val fresh = items + loadListItems(requests)
    if (fresh != items) {
      items = fresh
      emit(fresh)
    }
  }
  var seen = requests.entityIds.map { loaded.states[it] }
  emitAll(
    liveStates
      .filterNotNull()
      .map { live -> requests.entityIds.map { live.states[it] } }
      .distinctUntilChanged()
      .transformLatest { states ->
        if (states != seen) {
          read()
          seen = states
        }
        while (true) {
          delay(LIST_REFRESH)
          read()
        }
      },
  )
}

/** How often a dashboard's to-do lists and calendars are read again without a change of state. */
private val LIST_REFRESH = 15.minutes
