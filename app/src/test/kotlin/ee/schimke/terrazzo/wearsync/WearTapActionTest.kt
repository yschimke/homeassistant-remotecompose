package ee.schimke.terrazzo.wearsync

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** The phone's rule for a tap on a watch card: see [wearTapCall]. */
val WearTapActionTest by testSuite {
  testFixture {
    object {
      val dim =
        HaAction.CallService(
          "light",
          "turn_on",
          "light.kitchen",
          JsonObject(mapOf("brightness_pct" to JsonPrimitive(40))),
        )

      /** What the phone's capture of each card makes: the fake for [captureWearCardActions]. */
      val produced: (CardConfig) -> Set<HaAction> = { card ->
        when (card) {
          light -> setOf(toggle, dim, brightness, HaAction.MoreInfo("light.kitchen"))
          alarm ->
            setOf(
              armAway,
              HaAction.AlarmIntent("alarm_control_panel.house", "arm_home", 4),
              HaAction.AlarmKey("alarm_control_panel.house", "1"),
            )
          else -> emptySet()
        }
      }

      fun call(
        raw: String?,
        action: HaAction?,
        readOnly: Boolean = false,
        cards: Map<String, CardConfig> = published,
      ) = wearTapCall(raw, action, cards, readOnly, produced)
    }
  } asContextForEach
    {
      test("an action the card makes runs") {
        assertEquals(toggle, call(lightRaw, toggle))
        assertEquals(dim, call(lightRaw, dim))
      }

      test("any other action is refused") {
        // Another entity, other service data, another service: none of them is the card's.
        assertFailsWith<IllegalArgumentException> { call(lightRaw, HaAction.Toggle("lock.front")) }
        assertFailsWith<IllegalArgumentException> {
          call(
            lightRaw,
            dim.copy(serviceData = JsonObject(mapOf("brightness_pct" to JsonPrimitive(100)))),
          )
        }
        assertFailsWith<IllegalArgumentException> {
          call(lightRaw, HaAction.CallService("script", "turn_on", "script.open_garage"))
        }
        // The light card's action, sent as if from the alarm card.
        assertFailsWith<IllegalArgumentException> { call(alarmRaw, toggle) }
        // Undecodable.
        assertFailsWith<IllegalArgumentException> { call(lightRaw, null) }
      }

      test("only calls run even when the card makes the tap") {
        // The card does make a more-info tap; the phone has nothing to run for it.
        assertFailsWith<IllegalArgumentException> {
          call(lightRaw, HaAction.MoreInfo("light.kitchen"))
        }
        assertFailsWith<IllegalArgumentException> { call(alarmRaw, armAway) }
      }

      test("a card the phone did not publish is refused") {
        assertFailsWith<IllegalArgumentException> {
          call("""{"type":"button","entity":"lock.front"}""", HaAction.Toggle("lock.front"))
        }
        // The same card config, re-encoded: only the exact published text names a card.
        assertFailsWith<IllegalArgumentException> {
          call("""{"entity":"light.kitchen","type":"button"}""", toggle)
        }
        assertFailsWith<IllegalArgumentException> { call(null, toggle) }
        // A card no longer published (a new session clears them).
        assertFailsWith<IllegalArgumentException> { call(lightRaw, toggle, cards = emptyMap()) }
      }

      test("read only and demo are refused") {
        // The manager passes read-only for both: input editing off, or a demo session.
        assertFailsWith<IllegalArgumentException> { call(lightRaw, toggle, readOnly = true) }
      }

      test("a paired alarm call is rebuilt from the cards own button") {
        val armed =
          call(
            alarmRaw,
            HaAction.CallService(
              "alarm_control_panel",
              "alarm_arm_away",
              "alarm_control_panel.house",
              JsonObject(mapOf("code" to JsonPrimitive("1234"))),
            ),
          )
        assertEquals(
          HaAction.CallService(
            "alarm_control_panel",
            "alarm_arm_away",
            "alarm_control_panel.house",
            JsonObject(mapOf("code" to JsonPrimitive("1234"))),
          ),
          armed,
        )
        // No code typed: the button's call without one, for Home Assistant to check.
        assertEquals(
          HaAction.CallService(
            "alarm_control_panel",
            "alarm_arm_home",
            "alarm_control_panel.house",
            JsonObject(emptyMap()),
          ),
          call(
            alarmRaw,
            HaAction.CallService(
              "alarm_control_panel",
              "alarm_arm_home",
              "alarm_control_panel.house",
            ),
          ),
        )
      }

      test("an alarm call the card does not offer is refused") {
        fun alarmCall(
          service: String,
          entity: String = "alarm_control_panel.house",
          data: String = "{}",
        ) =
          HaAction.CallService(
            "alarm_control_panel",
            service,
            entity,
            Json.parseToJsonElement(data).jsonObject,
          )
        // No DISARM button on this card (the panel is disarmed), another panel, extra data.
        assertFailsWith<IllegalArgumentException> { call(alarmRaw, alarmCall("alarm_disarm")) }
        assertFailsWith<IllegalArgumentException> {
          call(alarmRaw, alarmCall("alarm_arm_away", entity = "alarm_control_panel.garage"))
        }
        assertFailsWith<IllegalArgumentException> {
          call(alarmRaw, alarmCall("alarm_arm_away", data = """{"code":"1234","mode":"x"}"""))
        }
        assertFailsWith<IllegalArgumentException> {
          call(alarmRaw, alarmCall("alarm_arm_away", data = """{"code":"12ab"}"""))
        }
        // A code for a panel card that shows no keypad.
        val noKeypad = mapOf(alarmRaw to alarm)
        assertFailsWith<IllegalArgumentException> {
          wearTapCall(
            alarmRaw,
            alarmCall("alarm_arm_away", data = """{"code":"1234"}"""),
            noKeypad,
            false,
          ) {
            setOf(armAway)
          }
        }
        // An alarm call from a card that isn't an alarm panel.
        assertFailsWith<IllegalArgumentException> { call(lightRaw, alarmCall("alarm_arm_away")) }
      }

      test("refusals say why and failures say to check the phone") {
        val refusal = runCatching { call(lightRaw, toggle, readOnly = true) }.exceptionOrNull()
        assertEquals("This host is read-only", wearTapError(refusal))
        assertEquals(
          "Home Assistant didn't confirm it. Check the phone connection.",
          wearTapError(IllegalStateException("socket closed")),
        )
      }

      test("a watch slider runs as the cards own slider moved to its value") {
        val call = call(lightRaw, brightness.copy(ticks = 80))
        assertEquals(
          HaAction.CallService(
            "light",
            "turn_on",
            "light.kitchen",
            JsonObject(mapOf("brightness_pct" to JsonPrimitive(80L))),
          ),
          call,
        )
      }

      test("a watch slider off its range or from a stale value is refused") {
        assertFailsWith<IllegalArgumentException> { call(lightRaw, brightness.copy(ticks = 101)) }
        // The watch drew the slider at 10 %, the phone's card rests at 30 %: refused, not guessed.
        assertFailsWith<IllegalArgumentException> {
          call(lightRaw, brightness.copy(from = 10, ticks = 50))
        }
        // Released where it rested: there is nothing to run.
        assertFailsWith<IllegalArgumentException> { call(lightRaw, brightness) }
        assertFailsWith<IllegalArgumentException> {
          call(lightRaw, brightness.copy(ticks = 50), readOnly = true)
        }
      }
    }
}

private val lightRaw = """{"type":"button","entity":"light.kitchen"}"""

private val alarmRaw = """{"type":"alarm-panel","entity":"alarm_control_panel.house"}"""

private val light = card(lightRaw)

private val alarm = card(alarmRaw)

private val published = mapOf(lightRaw to light, alarmRaw to alarm)

private val toggle = HaAction.Toggle("light.kitchen")

private val armAway = HaAction.AlarmIntent("alarm_control_panel.house", "arm_away", 4)

private val brightness =
  HaAction.SetValue(
    domain = "light",
    service = "turn_on",
    entityId = "light.kitchen",
    field = "brightness_pct",
    min = 0.0,
    step = 1.0,
    maxTicks = 100,
    from = 30,
    ticks = 30,
  )

private fun card(raw: String): CardConfig = requireNotNull(raw.toCardConfigOrNull())
