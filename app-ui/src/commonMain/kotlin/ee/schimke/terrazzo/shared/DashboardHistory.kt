package ee.schimke.terrazzo.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardStatistics
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.ListRequests
import ee.schimke.ha.model.forCardHistoryWindow
import ee.schimke.ha.model.forecastRequests
import ee.schimke.ha.model.forecastsByEntity
import ee.schimke.ha.model.historyWindows
import ee.schimke.ha.model.listRequests
import ee.schimke.ha.model.statisticsRequests
import ee.schimke.ha.model.withLiveHistoryTail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * How often history, statistics and forecasts are asked for again; live states move each line
 * between.
 */
private val DATA_REFRESH = 5.minutes

/** How long the first fetch may hold the dashboard back before it shows without its data. */
private val FIRST_DATA_WAIT = 5.seconds

/** What a dashboard's data cards draw besides states, as last fetched. */
internal data class DashboardData(
  val history: Map<String, List<HistoryPoint>> = emptyMap(),
  val forecasts: Map<String, JsonObject> = emptyMap(),
  val statistics: Map<String, CardStatistics> = emptyMap(),
  val listItems: Map<String, JsonArray> = emptyMap(),
)

/**
 * The recorder history [dashboard]'s history graphs plot, the long-term statistics its statistics
 * cards draw, the forecasts its weather cards show and what is on its to-do lists and calendars,
 * fetched with [client] and again every [DATA_REFRESH]; the lists also when their entity changes,
 * as an item is ticked off. Null until the first fetch answers, fails or takes longer than
 * [FIRST_DATA_WAIT], so the dashboard can show those cards with data on their first frame; empty
 * for a dashboard without them. [states] gives the states in hand, for the unit each entity is
 * shown in.
 */
@Composable
internal fun rememberDashboardData(
  client: HaClient,
  dashboard: Dashboard?,
  states: () -> Map<String, EntityState> = { emptyMap() },
): DashboardData? {
  val requests =
    remember(dashboard) {
      dashboard?.let { Triple(historyWindows(it), forecastRequests(it), statisticsRequests(it)) }
    }
  val lists = remember(dashboard) { dashboard?.let(::listRequests) ?: ListRequests() }
  val latestStates by rememberUpdatedState(states)
  val data by
    produceState<DashboardData?>(null, client, requests, lists) {
      value = null
      val (windows, forecasts, statistics) = requests ?: return@produceState
      if (windows.isEmpty() && forecasts.isEmpty() && statistics.isEmpty() && lists.isEmpty()) {
        value = DashboardData()
        return@produceState
      }
      // Each history window and forecast type is its own request: one that fails keeps what it
      // last fetched, and never holds back the others.
      suspend fun fetch(previous: DashboardData?): DashboardData {
        val now = Clock.System.now()
        val history = buildMap {
          windows.entries.groupBy({ it.value }, { it.key }).forEach { (hours, ids) ->
            putAll(
              attempt { client.fetchHistory(ids, now - hours.hours, now) }
                ?: previous?.history?.filterKeys { it in ids }.orEmpty(),
            )
          }
        }
        val byType = forecasts.mapValues { (type, ids) ->
          attempt { client.fetchForecasts(ids.toList(), type) }
            ?: ids
              .mapNotNull { id ->
                (previous?.forecasts?.get(id)?.get(type) as? JsonArray)?.let { id to it }
              }
              .toMap()
        }
        val answers =
          previous?.statistics.orEmpty() +
            attempt { client.fetchCardStatistics(statistics, latestStates(), now) }.orEmpty()
        val items = previous?.listItems.orEmpty() + client.fetchListItems(lists)
        return DashboardData(history, forecastsByEntity(byType), answers, items)
      }
      if (!lists.isEmpty())
        launch {
          snapshotFlow { lists.entityIds.map { latestStates()[it] } }
            .drop(1)
            .collectLatest {
              val items = client.fetchListItems(lists)
              value = value?.let { it.copy(listItems = it.listItems + items) }
            }
        }
      var first = true
      while (true) {
        val previous = value
        val fetched =
          if (first) withTimeoutOrNull(FIRST_DATA_WAIT) { fetch(previous) } else fetch(previous)
        value = fetched ?: previous ?: DashboardData()
        first = false
        delay(DATA_REFRESH)
      }
    }
  return data
}

/** [snapshot] with [data], each history series ending at its entity's live state. */
internal fun withDashboardData(snapshot: HaSnapshot, data: DashboardData?): HaSnapshot =
  if (data == null || data == DashboardData()) snapshot
  else
    snapshot
      .copy(
        history = snapshot.history + data.history,
        forecasts = snapshot.forecasts + data.forecasts,
        listItems = snapshot.listItems + data.listItems,
        cardStatistics = snapshot.cardStatistics + data.statistics,
      )
      .withLiveHistoryTail()

/** [snapshot] for [card]: a history graph gets its own window of the dashboard's history. */
internal fun withCardHistoryWindow(
  card: CardConfig,
  snapshot: HaSnapshot,
  now: Instant = Clock.System.now(),
): HaSnapshot = snapshot.forCardHistoryWindow(card, now)

/** [block]'s result, or null when it fails; cancellation still cancels. */
private suspend fun <T> attempt(block: suspend () -> T): T? =
  try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    null
  }
