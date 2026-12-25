package ee.schimke.terrazzo.core.session

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.engine.cio.CIO
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * A real [LiveHaSession] against [DemoHaServer] over loopback: what demo mode runs. The session
 * keeps demo mode's identity ([DemoData.BASE_URL]) and connects to the server's address.
 */
val DemoHaServerTest by testSuite {
  testFixture {
    object {
      var now = 1_800_000_000_000L

      val server = DemoHaServer(clock = { now }, router = router, tickMillis = 20).start()

      fun stop() = server.stop()

      fun session() =
        LiveHaSession(
          baseUrl = DemoData.BASE_URL,
          tokens = HaAccessTokens(server.initialToken),
          engine = CIO.create(),
          endpointUrl = server.url,
        )
    }
  }
    .closeWith { stop() }
    .asContextForEach {
      test("dashboards and states match the bundled demo") {
        runBlocking {
          val session = session()
          try {
            session.connect()
            assertEquals(DemoData.BASE_URL, session.baseUrl)
            assertEquals(
              DemoData.dashboards.map { it.title },
              session.listDashboards().map { it.title },
            )
            val (dashboard, snapshot) = session.loadDashboard(null)
            assertEquals(DemoData.dashboard(null).views.size, dashboard.views.size)
            val expected = DemoData.snapshot(now, router).states
            assertEquals(expected.keys, snapshot.states.keys)
            assertEquals(
              expected.mapValues { it.value.state },
              snapshot.states.mapValues { it.value.state },
            )
            assertTrue(snapshot.areas.isNotEmpty(), "areas come from the area registry")
          } finally {
            session.close()
          }
        }
      }

      test("a service call reaches the router and comes back as a state change") {
        runBlocking {
          val session = session()
          try {
            session.connect()
            val light =
              DemoData.snapshot(now, router).states.values.first {
                it.entityId.startsWith("light.")
              }
            withTimeout(10_000) {
              session.liveStates.first { it?.states?.get(light.entityId) != null }
            }

            session.callService("light", "toggle", light.entityId)
            val changed =
              withTimeout(10_000) {
                session.liveStates.first {
                  val state = it?.states?.get(light.entityId)?.state
                  state != null && state != light.state
                }
              }
            assertNotEquals(light.state, changed!!.states.getValue(light.entityId).state)
          } finally {
            session.close()
          }
        }
      }

      test("a networked demo session lists the boards as the in process one does") {
        runBlocking {
          val demo = DemoHaSession(clock = { now }, actionRouter = router, network = session())
          try {
            demo.connect()
            assertEquals(DemoData.BASE_URL, demo.baseUrl)
            assertEquals(null, demo.refreshIntervalMillis, "the server pushes changes")
            assertEquals(DemoData.dashboards, demo.listDashboards())
            val board = DemoData.dashboards[1].urlPath
            assertEquals(
              DemoData.dashboard(board).views.size,
              demo.loadDashboard(board).first.views.size,
            )
          } finally {
            demo.close()
          }
        }
      }

      test("a token the server did not mint is refused") {
        runBlocking {
          val session =
            LiveHaSession(
              baseUrl = DemoData.BASE_URL,
              tokens = HaAccessTokens("not-minted"),
              engine = CIO.create(),
              endpointUrl = server.url,
            )
          try {
            assertFails { session.connect() }
          } finally {
            session.close()
          }
        }
      }
    }
}

private val router = DemoActionRouter()
