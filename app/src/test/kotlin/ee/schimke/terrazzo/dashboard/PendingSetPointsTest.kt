@file:OptIn(ExperimentalCoroutinesApi::class)

package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.design.CardEntityActions
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double

/** A thermostat's buttons against a Home Assistant that reports the new target late, or never. */
val PendingSetPointsTest by testSuite {
  testFixture {
    object {
      val sent = mutableListOf<Double>()

      val failures = mutableListOf<Throwable?>()

      /** A press of a design's button: its action resolves on what the screen shows. */
      fun TestScope.press(
        action: String,
        snapshot: HaSnapshot,
        send: suspend () -> Unit = {},
      ) {
        val call = CardEntityActions.resolve(HALL, action, setPoints.applyTo(snapshot))!!
        setPoints.submit(
          HaAction.CallService(call.domain, call.service, call.entityId, call.data),
          this,
          send = {
            sent += (it.serviceData.getValue("temperature") as JsonPrimitive).double
            send()
          },
          onFailed = { failures += it },
        )
      }
    }
  } asContextForEach
    {
      test("a tap shows at once and stays until reported") { execution ->
        execution.testScope.run {
          setPoints.observe(home(21.7))
          press("temperature_up", home(21.7))
          assertEquals(22.2, shown(home(21.7)))
          runCurrent()
          // Another push with the old target (the room warmed up) doesn't bring it back.
          setPoints.observe(home(21.7))
          assertEquals(22.2, shown(home(21.7)))
          setPoints.observe(home(22.2))
          // Reported, so the next change is Home Assistant's own.
          assertEquals(19.0, shown(home(19.0)))
          advanceTimeBy(PendingSetPoints.UNCONFIRMED_AFTER_MS + 1)
          assertEquals(emptyList(), failures)
        }
      }

      test("quick taps add up and only the newest waits") { execution ->
        execution.testScope.run {
          setPoints.observe(home(21.7))
          val first = CompletableDeferred<Unit>()
          repeat(3) { press("temperature_up", home(21.7)) { first.await() } }
          assertEquals(23.2, shown(home(21.7)))
          runCurrent()
          first.complete(Unit)
          runCurrent()
          assertEquals(23.2, sent.last())
          // The first call's report isn't the last tap's.
          setPoints.observe(home(22.2))
          assertEquals(23.2, shown(home(22.2)))
        }
      }

      test("taps during a call send only the last") { execution ->
        execution.testScope.run {
          setPoints.observe(home(20.0))
          val first = CompletableDeferred<Unit>()
          press("temperature_up", home(20.0)) { first.await() }
          runCurrent()
          repeat(3) { press("temperature_up", home(20.0)) }
          runCurrent()
          assertEquals(listOf(20.5), sent)
          first.complete(Unit)
          runCurrent()
          assertEquals(listOf(20.5, 22.0), sent)
        }
      }

      test("a tap back to the start is held until both calls report") { execution ->
        execution.testScope.run {
          setPoints.observe(home(20.0))
          val first = CompletableDeferred<Unit>()
          press("temperature_up", home(20.0)) { first.await() }
          runCurrent()
          press("temperature_down", home(20.0))
          // Another entity's update, still with the old target, says nothing about either call.
          setPoints.observe(home(20.0))
          first.complete(Unit)
          runCurrent()
          assertEquals(listOf(20.5, 20.0), sent)
          setPoints.observe(home(20.0))
          setPoints.observe(home(20.5))
          assertEquals(20.0, shown(home(20.5)))
          setPoints.observe(home(20.0))
          assertEquals(19.0, shown(home(19.0)))
        }
      }

      test("a tap back to the start never seen moving ends quietly") { execution ->
        execution.testScope.run {
          setPoints.observe(home(20.0))
          press("temperature_up", home(20.0))
          press("temperature_down", home(20.0))
          advanceTimeBy(PendingSetPoints.UNCONFIRMED_AFTER_MS + 1)
          assertEquals(19.0, shown(home(19.0)))
          assertEquals(emptyList(), failures)
        }
      }

      test("a report before the call returns settles it") { execution ->
        execution.testScope.run {
          setPoints.observe(home(20.0))
          val first = CompletableDeferred<Unit>()
          press("temperature_up", home(20.0)) { first.await() }
          runCurrent()
          setPoints.observe(home(20.5))
          first.complete(Unit)
          runCurrent()
          assertEquals(19.0, shown(home(19.0)))
        }
      }

      test("a report one small step short is not the last taps") { execution ->
        execution.testScope.run {
          setPoints.observe(home(20.0, step = 0.1))
          repeat(5) { press("temperature_up", home(20.0, step = 0.1)) }
          runCurrent()
          setPoints.observe(home(20.4, step = 0.1))
          assertEquals(20.5, shown(home(20.4, step = 0.1)))
          // Rounded by the device: close enough.
          setPoints.observe(home(20.51, step = 0.1))
          assertEquals(19.0, shown(home(19.0, step = 0.1)))
        }
      }

      test("a refused call goes back and says why") { execution ->
        execution.testScope.run {
          setPoints.observe(home(20.0))
          press("temperature_up", home(20.0)) {
            throw HaCommandException("call_service", "home_assistant_error", "Rate limited")
          }
          runCurrent()
          assertEquals(20.0, shown(home(20.0)))
          assertIs<HaCommandException>(failures.single())
          assertEquals(
            "Hall: Rate limited",
            callFailureMessage(HALL, failures.single(), home(20.0)),
          )
        }
      }

      test("a change never reported goes back") { execution ->
        execution.testScope.run {
          setPoints.observe(home(20.0))
          press("temperature_up", home(20.0))
          advanceTimeBy(PendingSetPoints.UNCONFIRMED_AFTER_MS + 1)
          assertEquals(20.0, shown(home(20.0)))
          assertNull(failures.single())
          assertEquals(
            "Hall: Home Assistant hasn't confirmed the change",
            callFailureMessage(HALL, null, home(20.0)),
          )
        }
      }

      test("other calls are not set points") { execution ->
        execution.testScope.run {
          for (call in
            listOf(
              HaAction.CallService("climate", "turn_off", HALL),
              HaAction.CallService(
                "climate",
                "set_temperature",
                HALL,
                JsonObject(
                  mapOf("temperature" to JsonPrimitive(20), "hvac_mode" to JsonPrimitive("heat")),
                ),
              ),
            )) {
            assertFalse(setPoints.submit(call, this, send = { sent += 0.0 }, onFailed = {}))
          }
          runCurrent()
          assertEquals(emptyList(), sent)
        }
      }
    }
}

private const val HALL = "climate.hall"

private val setPoints = PendingSetPoints()

private fun home(target: Double, step: Double = 0.5) =
  HaSnapshot(
    states =
      mapOf(
        HALL to
          EntityState(
            HALL,
            "heat",
            JsonObject(
              mapOf(
                "temperature" to JsonPrimitive(target),
                "target_temp_step" to JsonPrimitive(step),
                "friendly_name" to JsonPrimitive("Hall"),
              ),
            ),
          ),
      ),
  )

private fun shown(snapshot: HaSnapshot) = target(setPoints.applyTo(snapshot))

private fun target(snapshot: HaSnapshot) =
  (snapshot.states.getValue(HALL).attributes["temperature"] as JsonPrimitive).double
