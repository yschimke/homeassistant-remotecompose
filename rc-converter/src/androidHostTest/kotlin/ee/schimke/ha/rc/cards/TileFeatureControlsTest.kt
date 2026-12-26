package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cardHasDragControls
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaTileFeature
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * The tile features in [TileFeatureControls], against the rules of their `hui-*-card-feature`. Each
 * expected line is what the feature draws, written by [describe]: a button as `label:service`, a
 * disabled one as `label:-`, the current option in brackets.
 */
val TileFeatureControlsTest by testSuite {
  for (case in cases) {
    test(case.name) { assertEquals(case.expected, describe(feature(case.feature, case.entity))) }
  }

  // A launcher widget and the watch's list lock a card by this, so it must agree with the drawing.
  for (case in cases.filter { it.expected != null }) {
    test("a drag card or not: ${case.name}") {
      val tile = card(case.entity.entityId, case.feature)
      assertEquals(
        feature(case.feature, case.entity) is HaTileFeature.Slider,
        cardHasDragControls(tile, HaSnapshot(states = mapOf(case.entity.entityId to case.entity))),
      )
    }
  }

  test("a fan that isn't in the snapshot counts as a drag card") {
    assertEquals(true, cardHasDragControls(card("fan.a", """{"type":"fan-speed"}""")))
  }

  test("an update asks whether to back up when the feature says so") {
    val update = entity("update.a", "on", """{"in_progress":false,"supported_features":9}""")
    val shown = feature("""{"type":"update-actions","backup":"ask"}""", update)
    val install = assertIs<HaTileFeature.Buttons>(shown).buttons.last().action
    val call = assertIs<HaAction.CallService>(install)
    assertEquals("Back up, then install?", call.confirmation?.question)
    assertEquals(json("""{"backup":true}"""), call.serviceData)
  }

  test("a tile with one of them is drawn again when its entity changes") {
    val tile = TileCardConverter()
    fun signature(state: String) =
      tile.dataSignature(
        card("lock.door", """{"type":"lock-commands"}"""),
        HaSnapshot(states = mapOf("lock.door" to entity("lock.door", state))),
      )
    assertNotNull(signature("locked"))
    assertEquals(false, signature("locked") == signature("unlocked"))
  }

  test("opening a door asks first") {
    val open = feature("""{"type":"lock-open-door"}""", entity("lock.door", "locked", LOCK_OPENS))
    val action =
      assertIs<HaAction.CallService>(assertIs<HaTileFeature.Buttons>(open).buttons.single().action)
    assertEquals("Open the door?", action.confirmation?.question)
  }
}

private const val LOCK_OPENS = """{"supported_features":1}"""
private const val SPEAKER = """"supported_features":152509"""

private class Case(
  val name: String,
  val feature: String,
  val entity: EntityState,
  val expected: String?,
)

/** A fan of four speeds, off included. */
private const val FAN3 =
  """{"percentage":66,"percentage_step":33.333333333333336,"supported_features":9}"""

