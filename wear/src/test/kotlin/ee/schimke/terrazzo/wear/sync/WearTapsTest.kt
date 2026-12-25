package ee.schimke.terrazzo.wear.sync

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.terrazzo.wearsync.proto.WearSettings
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A watch card's taps, as the watch sends them to the phone: see [WearTapDispatcher]. */
val WearTapsTest by testSuite {
  test("a tap request carries the card as sent and the action as ha action json") {
    val action =
      HaAction.CallService(
        "light",
        "turn_on",
        "light.kitchen",
        JsonObject(mapOf("brightness_pct" to JsonPrimitive(40))),
      )
    val request = Json.parseToJsonElement(wearTapRequest("id-1", card, action).decodeToString())
    val fields = request.jsonObject
    assertEquals(setOf("id", "card", "action"), fields.keys)
    assertEquals("id-1", fields["id"]?.jsonPrimitive?.content)
    // The card's text exactly as the phone sent it: the phone looks its card up by it.
    assertEquals(card, fields["card"]?.jsonPrimitive?.content)
    assertEquals(action, decodeHaAction(fields["action"]?.jsonPrimitive?.content))
  }

  test("the phones answer says whether it ran") {
    assertNull(wearTapRefusal("""{"id":"1","ok":true}""".encodeToByteArray()))
    assertEquals(
      "Demo mode is read-only",
      wearTapRefusal(
        """{"id":"1","ok":false,"error":"Demo mode is read-only"}""".encodeToByteArray(),
      ),
    )
    assertEquals("The phone didn't run it", wearTapRefusal("""{"ok":false}""".encodeToByteArray()))
    assertEquals("The phone's answer couldn't be read", wearTapRefusal("nope".encodeToByteArray()))
  }

  test("taps need the phones input editing and no demo") {
    val on = WearSettings(inputEditingEnabled = true, baseUrl = "https://ha.example")
    assertTrue(wearTapsEnabled(on))
    assertFalse(wearTapsEnabled(on.copy(inputEditingEnabled = false)))
    assertFalse(wearTapsEnabled(on.copy(demoMode = true)))
    assertFalse(wearTapsEnabled(on.copy(baseUrl = "")))
  }

  test("a confirmation holds the tap until yes") {
    testScope.run {
      val sent = mutableListOf<HaAction>()
      var question: String? = null
      var yes: () -> Unit = {}
      val dispatcher =
        WearTapDispatcher(
          card = card,
          scope = this,
          enabled = { true },
          send = { _, action -> sent += action },
          onConfirm = { confirmation, run ->
            question = confirmation.question
            yes = run
          },
        )
      val action = HaAction.Toggle("light.kitchen", ActionConfirmation("Sure?"))
      dispatcher.dispatch(action)
      advanceUntilIdle()
      assertEquals("Sure?", question)
      assertEquals(emptyList(), sent)
      yes()
      advanceUntilIdle()
      // With its confirmation: the phone runs only an action its own copy of the card makes.
      assertEquals(listOf<HaAction>(action), sent)
    }
  }

  /** The phone not answering in time is an unconfirmed tap, not a silent "Sending…". */
  test("an unanswered tap is reported as unconfirmed") {
    testScope.run {
      val recorder = Recorder()
      val taps =
        WearTapDispatcher(
          card = card,
          scope = this,
          enabled = { true },
          send = { _, _ ->
            kotlinx.coroutines.withTimeout(10) { kotlinx.coroutines.awaitCancellation() }
          },
          onOutcome = { _, outcome -> recorder.outcomes += outcome },
          onFailure = { recorder.failures += it },
        )
      taps.dispatch(HaAction.Toggle("light.kitchen"))
      advanceUntilIdle()
      assertEquals(listOf(WearTapOutcome.Sent, WearTapOutcome.Failed), recorder.outcomes)
      assertEquals(listOf(WearTapDispatcher.NOT_CONFIRMED), recorder.failures)
    }
  }

  test("toggle and service call taps go to the phone") {
    testScope.run {
      val recorder = Recorder()
      val taps = dispatcher(recorder)
      taps.dispatch(HaAction.Toggle("light.kitchen"))
      taps.dispatch(HaAction.CallService("scene", "turn_on", "scene.evening"))
      advanceUntilIdle()
      assertEquals(
        listOf(
          card to HaAction.Toggle("light.kitchen"),
          card to HaAction.CallService("scene", "turn_on", "scene.evening"),
        ),
        recorder.sent,
      )
      assertEquals(
        listOf(WearTapOutcome.Sent, WearTapOutcome.Sent, WearTapOutcome.Done, WearTapOutcome.Done),
        recorder.outcomes,
      )
    }
  }

  test("navigate stays on the watch and url is ignored") {
    testScope.run {
      val recorder = Recorder()
      var path: String? = null
      val taps =
        WearTapDispatcher(
          card = card,
          scope = this,
          enabled = { true },
          send = { c, a -> recorder.sent += c to a },
          onNavigate = { path = it },
        )
      taps.dispatch(HaAction.MoreInfo("light.kitchen"))
      taps.dispatch(HaAction.Navigate("/lovelace/1"))
      taps.dispatch(HaAction.Url("https://example.com"))
      taps.dispatch(HaAction.None)
      advanceUntilIdle()
      assertTrue(recorder.sent.isEmpty())
      assertEquals("/lovelace/1", path)
    }
  }

  test("a tap while taps are off is not sent and says how to turn them on") {
    testScope.run {
      val recorder = Recorder()
      val taps = dispatcher(recorder, enabled = false)
      taps.dispatch(HaAction.Toggle("light.kitchen"))
      advanceUntilIdle()
      assertTrue(recorder.sent.isEmpty())
      assertEquals(listOf(WearTapOutcome.Failed), recorder.outcomes)
      assertEquals(listOf(WearTapDispatcher.TAPS_OFF), recorder.failures)
    }
  }

  test("a refused tap shows the phones reason") {
    testScope.run {
      val recorder = Recorder()
      val taps = dispatcher(recorder, fail = "Card is no longer on the watch")
      taps.dispatch(HaAction.Toggle("light.kitchen"))
      advanceUntilIdle()
      assertEquals(listOf(WearTapOutcome.Sent, WearTapOutcome.Failed), recorder.outcomes)
      assertEquals(listOf("Card is no longer on the watch"), recorder.failures)
    }
  }

  test("an alarm code and its button are one call") {
    testScope.run {
      val recorder = Recorder()
      val taps = dispatcher(recorder)
      // The panel's order: type the code, then ARM.
      for (key in listOf("1", "2", "9", "backspace", "3", "4")) taps.dispatch(
        HaAction.AlarmKey(alarm, key),
      )
      taps.dispatch(HaAction.AlarmIntent(alarm, "arm_away", codeLength = 4))
      advanceUntilIdle()
      assertEquals<List<Pair<String, HaAction>>>(
        listOf(
          card to
            HaAction.CallService(
              "alarm_control_panel",
              "alarm_arm_away",
              alarm,
              JsonObject(mapOf("code" to JsonPrimitive("1234"))),
            ),
        ),
        recorder.sent,
      )
      // Each key is felt, and the completed attempt is sent once.
      assertEquals(6, recorder.outcomes.count { it == WearTapOutcome.Key })
      assertEquals(1, recorder.outcomes.count { it == WearTapOutcome.Sent })
    }
  }

  test("an alarm button first calls once its code is complete") {
    testScope.run {
      val recorder = Recorder()
      val taps = dispatcher(recorder)
      taps.dispatch(HaAction.AlarmIntent(alarm, "disarm", codeLength = 4))
      for (key in listOf("4", "3", "2")) taps.dispatch(HaAction.AlarmKey(alarm, key))
      // Not yet: three of four digits. (Run only what is due now, not the idle timeout.)
      testScheduler.runCurrent()
      assertTrue(recorder.sent.isEmpty())
      taps.dispatch(HaAction.AlarmKey(alarm, "1"))
      advanceUntilIdle()
      assertEquals<List<Pair<String, HaAction>>>(
        listOf(
          card to
            HaAction.CallService(
              "alarm_control_panel",
              "alarm_disarm",
              alarm,
              JsonObject(mapOf("code" to JsonPrimitive("4321"))),
            ),
        ),
        recorder.sent,
      )
    }
  }

  test("an alarm button with no code calls at once") {
    testScope.run {
      val recorder = Recorder()
      val taps = dispatcher(recorder)
      taps.dispatch(HaAction.AlarmIntent(alarm, "arm_home", codeLength = 0))
      advanceUntilIdle()
      assertEquals<List<Pair<String, HaAction>>>(
        listOf(
          card to
            HaAction.CallService(
              "alarm_control_panel",
              "alarm_arm_home",
              alarm,
              JsonObject(emptyMap()),
            ),
        ),
        recorder.sent,
      )
    }
  }

  test("a more info tap opens the card full screen and sends nothing") {
    testScope.run {
      val recorder = Recorder()
      var opened = 0
      val taps =
        WearTapDispatcher(
          card = card,
          scope = this,
          enabled = { true },
          send = { c, a -> recorder.sent += c to a },
          onMoreInfo = { opened++ },
        )
      taps.dispatch(HaAction.MoreInfo("sensor.temperature"))
      taps.dispatch(HaAction.Navigate("/lovelace/kitchen"))
      advanceUntilIdle()
      assertEquals(1, opened)
      assertTrue(recorder.sent.isEmpty())
    }
  }
}

private class Recorder {
  val sent = mutableListOf<Pair<String, HaAction>>()
  val outcomes = mutableListOf<WearTapOutcome>()
  val failures = mutableListOf<String>()
}

private val card = """{"type":"tile","entity":"light.kitchen"}"""

private val alarm = "alarm_control_panel.house"

private fun TestScope.dispatcher(
  recorder: Recorder,
  enabled: Boolean = true,
  fail: String? = null,
) =
  WearTapDispatcher(
    card = card,
    scope = this,
    enabled = { enabled },
    send = { c, a ->
      recorder.sent += c to a
      fail?.let { error(it) }
    },
    onOutcome = { _, outcome -> recorder.outcomes += outcome },
    onFailure = { recorder.failures += it },
  )
