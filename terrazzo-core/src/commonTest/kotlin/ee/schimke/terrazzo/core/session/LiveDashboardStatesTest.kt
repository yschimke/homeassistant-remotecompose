package ee.schimke.terrazzo.core.session

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.ListRequests
import ee.schimke.ha.model.View
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

val LiveDashboardStatesTest by testSuite {
  test("live states replace entity states and keep what the feed does not carry") {
    val live = HaSnapshot(states = states("light.kitchen" to "on"))

    val merged = loaded.withLiveStates(live)

    assertEquals(states("light.kitchen" to "on"), merged.states)
    assertEquals(history, merged.history)
    assertEquals(device, merged.devices)
  }

  test("live devices win when the feed has them") {
    val fresh = mapOf("light.kitchen" to DeviceInfo(integration = "zha"))

    assertEquals(fresh, loaded.withLiveStates(HaSnapshot(devices = fresh)).devices)
  }

  test("follows each state change and skips gaps and repeats") {
    testScope.run {
      val session = FakeLiveSession()
      val shown = mutableListOf<HaSnapshot>()
      val job = launch { session.liveDashboardSnapshots(loaded).collect { shown += it } }
      runCurrent()
      assertEquals(emptyList(), shown, "no live feed yet: keep the loaded snapshot")

      // The connection's first full fetch matches what was loaded: nothing to redraw.
      session.live.value = HaSnapshot(states = loaded.states)
      runCurrent()
      assertEquals(emptyList(), shown)

      // A `state_changed` event turns the light on.
      session.live.value =
        HaSnapshot(states = states("light.kitchen" to "on", "sensor.power" to "1"))
      runCurrent()
      // Reconnecting: the feed goes quiet, then a fresh connection re-arms it.
      session.live.value = null
      runCurrent()
      session.live.value =
        HaSnapshot(states = states("light.kitchen" to "on", "sensor.power" to "1"))
      runCurrent()
      // Back to exactly the loaded states: still a change from what's shown.
      session.live.value = HaSnapshot(states = loaded.states)
      runCurrent()

      assertEquals(listOf("on", "off"), shown.map { it.states.getValue("light.kitchen").state })
      shown.forEach { assertEquals(history, it.history) }
      job.cancel()
    }
  }
}

/**
 * The dashboard's to-do list is read again when it changes, and keeps what it had when it can't.
 */
val LiveListItemsTest by testSuite {
  test("a changed list is read again") {
    testScope.run {
      val session = FakeLiveSession()
      val start = HaSnapshot(states = states("todo.shopping" to "2"), listItems = list("milk"))
      val shown = mutableListOf<HaSnapshot>()
      val job = launch { session.liveDashboardSnapshots(start, board).collect { shown += it } }
      session.live.value = HaSnapshot(states = start.states)
      runCurrent()
      assertEquals(0, session.reads, "nothing changed since the dashboard loaded")

      session.items = list("bread")
      session.live.value = HaSnapshot(states = states("todo.shopping" to "1"))
      runCurrent()
      assertEquals(1, session.reads)
      assertEquals(list("bread"), shown.last().listItems)

      // A light turning on is no reason to ask for the list.
      session.live.value =
        HaSnapshot(states = states("todo.shopping" to "1", "light.kitchen" to "on"))
      runCurrent()
      assertEquals(1, session.reads)

      session.items = emptyMap()
      session.live.value = HaSnapshot(states = states("todo.shopping" to "0"))
      runCurrent()
      assertEquals(2, session.reads)
      assertEquals(list("bread"), shown.last().listItems, "an answer that didn't come")
      job.cancel()
    }
  }

  test("a list is read again as time passes") {
    testScope.run {
      val session = FakeLiveSession()
      val start = HaSnapshot(states = states("todo.shopping" to "2"), listItems = list("milk"))
      val shown = mutableListOf<HaSnapshot>()
      val job = launch { session.liveDashboardSnapshots(start, board).collect { shown += it } }
      session.live.value = HaSnapshot(states = start.states)
      session.items = list("eggs")
      advanceTimeBy(16.minutes)
      assertEquals(list("eggs"), shown.last().listItems)
      job.cancel()
    }
  }
}

private fun list(item: String) = mapOf("todo.shopping" to JsonArray(listOf(JsonPrimitive(item))))

private val board =
  Dashboard(
    views =
      listOf(
        View(
          cards =
            listOf(
              CardConfig(
                "todo-list",
                JsonObject(
                  mapOf(
                    "type" to JsonPrimitive("todo-list"),
                    "entity" to JsonPrimitive("todo.shopping"),
                  ),
                ),
              ),
            ),
        ),
      ),
  )

private class FakeLiveSession : HaSession {
  var items: Map<String, JsonArray> = emptyMap()
  var reads = 0

  override suspend fun loadListItems(requests: ListRequests): Map<String, JsonArray> {
    reads++
    return items
  }

  val live = MutableStateFlow<HaSnapshot?>(null)
  override val liveStates: StateFlow<HaSnapshot?> = live
  override val baseUrl = "http://ha.test"
  override val connectionStatus = MutableStateFlow(SessionConnectionStatus.Connected)

  override suspend fun connect() {}

  override suspend fun listDashboards(): List<DashboardSummary> = emptyList()

  override suspend fun loadDashboard(urlPath: String?): Pair<Dashboard, HaSnapshot> =
    error("unused")

  override suspend fun close() {}
}

private fun states(vararg pairs: Pair<String, String>) = pairs.associate { (id, state) ->
  id to EntityState(id, state)
}

private val history =
  mapOf("sensor.power" to listOf(HistoryPoint(Instant.fromEpochSeconds(0), "1")))

private val device = mapOf("light.kitchen" to DeviceInfo(integration = "hue"))

private val loaded =
  HaSnapshot(
    states = states("light.kitchen" to "off", "sensor.power" to "1"),
    history = history,
    devices = device,
  )