private val cases by lazy {
  listOf(
    Case(
      "a three speed fan has named buttons",
      """{"type":"fan-speed"}""",
      entity("fan.a", "on", FAN3),
      "Off:set_percentage(percentage=0) Low:set_percentage(percentage=33) " +
        "[Medium:set_percentage(percentage=66)] High:set_percentage(percentage=100)",
    ),
    Case(
      "a fan that is off rests at off",
      """{"type":"fan-speed"}""",
      entity("fan.a", "off", FAN3),
      "[Off:set_percentage(percentage=0)] Low:set_percentage(percentage=33) " +
        "Medium:set_percentage(percentage=66) High:set_percentage(percentage=100)",
    ),
    Case(
      "a fan can be set to show a slider",
      """{"type":"fan-speed","style":"slider"}""",
      entity("fan.a", "on", FAN3),
      "slider set_percentage.percentage 0..100 by 33 at 67 %",
    ),
    Case(
      "a fan of many speeds has a slider",
      """{"type":"fan-speed"}""",
      entity("fan.a", "on", """{"percentage":40,"percentage_step":1,"supported_features":1}"""),
      "slider set_percentage.percentage 0..100 by 1 at 40 %",
    ),
    Case(
      "a fan without speeds has no speed control",
      """{"type":"fan-speed"}""",
      entity("fan.a", "on", """{"supported_features":0}"""),
      null,
    ),
    Case(
      "a fan oscillates",
      """{"type":"fan-oscillate"}""",
      entity("fan.a", "on", """{"oscillating":true,"supported_features":2}"""),
      "Don't oscillate:oscillate(oscillating=false) [Oscillate:oscillate(oscillating=true)]",
    ),
    Case(
      "a fan has a direction",
      """{"type":"fan-direction"}""",
      entity("fan.a", "on", """{"direction":"forward","supported_features":4}"""),
      "[Forward:set_direction(direction=forward)] Reverse:set_direction(direction=reverse)",
    ),
    Case(
      "a locked lock can only be unlocked",
      """{"type":"lock-commands"}""",
      entity("lock.a", "locked"),
      "Lock:- Unlock:unlock",
    ),
    Case(
      "a lock that is turning takes no command",
      """{"type":"lock-commands"}""",
      entity("lock.a", "unlocking"),
      "Lock:- Unlock:-",
    ),
    Case(
      "a lock that can't tell its state takes both",
      """{"type":"lock-commands"}""",
      entity("lock.a", "locked", """{"assumed_state":true}"""),
      "Lock:lock Unlock:unlock",
    ),
    Case(
      "a lock that can't open its door has no such button",
      """{"type":"lock-open-door"}""",
      entity("lock.a", "locked"),
      null,
    ),
    Case(
      "an alarm offers its own modes",
      """{"type":"alarm-modes"}""",
      entity("alarm_control_panel.a", "armed_home", """{"supported_features":3}"""),
      "Disarmed:alarm_disarm Away:alarm_arm_away [Home:alarm_arm_home]",
    ),
    Case(
      "an alarm's modes can be chosen",
      """{"type":"alarm-modes","modes":["armed_away","armed_night","disarmed"]}""",
      entity("alarm_control_panel.a", "disarmed", """{"supported_features":3}"""),
      "Away:alarm_arm_away [Disarmed:alarm_disarm]",
    ),
    Case(
      "a triggered alarm can only be disarmed",
      """{"type":"alarm-modes"}""",
      entity("alarm_control_panel.a", "triggered", """{"supported_features":3}"""),
      "Disarm:alarm_disarm",
    ),
    Case(
      "a docked vacuum can start",
      """{"type":"vacuum-commands"}""",
      entity("vacuum.a", "docked", """{"supported_features":12316}"""),
      "Start:start Stop:- Return to dock:return_to_base",
    ),
    Case(
      "a cleaning vacuum can pause",
      """{"type":"vacuum-commands","commands":["start_pause","locate","clean_spot"]}""",
      entity("vacuum.a", "cleaning", """{"supported_features":12828}"""),
      "Pause:pause Locate:locate",
    ),
    Case(
      "an older vacuum has one service for both",
      """{"type":"vacuum-commands","commands":["start_pause"]}""",
      entity("vacuum.a", "on", """{"supported_features":4}"""),
      "Start or pause:start_pause",
    ),
    Case(
      "a mower at work can pause and dock",
      """{"type":"lawn-mower-commands"}""",
      entity("lawn_mower.a", "mowing", """{"supported_features":7}"""),
      "Pause:pause Return to dock:dock",
    ),
    Case(
      "a playing player pauses and skips",
      """{"type":"media-player-playback"}""",
      entity("media_player.a", "playing", "{$SPEAKER}"),
      "Turn off:turn_off Previous track:media_previous_track Pause:media_pause " +
        "Next track:media_next_track",
    ),
    Case(
      "a player that is off can only turn on",
      """{"type":"media-player-playback"}""",
      entity("media_player.a", "off", "{$SPEAKER}"),
      "Turn on:turn_on Previous track:- Play:- Next track:-",
    ),
    Case(
      "a player's disabled controls can be hidden",
      """{"type":"media-player-playback","hide_disabled_controls":true}""",
      entity("media_player.a", "off", "{$SPEAKER}"),
      "Turn on:turn_on",
    ),
    Case(
      "a player's controls can be chosen",
      """{"type":"media-player-playback","controls":["volume_mute","shuffle","media_stop"]}""",
      entity("media_player.a", "paused", """{"is_volume_muted":true,"supported_features":36872}"""),
      "Unmute:volume_mute(is_volume_muted=false) Shuffle:shuffle_set(shuffle=true) Stop:media_stop",
    ),
    Case(
      "the volume steps by five",
      """{"type":"media-player-volume-buttons"}""",
      entity("media_player.a", "playing", """{"volume_level":0.42,$SPEAKER}"""),
      "- 42 % + volume_set(volume_level=0.37) volume_set(volume_level=0.47)",
    ),
    Case(
      "the volume stops at its end",
      """{"type":"media-player-volume-buttons","step":10}""",
      entity("media_player.a", "playing", """{"volume_level":0.95,$SPEAKER}"""),
      "- 95 % + volume_set(volume_level=0.85) volume_set(volume_level=1)",
    ),
    Case(
      "a player that is off has no volume to step",
      """{"type":"media-player-volume-buttons"}""",
      entity("media_player.a", "off", "{$SPEAKER}"),
      "- — + - -",
    ),
    Case(
      "a short list of sources is buttons",
      """{"type":"media-player-source","sources":["Radio","TV"]}""",
      entity(
        "media_player.a",
        "on",
        """{"source":"TV","source_list":["TV","Radio","dvd"],"supported_features":2048}""",
      ),
      "Radio:select_source(source=Radio) [TV:select_source(source=TV)]",
    ),
    Case(
      "a long list of sources opens the details",
      """{"type":"media-player-source"}""",
      entity(
        "media_player.a",
        "on",
        """{"source":"TV","source_list":["TV","Radio","dvd","Aux","Phono"],"supported_features":2048}""",
      ),
      "Source ▾ TV: more info",
    ),
    Case(
      "a list of words too long for a small tile opens the details",
      """{"type":"vacuum-fan-speed"}""",
      entity(
        "vacuum.a",
        "docked",
        """{"fan_speed":"medium","fan_speed_list":["min","medium","high","max"],
          "supported_features":32}""",
      ),
      "Fan speed ▾ Medium: more info",
    ),
    Case(
      "a long list can be asked for as buttons",
      """{"type":"vacuum-fan-speed","style":"buttons"}""",
      entity(
        "vacuum.a",
        "docked",
        """{"fan_speed":"medium","fan_speed_list":["min","medium","high","max"],
          "supported_features":32}""",
      ),
      "Min:set_fan_speed(fan_speed=min) [Medium:set_fan_speed(fan_speed=medium)] " +
        "High:set_fan_speed(fan_speed=high) Max:set_fan_speed(fan_speed=max)",
    ),
    Case(
      "a humidifier switches on and off",
      """{"type":"humidifier-toggle"}""",
      entity("humidifier.a", "on"),
      "Off:turn_off [On:turn_on]",
    ),
    Case(
      "a humidifier has modes",
      """{"type":"humidifier-modes"}""",
      entity(
        "humidifier.a",
        "on",
        """{"mode":"eco","available_modes":["home","eco"],"supported_features":1}""",
      ),
      "Home:set_mode(mode=home) [Eco:set_mode(mode=eco)]",
    ),
    Case(
      "a target humidity is a slider",
      """{"type":"target-humidity"}""",
      entity("humidifier.a", "on", """{"humidity":54,"min_humidity":30,"max_humidity":80}"""),
      "slider set_humidity.humidity 30..80 by 1 at 54 %",
    ),
    Case(
      "a target humidity can be buttons",
      """{"type":"target-humidity","style":"buttons"}""",
      entity("humidifier.a", "on", """{"humidity":80,"min_humidity":30,"max_humidity":80}"""),
      "- 80 % + set_humidity(humidity=79) -",
    ),
    Case(
      "a number can be buttons",
      """{"type":"numeric-input","style":"buttons"}""",
      entity(
        "number.a",
        "21.5",
        """{"min":15,"max":30,"step":0.5,"unit_of_measurement":"°C"}""",
      ),
      "- 21.5 °C + set_value(value=21) set_value(value=22)",
    ),
    Case(
      "a select's options read as words",
      """{"type":"select-options"}""",
      entity("select.a", "ice_cream", """{"options":["ice_cream","Pie"]}"""),
      "[Ice cream:select_option(option=ice_cream)] Pie:select_option(option=Pie)",
    ),
    Case(
      "a switch switches",
      """{"type":"toggle"}""",
      entity("switch.a", "off"),
      "[Off:turn_off] On:turn_on",
    ),
    Case(
      "a sensor has no switch",
      """{"type":"toggle"}""",
      entity("sensor.a", "on"),
      null,
    ),
    Case(
      "a light's colour temperature is in kelvin",
      """{"type":"light-color-temp"}""",
      entity(
        "light.a",
        "on",
        """{"supported_color_modes":["color_temp"],"color_temp_kelvin":3000,
          "min_color_temp_kelvin":2000,"max_color_temp_kelvin":6535}""",
      ),
      "slider turn_on.color_temp_kelvin 2000..6535 by 1 at 3000 K",
    ),
    Case(
      "a cover's tilt opens and closes",
      """{"type":"cover-tilt"}""",
      entity("cover.a", "open", """{"current_tilt_position":100,"supported_features":112}"""),
      "Open tilt:- Stop tilt:stop_cover_tilt Close tilt:close_cover_tilt",
    ),
    Case(
      "a cover's tilt has a position",
      """{"type":"cover-tilt-position"}""",
      entity("cover.a", "open", """{"current_tilt_position":30,"supported_features":128}"""),
      "slider set_cover_tilt_position.tilt_position 0..100 by 1 at 30 %",
    ),
    Case(
      "a valve opens and closes",
      """{"type":"valve-open-close"}""",
      entity("valve.a", "open", """{"supported_features":3}"""),
      "Close:close_valve [Open:open_valve]",
    ),
    Case(
      "a player that only plays can't be stopped",
      """{"type":"media-player-playback","controls":["media_play_pause"]}""",
      entity("media_player.a", "playing", """{"supported_features":16384}"""),
      "Stop:-",
    ),
    Case(
      "a player that only pauses can't be started",
      """{"type":"media-player-playback","controls":["media_play_pause"]}""",
      entity("media_player.a", "paused", """{"supported_features":1}"""),
      "Play:-",
    ),
    Case(
      "a valve that only closes can't be opened",
      """{"type":"valve-open-close"}""",
      entity("valve.a", "open", """{"supported_features":2}"""),
      "Close:close_valve [Open:-]",
    ),
    Case(
      "a valve has a position",
      """{"type":"valve-position"}""",
      entity("valve.a", "open", """{"current_position":70,"supported_features":4}"""),
      "slider set_valve_position.position 0..100 by 1 at 70 %",
    ),
    Case(
      "a counter stops at its maximum",
      """{"type":"counter-actions"}""",
      entity("counter.a", "10", """{"minimum":0,"maximum":10}"""),
      "Decrement:decrement Reset:reset Increment:-",
    ),
    Case(
      "a running timer can restart pause or stop",
      """{"type":"timer-actions"}""",
      entity("timer.a", "active"),
      "Restart:start Pause:pause Cancel:cancel",
    ),
    Case(
      "an idle timer can only start",
      """{"type":"timer-actions"}""",
      entity("timer.a", "idle"),
      "Start:start Pause:- Cancel:-",
    ),
    Case(
      "a button has its own words",
      """{"type":"button","action_name":"Ring"}""",
      entity("button.a", "unknown"),
      "Ring:press",
    ),
    Case(
      "a scene is activated",
      """{"type":"button"}""",
      entity("scene.a", "unknown"),
      "Press:turn_on",
    ),
    Case(
      "an update installs with a backup when asked to",
      """{"type":"update-actions","backup":"yes"}""",
      entity(
        "update.a",
        "on",
        """{"latest_version":"2","in_progress":false,"supported_features":9}""",
      ),
      "Skip:skip Install:install(backup=true)",
    ),
    Case(
      "an update that is installing takes nothing",
      """{"type":"update-actions"}""",
      entity("update.a", "on", """{"in_progress":40,"supported_features":1}"""),
      "Skip:- Install:-",
    ),
    Case(
      "a water heater lists off first",
      """{"type":"water-heater-operation-modes"}""",
      entity(
        "water_heater.a",
        "eco",
        """{"operation_list":["electric","eco","off"],"supported_features":2}""",
      ),
      "[Eco:set_operation_mode(operation_mode=eco)] "
        .let { eco ->
          "Off:set_operation_mode(operation_mode=off) $eco" +
            "Electric:set_operation_mode(operation_mode=electric)"
        },
    ),
    Case(
      "an unavailable device's controls do nothing",
      """{"type":"lock-commands"}""",
      entity("lock.a", "unavailable"),
      "Lock:- Unlock:-",
    ),
    Case(
      "an unavailable fan's speeds do nothing",
      """{"type":"fan-speed"}""",
      entity("fan.a", "unavailable", FAN3),
      "[Off:-] Low:- Medium:- High:-",
    ),
    Case(
      "a control for another kind of device is left out",
      """{"type":"vacuum-commands"}""",
      entity("light.a", "on", """{"supported_features":12316}"""),
      null,
    ),
  )
}

