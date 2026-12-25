@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.*
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

val DemoDataSourceTest by testSuite {
  test("starts without invented data and reads gateway") {
    val live = DemoData(Dashboard(), HaSnapshot())
    var reads = 0
    val frames = demoFrames {
      reads++
      live
    }
      .take(2)
      .toList()
    assertEquals(DemoFrame(null, DemoDataStatus.CONNECTING), frames.first())
    assertEquals(DemoFrame(live, DemoDataStatus.LIVE), frames.last())
    assertEquals(1, reads)
  }

  test("outage drops live data and recovers") {
    testScope.run {
      var reads = 0
      val live = DemoData(Dashboard(), HaSnapshot())
      val frames = demoFrames {
        if (++reads == 2) error("Gateway stale")
        live
      }
        .take(4)
        .toList()
      assertEquals(
        listOf(
          DemoDataStatus.CONNECTING,
          DemoDataStatus.LIVE,
          DemoDataStatus.UNAVAILABLE,
          DemoDataStatus.LIVE,
        ),
        frames.map { it.status },
      )
      assertNull(frames[2].data)
      assertEquals(live, frames[3].data)
      assertEquals(20_000, testScheduler.currentTime)
    }
  }

  test("hung request shows unavailable after four seconds") {
    testScope.run {
      val frames = demoFrames { awaitCancellation() }.take(2).toList()
      assertEquals(DemoDataStatus.UNAVAILABLE, frames.last().status)
      assertNull(frames.last().data)
      assertEquals(4_000, testScheduler.currentTime)
    }
  }

  test("host cancellation propagates") {
    assertFailsWith<CancellationException> {
      demoFrames { throw CancellationException("Leaving demo") }.toList()
    }
  }

  test("decodes public ha wire states including live timestamps") {
    val snapshot =
      decodeDemoStates(
        Json.parseToJsonElement(
            """[{"entity_id":"sensor.demo_temperature","state":"21.5","attributes":{"unit_of_measurement":"°C"},"last_changed":"2026-10-17T12:00:00Z","last_updated":"2026-10-17T12:01:00Z","context":{"user_id":null}}]""",
          )
          .jsonArray,
      )
    val entity = snapshot.states.getValue("sensor.demo_temperature")
    assertEquals("21.5", entity.state)
    assertEquals("2026-10-17T12:01:00Z", entity.lastUpdated.toString())
  }
}
