package ee.schimke.terrazzo.core.session

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.cache.OfflineCacheStorage
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.View
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The contract under test:
 * - First successful live fetch is mirrored to the cache.
 * - Subsequent failures fall back to the cached value silently.
 * - First-ever fetch with no cache propagates the failure so [DashboardListState] can show an error
 *   screen.
 */
val CachedHaSessionTest by testSuite {
  test("list dashboards persists then falls back on failure") {
    val cache = storage()
    var failNext = false
    val delegate =
      FakeSession(
        baseUrl = baseUrl,
        listProvider = { if (failNext) error("network down") else sampleSummary },
      )
    val session = CachedHaSession(delegate, cache)

    // First call: live succeeds, cache populated.
    assertEquals(sampleSummary, session.listDashboards())
    assertEquals(sampleSummary, cache.dashboards(baseUrl))

    // Live fails — cached value returned, no exception.
    failNext = true
    assertEquals(sampleSummary, session.listDashboards())
  }

  test("load dashboard keeps cached devices and unit when a live read lacks them") {
    val cache = storage()
    val devices = mapOf("sw.x" to ee.schimke.ha.design.DeviceInfo(manufacturer = "Acme"))
    val full = sampleSnapshot.copy(devices = devices, temperatureUnit = "°F")
    var live = full
    val session =
      CachedHaSession(
        FakeSession(baseUrl = baseUrl, loadProvider = { sampleDashboard to live }),
        cache,
      )
    session.loadDashboard(null)

    // The registries and get_config are best effort: a read that missed them keeps the cached ones.
    live = sampleSnapshot
    val (_, merged) = session.loadDashboard(null)
    assertEquals(devices, merged.devices)
    assertEquals("°F", merged.temperatureUnit)
    assertEquals(full, cache.snapshot(baseUrl, null))
  }

  test("fetch history persists then falls back on failure") {
    val cache = storage()
    val points =
      mapOf(
        "sensor.t" to
          listOf(ee.schimke.ha.model.HistoryPoint(kotlin.time.Instant.fromEpochSeconds(0), "21")),
      )
    var offline = false
    val session =
      CachedHaSession(
        FakeSession(
          baseUrl = baseUrl,
          historyProvider = { _, _ -> if (offline) error("offline") else points },
        ),
        cache,
      )
    assertEquals(points, session.fetchHistory(listOf("sensor.t"), 24))

    offline = true
    assertEquals(points, session.fetchHistory(listOf("sensor.t"), 24))
    // Another window was never read: nothing to fall back on.
    assertFailsWith<IllegalStateException> { session.fetchHistory(listOf("sensor.t"), 48) }
  }

  test("a cache only session draws the cached history") {
    val cache = storage()
    val points =
      mapOf(
        "sensor.t" to
          listOf(ee.schimke.ha.model.HistoryPoint(kotlin.time.Instant.fromEpochSeconds(0), "21")),
      )
    cache.putHistory(baseUrl, listOf("sensor.t"), 24, points)

    // An offline cold start's session: its stub has no recorder, and must not answer "none".
    assertEquals(
      points,
      CachedHaSession.cacheOnly(baseUrl, cache).fetchHistory(listOf("sensor.t"), 24),
    )
  }

  test("list dashboards propagates failure when cache is empty") {
    val cache = storage()
    val delegate = FakeSession(baseUrl = baseUrl, listProvider = { error("offline") })
    val session = CachedHaSession(delegate, cache)
    assertFailsWith<IllegalStateException> { session.listDashboards() }
  }

  test("load dashboard persists then falls back on failure") {
    val cache = storage()
    var failNext = false
    val delegate =
      FakeSession(
        baseUrl = baseUrl,
        loadProvider = { _ ->
          if (failNext) error("ws closed") else sampleDashboard to sampleSnapshot
        },
      )
    val session = CachedHaSession(delegate, cache)

    val (d1, s1) = session.loadDashboard(null)
    assertEquals(sampleDashboard, d1)
    assertEquals(sampleSnapshot, s1)
    assertEquals(sampleDashboard, cache.dashboard(baseUrl, null))
    assertEquals(sampleSnapshot, cache.snapshot(baseUrl, null))

    failNext = true
    val (d2, s2) = session.loadDashboard(null)
    assertEquals(sampleDashboard, d2)
    assertEquals(sampleSnapshot, s2)
  }

  test("named dashboard refresh updates widget snapshot but failed fetch keeps last success") {
    val cache = storage()
    var fresh = sampleSnapshot
    var failNext = false
    val session =
      CachedHaSession(
        FakeSession(
          baseUrl = baseUrl,
          loadProvider = {
            if (failNext) error("offline")
            sampleDashboard to fresh
          },
        ),
        cache,
      )
    session.loadDashboard("printer-dashboard")
    assertNull(cache.snapshot(baseUrl, null))
    assertEquals(sampleSnapshot, cache.latestSnapshot(baseUrl))
    fresh = HaSnapshot(states = mapOf("sw.x" to EntityState("sw.x", "off")))
    session.loadDashboard("printer-dashboard")
    assertEquals(fresh, cache.latestSnapshot(baseUrl))
    failNext = true
    session.loadDashboard("printer-dashboard")
    assertEquals(fresh, cache.latestSnapshot(baseUrl))
  }

  test("snapshot fetched at is null when live and the fetch time when served from cache") {
    val cache = storage()
    var failNext = false
    val session =
      CachedHaSession(
        FakeSession(
          baseUrl = baseUrl,
          loadProvider = {
            if (failNext) error("backgrounded") else sampleDashboard to sampleSnapshot
          },
        ),
        cache,
      )
    val before = System.currentTimeMillis()
    session.loadDashboard(null)
    val after = System.currentTimeMillis()
    // Live: the caller's "now" is the honest time.
    assertNull(session.snapshotFetchedAtMs(null))

    failNext = true
    session.loadDashboard(null)
    // Cached: the time it was fetched, not now.
    val fetchedAt = session.snapshotFetchedAtMs(null)!!
    assertTrue(fetchedAt in before..after, "fetchedAt=$fetchedAt not in $before..$after")
    // Another dashboard's state is its own.
    assertNull(session.snapshotFetchedAtMs("other"))

    failNext = false
    session.loadDashboard(null)
    assertNull(session.snapshotFetchedAtMs(null))
  }

  test("snapshot fetched at after a cold start fallback is the cache write time") {
    val cache = storage()
    cache.putDashboard(baseUrl, null, sampleDashboard)
    cache.putSnapshot(baseUrl, null, sampleSnapshot)
    val written = cache.snapshotSavedAtMs(baseUrl, null)!!
    val session =
      CachedHaSession(FakeSession(baseUrl = baseUrl, loadProvider = { error("offline") }), cache)
    session.loadDashboard(null)
    assertEquals(written, session.snapshotFetchedAtMs(null))
  }

  test("load dashboard falls back to empty snapshot when only dashboard was cached") {
    val cache = storage()
    // Pre-seed only the dashboard, not the snapshot — simulates the
    // edge case where the snapshot file got corrupted / wiped.
    cache.putDashboard(baseUrl, null, sampleDashboard)

    val session =
      CachedHaSession(
        delegate = FakeSession(baseUrl = baseUrl, loadProvider = { error("offline") }),
        cache = cache,
      )
    val (d, s) = session.loadDashboard(null)
    assertEquals(sampleDashboard, d)
    assertTrue(s.states.isEmpty())
  }

  test("load snapshot reads no dashboard and falls back to the cached states") {
    val cache = storage()
    var failNext = false
    val delegate =
      FakeSession(
        baseUrl = baseUrl,
        // The default dashboard is a strategy (or never taken over): the app can't load it.
        loadProvider = { error("unsupported dashboard") },
        snapshotProvider = { if (failNext) error("ws closed") else sampleSnapshot },
      )
    val session = CachedHaSession(delegate, cache)

    assertEquals(sampleSnapshot, session.loadSnapshot())
    assertNull(session.snapshotFetchedAtMs(null), "fetched live")

    failNext = true
    assertEquals(sampleSnapshot, session.loadSnapshot())
    assertTrue(session.snapshotFetchedAtMs(null) != null, "served from the cache, and dated")
  }

  test("connect marks last instance even on failure") {
    val cache = storage()
    val session =
      CachedHaSession(
        delegate = FakeSession(baseUrl = baseUrl, connectProvider = { error("dns") }),
        cache = cache,
      )
    session.connect()
    assertEquals(baseUrl, cache.lastInstance())
  }
}

