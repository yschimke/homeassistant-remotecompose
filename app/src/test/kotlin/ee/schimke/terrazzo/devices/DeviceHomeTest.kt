package ee.schimke.terrazzo.devices

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.embed.HomeCallException
import ee.schimke.ha.embed.HomeConnection
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.samples.FrontDoor
import ee.schimke.ha.samples.Sample
import ee.schimke.ha.samples.Wled
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject

private fun entity(id: String, state: String) = EntityState(id, state, JsonObject(emptyMap()))

private class Session : HaSession {
  val calls = mutableListOf<String>()
  override val baseUrl = "https://home.example.com"
  override val connectionStatus = MutableStateFlow(SessionConnectionStatus.Connected)
  override val needsReauth = MutableStateFlow(false)
  override val liveStates = MutableStateFlow<HaSnapshot?>(null)
  var snapshot =
    HaSnapshot(
      states =
        listOf(
            entity("light.strip", "on"),
            entity("light.shelf", "on"),
            entity("light.lamp", "on"),
            entity("lock.front", "locked"),
          )
          .associateBy { it.entityId },
      devices =
        mapOf(
          "light.strip" to DeviceInfo("wled", deviceId = "d1"),
          "light.shelf" to DeviceInfo("wled", deviceId = "d2"),
        ),
    )

  override suspend fun connect() = Unit

  override suspend fun listDashboards() = emptyList<DashboardSummary>()

  override suspend fun loadDashboard(urlPath: String?) = Dashboard() to snapshot

  override suspend fun deviceNames() = mapOf("d1" to "Strip")

  override suspend fun callService(
    domain: String,
    service: String,
    entityId: String?,
    serviceData: JsonObject,
  ) {
    calls += "$domain.$service $entityId"
  }

  override suspend fun close() = Unit
}

private class Fixture(sample: Sample) {
  val session = Session()
  var locked = false
  val asked = mutableListOf<Boolean>()
  val home =
    DeviceHome(
        sample.app.scope,
        session,
        keepConnected = { awaitCancellation() },
        fetchPicture = { url -> url.encodeToByteArray() },
        onConnected = {},
        isLocked = { locked },
      )
      .apply {
        askUnlock = { tapAgain ->
          asked += tapAgain
          yield()
          locked = false
          true
        }
      }
}

private fun off(id: String) = HaAction.CallService("light", "turn_off", id)

val DeviceHomeTest by testSuite {
  test("it shows only the app's devices, and follows them") {
    with(Fixture(Wled)) {
      val run = launch { home.run() }
      val first = home.state.first { it.loaded && it.deviceNames.isNotEmpty() }
      assertEquals(setOf("light.strip", "light.shelf"), first.snapshot.states.keys)
      session.liveStates.value =
        session.snapshot.copy(
          states = session.snapshot.states + ("light.strip" to entity("light.strip", "off")),
        )
      home.state.first { it.snapshot.states["light.strip"]?.state == "off" }
      run.cancel()
    }
  }

  test("a refused sign-in ends it") {
    with(Fixture(Wled)) {
      session.needsReauth.value = true
      home.run()
      assertEquals(HomeConnection.SignedOut, home.state.value.connection)
    }
  }

  test("a device outside the app is never reached") {
    withLoaded(Wled) {
      assertFailsWith<HomeCallException> { home.call(off("light.lamp")) }
      assertEquals(emptyList(), session.calls)
    }
  }

  test("taps made together ask to unlock once, then all run") {
    withLoaded(Wled) {
      locked = true
      listOf("light.strip", "light.shelf")
        .map { launch { home.call(off(it)) } }
        .forEach { it.join() }
      assertEquals(listOf(false), asked)
      assertEquals(
        listOf("light.turn_off light.strip", "light.turn_off light.shelf"),
        session.calls,
      )
    }
  }

  test("a lock tapped while controls are locked is tapped again, not run") {
    withLoaded(FrontDoor) {
      locked = true
      val unlock = HaAction.CallService("lock", "unlock", "lock.front")
      home.call(unlock)
      assertEquals(listOf(true), asked)
      assertEquals(emptyList(), session.calls)
      home.call(unlock)
      assertEquals(listOf("lock.unlock lock.front"), session.calls)
    }
  }

  test("the home's own pictures come through Terrazzo, and no one else's over http") {
    withLoaded(Wled) {
      assertEquals(
        "https://home.example.com/api/camera_proxy/camera.a",
        home.picture("/api/camera_proxy/camera.a")?.bytes?.decodeToString(),
      )
      assertEquals("https://art.example/a.jpg", home.picture("https://art.example/a.jpg")?.url)
      assertNull(home.picture("http://art.example/a.jpg"))
    }
  }
}

private suspend fun kotlinx.coroutines.CoroutineScope.withLoaded(
  sample: Sample,
  block: suspend Fixture.() -> Unit,
) {
  val fixture = Fixture(sample)
  val run = launch { fixture.home.run() }
  fixture.home.state.first { it.loaded }
  fixture.block()
  run.cancel()
}