private fun describe(feature: HaTileFeature?): String? =
  when (feature) {
    null -> null
    is HaTileFeature.Buttons ->
      feature.buttons.joinToString(" ") { "${it.label}:${describe(it.action)}" }
    is HaTileFeature.ModeSelect ->
      feature.options.joinToString(" ") {
        val text = "${it.label}:${describe(it.action)}"
        if (it.selected) "[$text]" else text
      }
    is HaTileFeature.NumberButtons ->
      "- ${feature.valueLabel} + ${describe(feature.decrement)} ${describe(feature.increment)}"
    is HaTileFeature.Slider -> {
      val set = feature.spec.action
      val at = set.min + set.ticks * set.step
      fun whole(value: Double) = kotlin.math.round(value).toInt()
      "slider ${set.service}.${set.field} ${whole(set.min)}.." +
        "${whole(set.min + set.maxTicks * set.step)} by ${whole(set.step)} at ${whole(at)} " +
        feature.spec.unit
    }
    is HaTileFeature.Menu -> "${feature.label} ▾ ${feature.value}: ${describe(feature.action)}"
    is HaTileFeature.Commands -> "commands"
  }

private fun describe(action: HaAction): String =
  when (action) {
    HaAction.None -> "-"
    is HaAction.MoreInfo -> "more info"
    is HaAction.CallService ->
      action.service +
        if (action.serviceData.isEmpty()) ""
        else
          action.serviceData.entries.joinToString(",", "(", ")") { (k, v) ->
            "$k=${v.toString().trim('"')}"
          }
    else -> action.toString()
  }

private fun entity(id: String, state: String, attributes: String = "{}") =
  EntityState(id, state, json(attributes))

private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private fun card(entityId: String, feature: String) =
  CardConfig("tile", json("""{"type":"tile","entity":"$entityId","features":[$feature]}"""))

private fun feature(feature: String, entity: EntityState): HaTileFeature? =
  TileContent.features(card(entity.entityId, feature), entity).singleOrNull()