private fun storage(): OfflineCacheStorage =
  OfflineCacheStorage(Files.createTempDirectory("cached-session-test").toFile())

private val baseUrl = "http://homeassistant.local:8123"

private val sampleSummary = listOf(DashboardSummary(urlPath = null, title = "Home"))

private val sampleDashboard = Dashboard(title = "Home", views = listOf(View(title = "Main")))

private val sampleSnapshot =
  HaSnapshot(states = mapOf("sw.x" to EntityState(entityId = "sw.x", state = "on")))

private class FakeSession(
  override val baseUrl: String,
  private val connectProvider: suspend () -> Unit = {},
  private val listProvider: suspend () -> List<DashboardSummary> = { emptyList() },
  private val loadProvider: suspend (String?) -> Pair<Dashboard, HaSnapshot> = { _ ->
    Dashboard() to HaSnapshot()
  },
  private val snapshotProvider: (suspend () -> HaSnapshot)? = null,
  private val historyProvider:
    suspend (List<String>, Int) -> Map<String, List<ee.schimke.ha.model.HistoryPoint>> =
    { _, _ ->
      emptyMap()
    },
) : HaSession {
  override val connectionStatus: StateFlow<SessionConnectionStatus> =
    MutableStateFlow(SessionConnectionStatus.Connected)
  override val refreshIntervalMillis: Long? = null

  override suspend fun connect() = connectProvider()

  override suspend fun listDashboards(): List<DashboardSummary> = listProvider()

  override suspend fun loadDashboard(urlPath: String?) = loadProvider(urlPath)

  override suspend fun loadSnapshot(): HaSnapshot =
    snapshotProvider?.invoke() ?: super.loadSnapshot()

  override suspend fun fetchHistory(entityIds: List<String>, hours: Int) =
    historyProvider(entityIds, hours)

  override suspend fun close() = Unit
}
