package ee.schimke.ha.rc.cards

import androidx.compose.ui.graphics.vector.ImageVector
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.rc.EntityChoice
import ee.schimke.ha.rc.cards.TileContent.number
import ee.schimke.ha.rc.cards.TileContent.string
import ee.schimke.ha.rc.cards.TileContent.stringListOrNull
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaSliderSpec
import ee.schimke.ha.rc.components.HaTileButton
import ee.schimke.ha.rc.components.HaTileFeature
import ee.schimke.ha.rc.components.HaTileModeOption
import ee.schimke.ha.rc.decimalPlaces
import ee.schimke.ha.rc.decimalSum
import ee.schimke.ha.rc.entityChoices
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.plainHalfUp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The tile features beyond a thermostat's and a cover's ([TileContent] has those), each after its
 * `hui-*-card-feature` in the Home Assistant frontend: which entities it draws for, which buttons
 * it offers and when each is disabled. Like them, a control the entity doesn't support is left out,
 * and one that makes no sense in the present state is drawn disabled ([HaAction.None]).
 *
 * A lock or alarm with a code is sent the command without one, as Home Assistant itself does when
 * the entity has a default code; without a default Home Assistant refuses the call. A document
 * can't ask for the code.
 */
internal object TileFeatureControls {

  /** [type]'s feature for [entity], or null when it isn't one of these or doesn't apply. */
  fun feature(type: String?, entity: EntityState, config: JsonObject): HaTileFeature? =
    when (type) {
      "fan-speed" -> fanSpeed(entity, config)
      "fan-oscillate" -> fanOscillate(entity)
      "lock-commands" -> lockCommands(entity)
      "lock-open-door" -> lockOpenDoor(entity)
      "alarm-modes" -> alarmModes(entity, config)
      "vacuum-commands" -> vacuumCommands(entity, config)
      "lawn-mower-commands" -> lawnMowerCommands(entity, config)
      "media-player-playback" -> mediaPlayback(entity, config)
      "media-player-volume-buttons" -> volumeButtons(entity, config)
      "humidifier-toggle" -> humidifierToggle(entity)
      "target-humidity" -> targetHumidity(entity, config)
      "toggle" -> toggle(entity)
      "light-color-temp" -> lightColorTemp(entity)
      "cover-tilt" -> coverTilt(entity)
      "cover-tilt-position" -> coverTiltPosition(entity)
      "valve-open-close" -> valveOpenClose(entity)
      "valve-position" -> valvePosition(entity)
      "counter-actions" -> counterActions(entity, config)
      "timer-actions" -> timerActions(entity, config)
      "button" -> button(entity, config)
      "update-actions" -> updateActions(entity, config)
      else -> choice(type, entity, config)
    }

  // --- fan ------------------------------------------------------------------------------------

  private const val FAN_SET_SPEED = 1
  private const val FAN_OSCILLATE = 2

  /** HA shows buttons for up to this many speeds (off included), and a slider above it. */
  private const val FAN_BUTTON_SPEEDS = 6

  /** Above this many speeds HA has no buttons, whatever the feature's `style`. */
  private const val FAN_DISCRETE_SPEEDS = 11

  private fun fanSpeed(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("fan") || !entity.supports(FAN_SET_SPEED)) return null
    val step = entity.fanStep
    val count = entity.fanSpeedCount
    val percentage = if (entity.isActive) entity.number("percentage") ?: 0.0 else 0.0
    if (fanSpeedIsSlider(entity, config)) {
      return slider(entity, "set_percentage", "percentage", "Speed", percentage, 0.0, 100.0, step)
    }
    val current = (percentage / step).roundToInt()
    val options =
      fanSpeedNames(count).mapIndexed { index, (label, icon) ->
        HaTileModeOption(
          label = label,
          icon = icon?.let(::mdi),
          selected = index == current,
          action = entity.set("set_percentage", "percentage", floor(index * step + 1e-9).toInt()),
        )
      }
    return HaTileFeature.ModeSelect(options, showIcons = true)
  }

  /**
   * Whether `fan-speed` draws a slider: HA's choice from the speeds the fan has and the `style`.
   */
  internal fun fanSpeedIsSlider(entity: EntityState, config: JsonObject): Boolean =
    when (config.string("style")) {
      "buttons" -> entity.fanSpeedCount > FAN_DISCRETE_SPEEDS
      "slider" -> entity.fanSpeedCount >= 3
      else -> entity.fanSpeedCount > FAN_BUTTON_SPEEDS
    }

  private val EntityState.fanStep: Double
    get() = number("percentage_step")?.takeIf { it > 0 } ?: 1.0

  /** The fan's speeds, off included. */
  private val EntityState.fanSpeedCount: Int
    get() = (100 / fanStep).roundToInt() + 1

  /** HA's names and glyphs for a fan of [count] speeds; a numbered speed shows its number. */
  private fun fanSpeedNames(count: Int): List<Pair<String, String?>> =
    listOf("Off" to "fan-off") +
      when (count) {
        2 -> listOf("On" to "fan")
        3 -> listOf("Low" to "fan-speed-1", "High" to "fan-speed-2")
        4 -> listOf("Low" to "fan-speed-1", "Medium" to "fan-speed-2", "High" to "fan-speed-3")
        else -> (1..<count).map { it.toString() to null }
      }

  private fun fanOscillate(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("fan") || !entity.supports(FAN_OSCILLATE)) return null
    val oscillating = entity.isTrue("oscillating")
    return HaTileFeature.ModeSelect(
      listOf(
        HaTileModeOption(
          "Don't oscillate",
          mdi("arrow-oscillating-off"),
          !oscillating,
          entity.set("oscillate", "oscillating", false),
        ),
        HaTileModeOption(
          "Oscillate",
          mdi("arrow-oscillating"),
          oscillating,
          entity.set("oscillate", "oscillating", true),
        ),
      ),
      showIcons = true,
    )
  }

  // --- lock and alarm -------------------------------------------------------------------------

  private const val LOCK_OPEN = 1
  private val LOCK_MOVING = setOf("opening", "unlocking", "locking")

  private fun lockCommands(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("lock")) return null
    fun canLeaveFor(state: String) =
      entity.isAssumed || (entity.state != state && entity.state !in LOCK_MOVING)
    return buttons(
      entity.button("Lock", "lock", "lock", canLeaveFor("locked")),
      entity.button("Unlock", "lock-open-variant", "unlock", canLeaveFor("unlocked")),
    )
  }

  /** HA's button turns to "Confirm" for a second tap; here the host asks the question. */
  private fun lockOpenDoor(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("lock") || !entity.supports(LOCK_OPEN)) return null
    val enabled = entity.isAssumed || (entity.state != "open" && entity.state !in LOCK_MOVING)
    val open = entity.button("Open door", null, "open", enabled)
    val action = open.action
    return buttons(
      if (action is HaAction.CallService)
        open.copy(action = action.copy(confirmation = ActionConfirmation("Open the door?")))
      else open,
    )
  }

  private class AlarmMode(
    val state: String,
    val label: String,
    val icon: String,
    val service: String,
    val feature: Int,
  )

  /** In the order HA's feature shows them, its `ALARM_MODES` reversed. */
  private val ALARM_MODES =
    listOf(
      AlarmMode("disarmed", "Disarmed", "shield-off", "alarm_disarm", 0),
      AlarmMode("armed_custom_bypass", "Custom", "shield", "alarm_arm_custom_bypass", 16),
      AlarmMode("armed_vacation", "Vacation", "airplane", "alarm_arm_vacation", 32),
      AlarmMode("armed_night", "Night", "moon-waning-crescent", "alarm_arm_night", 4),
      AlarmMode("armed_away", "Away", "lock", "alarm_arm_away", 2),
      AlarmMode("armed_home", "Home", "home", "alarm_arm_home", 1),
    )

  private fun alarmModes(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("alarm_control_panel")) return null
    if (entity.state in setOf("triggered", "arming", "pending")) {
      return buttons(entity.button("Disarm", "shield-off", "alarm_disarm"))
    }
    val supported = ALARM_MODES.filter { it.feature == 0 || entity.supports(it.feature) }
    val modes = supported.pick(config.stringListOrNull("modes")) { it.state }
    if (modes.isEmpty()) return null
    return HaTileFeature.ModeSelect(
      modes.map {
        HaTileModeOption(it.label, mdi(it.icon), entity.state == it.state, entity.call(it.service))
      },
      showIcons = true,
    )
  }

  // --- vacuum and mower -----------------------------------------------------------------------

  private const val VACUUM_PAUSE = 4
  private const val VACUUM_STOP = 8
  private const val VACUUM_RETURN_HOME = 16
  private const val VACUUM_LOCATE = 512
  private const val VACUUM_CLEAN_SPOT = 1024
  private const val VACUUM_STATE = 4096
  private const val VACUUM_START = 8192

  private fun vacuumCommands(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("vacuum")) return null
    val cleaning = entity.state == "cleaning" || entity.state == "on"
    return commands(config, "commands", listOf("start_pause", "stop", "return_home")) { command ->
      when (command) {
        "start_pause" ->
          when {
            !entity.supports(VACUUM_PAUSE or VACUUM_START) -> null
            // Older vacuums have one service for both, and report neither START nor STATE.
            !entity.supports(VACUUM_STATE or VACUUM_START) ->
              entity.button("Start or pause", "play-pause", "start_pause")
            cleaning && entity.supports(VACUUM_PAUSE) -> entity.button("Pause", "pause", "pause")
            else -> entity.button("Start", "play", "start", !cleaning)
          }
        "stop" ->
          entity
            .button("Stop", "stop", "stop", entity.state !in setOf("docked", "off", "idle"))
            .takeIf { entity.supports(VACUUM_STOP) }
        "clean_spot" ->
          entity.button("Clean spot", "target-variant", "clean_spot").takeIf {
            entity.supports(VACUUM_CLEAN_SPOT)
          }
        "locate" ->
          entity.button("Locate", "map-marker", "locate").takeIf { entity.supports(VACUUM_LOCATE) }
        "return_home" ->
          entity
            .button(
              "Return to dock",
              "home-import-outline",
              "return_to_base",
              entity.state != "returning",
            )
            .takeIf { entity.supports(VACUUM_RETURN_HOME) }
        else -> null
      }
    }
  }

  private const val MOWER_START = 1
  private const val MOWER_PAUSE = 2
  private const val MOWER_DOCK = 4
  private const val MOWER_STOP = 8

  private fun lawnMowerCommands(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("lawn_mower")) return null
    val mowing = entity.state == "mowing"
    return commands(config, "commands", listOf("start_pause", "stop", "dock")) { command ->
      when (command) {
        "start_pause" ->
          when {
            !entity.supports(MOWER_START or MOWER_PAUSE) -> null
            mowing && entity.supports(MOWER_PAUSE) -> entity.button("Pause", "pause", "pause")
            else ->
              entity.button(
                "Start mowing",
                "play",
                "start_mowing",
                !mowing && entity.supports(MOWER_START),
              )
          }
        "stop" ->
          entity.button("Stop", "stop", "stop", entity.state !in setOf("docked", "idle")).takeIf {
            entity.supports(MOWER_STOP)
          }
        "dock" ->
          entity
            .button(
              "Return to dock",
              "home-import-outline",
              "dock",
              entity.state != "docked",
            )
            .takeIf { entity.supports(MOWER_DOCK) }
        else -> null
      }
    }
  }

  // --- media player ---------------------------------------------------------------------------

  private const val MEDIA_PAUSE = 1
  private const val MEDIA_VOLUME_SET = 4
  private const val MEDIA_VOLUME_MUTE = 8
  private const val MEDIA_PREVIOUS = 16
  private const val MEDIA_NEXT = 32
  private const val MEDIA_TURN_ON = 128
  private const val MEDIA_TURN_OFF = 256
  private const val MEDIA_VOLUME_STEP = 1024
  private const val MEDIA_STOP = 4096
  private const val MEDIA_PLAY = 16384
  private const val MEDIA_SHUFFLE = 32768
  private const val MEDIA_REPEAT = 262144

  private val MEDIA_CONTROLS =
    listOf("power", "media_previous_track", "media_play_pause", "media_next_track")

  /** A player that can't tell its state gets a button for each direction, as in HA. */
  private val MEDIA_ASSUMED_CONTROLS =
    listOf(
      "turn_on",
      "turn_off",
      "media_previous_track",
      "media_play",
      "media_pause",
      "media_next_track",
    )

  private fun mediaPlayback(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("media_player")) return null
    val hide = config.string("hide_disabled_controls") == "true"
    val default = if (entity.isAssumed) MEDIA_ASSUMED_CONTROLS else MEDIA_CONTROLS
    return commands(config, "controls", default) { control ->
      mediaButton(entity, control)?.takeUnless { hide && it.action == HaAction.None }
    }
  }

  private fun mediaButton(entity: EntityState, control: String): HaTileButton? {
    val assumed = entity.isAssumed
    val active = entity.isActive
    val playing = entity.state == "playing"
    val hasMedia = playing || entity.state == "paused" || assumed
    fun button(
      feature: Int,
      label: String,
      icon: String,
      service: String,
      enabled: Boolean,
      data: Map<String, JsonElement> = emptyMap(),
    ) = entity.button(label, icon, service, enabled, data).takeIf { entity.supports(feature) }
    return when (control) {
      "turn_on" -> button(MEDIA_TURN_ON, "Turn on", "power-on", "turn_on", !active || assumed)
      "turn_off" -> button(MEDIA_TURN_OFF, "Turn off", "power-off", "turn_off", active || assumed)
      "power" ->
        if (active)
          button(
            MEDIA_TURN_ON or MEDIA_TURN_OFF,
            "Turn off",
            "power-standby",
            "turn_off",
            entity.supports(MEDIA_TURN_OFF),
          )
        else
          button(
            MEDIA_TURN_ON or MEDIA_TURN_OFF,
            "Turn on",
            "power-standby",
            "turn_on",
            entity.supports(MEDIA_TURN_ON),
          )
      "media_play" ->
        button(MEDIA_PLAY, "Play", "play", "media_play", assumed || (active && !playing))
      "media_pause" -> button(MEDIA_PAUSE, "Pause", "pause", "media_pause", playing || assumed)
      "media_play_pause" -> {
        val either = MEDIA_PLAY or MEDIA_PAUSE
        when {
          !playing ->
            button(either, "Play", "play", "media_play", active && entity.supports(MEDIA_PLAY))
          entity.supports(MEDIA_PAUSE) -> button(either, "Pause", "pause", "media_pause", true)
          else -> button(either, "Stop", "stop", "media_stop", entity.supports(MEDIA_STOP))
        }
      }
      "media_stop" -> button(MEDIA_STOP, "Stop", "stop", "media_stop", hasMedia)
      "media_previous_track" ->
        button(
          MEDIA_PREVIOUS,
          "Previous track",
          "skip-previous",
          "media_previous_track",
          hasMedia,
        )
      "media_next_track" ->
        button(MEDIA_NEXT, "Next track", "skip-next", "media_next_track", hasMedia)
      "volume_down" ->
        button(MEDIA_VOLUME_STEP, "Volume down", "volume-minus", "volume_down", active)
      "volume_up" -> button(MEDIA_VOLUME_STEP, "Volume up", "volume-plus", "volume_up", active)
      "volume_mute" -> {
        val muted = entity.isTrue("is_volume_muted")
        button(
          MEDIA_VOLUME_MUTE,
          if (muted) "Unmute" else "Mute",
          if (muted) "volume-off" else "volume-high",
          "volume_mute",
          active,
          mapOf("is_volume_muted" to JsonPrimitive(!muted)),
        )
      }
      "shuffle" -> {
        val shuffle = entity.isTrue("shuffle")
        button(
          MEDIA_SHUFFLE,
          if (shuffle) "Turn shuffle off" else "Shuffle",
          if (shuffle) "shuffle" else "shuffle-disabled",
          "shuffle_set",
          hasMedia,
          mapOf("shuffle" to JsonPrimitive(!shuffle)),
        )
      }
      "repeat" -> {
        val (icon, next) =
          when (entity.string("repeat")) {
            "one" -> "repeat-once" to "all"
            "all" -> "repeat" to "off"
            else -> "repeat-off" to "one"
          }
        button(
          MEDIA_REPEAT,
          "Repeat ${if (next == "off") "none" else next}",
          icon,
          "repeat_set",
          hasMedia,
          mapOf("repeat" to JsonPrimitive(next)),
        )
      }
      else -> null
    }
  }

  private fun volumeButtons(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("media_player") || !entity.supports(MEDIA_VOLUME_SET)) return null
    return stepper(
      entity,
      service = "volume_set",
      field = "volume_level",
      label = "Volume",
      value = entity.number("volume_level")?.let { (it * 100).roundToInt().toDouble() },
      min = 0.0,
      max = 100.0,
      step = config.number("step") ?: 5.0,
      unit = "%",
      scale = 0.01,
    )
  }

  // --- humidifier -----------------------------------------------------------------------------

  private const val CLIMATE_TARGET_HUMIDITY = 4

  private fun humidifierToggle(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("humidifier")) return null
    return onOff(entity, off = "power", on = "water-percent")
  }

  private fun targetHumidity(entity: EntityState, config: JsonObject): HaTileFeature? {
    val applies =
      entity.isIn("humidifier") ||
        (entity.isIn("climate") && entity.supports(CLIMATE_TARGET_HUMIDITY))
    if (!applies) return null
    val value = entity.number("humidity")
    val min = entity.number("min_humidity") ?: 0.0
    val max = entity.number("max_humidity") ?: 100.0
    val step = entity.number("target_humidity_step") ?: 1.0
    return if (config.string("style") == "buttons")
      stepper(
        entity,
        "set_humidity",
        "humidity",
        "Target humidity",
        value,
        min,
        max,
        step,
        unit = "%",
      )
    else slider(entity, "set_humidity", "humidity", "Target humidity", value, min, max, step)
  }

  // --- on / off -------------------------------------------------------------------------------

  private val TOGGLE_DOMAINS =
    setOf("switch", "input_boolean", "light", "fan", "siren", "automation")

  private fun toggle(entity: EntityState): HaTileFeature? {
    if (!entity.isIn(*TOGGLE_DOMAINS.toTypedArray())) return null
    val (off, on) =
      when (entity.domain) {
        "siren" -> "volume-off" to "volume-high"
        "light" -> "lightbulb-off" to "lightbulb-on"
        "fan" -> "fan-off" to "fan"
        else -> "power-off" to "power"
      }
    return onOff(entity, off, on)
  }

  /** HA's switch, as a choice of two: a tap on either side always says where it leads. */
  private fun onOff(entity: EntityState, off: String, on: String) =
    HaTileFeature.ModeSelect(
      listOf(
        HaTileModeOption("Off", mdi(off), entity.state == "off", entity.call("turn_off")),
        HaTileModeOption("On", mdi(on), entity.state == "on", entity.call("turn_on")),
      ),
      showIcons = true,
    )

  // --- light ----------------------------------------------------------------------------------

  private fun lightColorTemp(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("light")) return null
    val modes = entity.attributes.stringListOrNull("supported_color_modes").orEmpty()
    if ("color_temp" !in modes) return null
    val min = entity.number("min_color_temp_kelvin") ?: 2700.0
    val max = entity.number("max_color_temp_kelvin") ?: 6500.0
    return slider(
      entity,
      service = "turn_on",
      field = "color_temp_kelvin",
      label = "Color temperature",
      value = entity.number("color_temp_kelvin"),
      min = min,
      max = max,
      step = 1.0,
      unit = "K",
    )
  }

  // --- cover tilt and valve -------------------------------------------------------------------

  private const val COVER_OPEN_TILT = 16
  private const val COVER_CLOSE_TILT = 32
  private const val COVER_STOP_TILT = 64
  private const val COVER_SET_TILT = 128

  private fun coverTilt(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("cover")) return null
    if (!entity.supports(COVER_OPEN_TILT or COVER_CLOSE_TILT)) return null
    val tilt = entity.number("current_tilt_position")
    val openAt = entity.number("open_tilt_position") ?: 100.0
    val closedAt =
      entity.attributes.stringListOrNull("closed_tilt_positions")?.mapNotNull {
        it.toDoubleOrNull()
      } ?: listOf(0.0)
    return buttons(
      entity
        .button(
          "Open tilt",
          "arrow-top-right",
          "open_cover_tilt",
          entity.isAssumed || tilt != openAt,
        )
        .takeIf { entity.supports(COVER_OPEN_TILT) },
      entity.button("Stop tilt", "stop", "stop_cover_tilt").takeIf {
        entity.supports(COVER_STOP_TILT)
      },
      entity
        .button(
          "Close tilt",
          "arrow-bottom-left",
          "close_cover_tilt",
          entity.isAssumed || tilt !in closedAt,
        )
        .takeIf { entity.supports(COVER_CLOSE_TILT) },
    )
  }

  private fun coverTiltPosition(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("cover") || !entity.supports(COVER_SET_TILT)) return null
    val value = entity.number("current_tilt_position") ?: 0.0
    return slider(entity, "set_cover_tilt_position", "tilt_position", "Tilt position", value)
  }

  private const val VALVE_OPEN = 1
  private const val VALVE_CLOSE = 2
  private const val VALVE_SET_POSITION = 4
  private const val VALVE_STOP = 8

  private fun valveOpenClose(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("valve") || !entity.supports(VALVE_OPEN or VALVE_CLOSE)) return null
    val close = entity.button("Close", "valve-closed", "close_valve", entity.supports(VALVE_CLOSE))
    val open = entity.button("Open", "valve-open", "open_valve", entity.supports(VALVE_OPEN))
    if (entity.isAssumed || entity.state == "unknown") {
      return buttons(
        close.takeIf { entity.supports(VALVE_CLOSE) },
        entity.button("Stop", "stop", "stop_valve").takeIf { entity.supports(VALVE_STOP) },
        open.takeIf { entity.supports(VALVE_OPEN) },
      )
    }
    val isOpen = entity.state in setOf("open", "opening", "closing")
    return HaTileFeature.ModeSelect(
      listOf(
        HaTileModeOption(close.label, close.icon, entity.state == "closed", close.action),
        HaTileModeOption(open.label, open.icon, isOpen, open.action),
      ),
      showIcons = true,
    )
  }

  private fun valvePosition(entity: EntityState): HaTileFeature? {
    if (!entity.isIn("valve") || !entity.supports(VALVE_SET_POSITION)) return null
    val value = if (entity.state == "closed") 0.0 else entity.number("current_position") ?: 0.0
    return slider(entity, "set_valve_position", "position", "Position", value)
  }

  // --- helpers, updates and single buttons ----------------------------------------------------

  private fun counterActions(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("counter")) return null
    val value = entity.state.toDoubleOrNull()
    return commands(config, "actions", listOf("decrement", "reset", "increment")) { action ->
      when (action) {
        "decrement" ->
          entity.button("Decrement", "minus", action, value != entity.numberOrNaN("minimum"))
        "reset" -> entity.button("Reset", "restore", action)
        "increment" ->
          entity.button("Increment", "plus", action, value != entity.numberOrNaN("maximum"))
        else -> null
      }
    }
  }

  private fun timerActions(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("timer")) return null
    val active = entity.state == "active"
    val idle = entity.state == "idle"
    return commands(config, "actions", listOf("start", "pause", "cancel")) { action ->
      when (action) {
        // `timer.start` starts an idle timer, resumes a paused one and restarts a running one.
        "start" ->
          if (active) entity.button("Restart", "restart", action)
          else entity.button("Start", "play", action)
        "pause" -> entity.button("Pause", "pause", action, active)
        "cancel" -> entity.button("Cancel", "stop", action, !idle)
        "finish" -> entity.button("Finish", "flag-checkered", action, !idle)
        else -> null
      }
    }
  }

  private fun button(entity: EntityState, config: JsonObject): HaTileFeature? {
    val service =
      when (entity.domain) {
        "button",
        "input_button" -> "press"
        "scene",
        "script" -> "turn_on"
        else -> return null
      }
    return buttons(entity.button(config.string("action_name") ?: "Press", null, service))
  }

  private const val UPDATE_INSTALL = 1
  private const val UPDATE_BACKUP = 8

  private fun updateActions(entity: EntityState, config: JsonObject): HaTileFeature? {
    if (!entity.isIn("update") || !entity.supports(UPDATE_INSTALL)) return null
    val latest = entity.string("latest_version")
    val skipped = latest != null && entity.string("skipped_version") == latest
    val progress = entity.string("in_progress")
    val installing = progress != null && progress != "false"
    val available = entity.state == "on"
    val asks = entity.supports(UPDATE_BACKUP) && config.string("backup") == "ask"
    val backup = asks || entity.supports(UPDATE_BACKUP) && config.string("backup") == "yes"
    val install =
      entity.button(
        "Install",
        "cellphone-arrow-down",
        "install",
        (available || skipped) && !installing,
        if (backup) mapOf("backup" to JsonPrimitive(true)) else emptyMap(),
      )
    val action = install.action
    return buttons(
      entity.button("Skip", "cancel", "skip", available && !skipped && !installing),
      // HA's dialog can also install without a backup; a confirmation has one answer, the safe one.
      if (asks && action is HaAction.CallService)
        install.copy(
          action = action.copy(confirmation = ActionConfirmation("Back up, then install?")),
        )
      else install,
    )
  }

  // --- a list to choose from ------------------------------------------------------------------

  /**
   * The letters a row of equal buttons has room for on a tile half a phone wide: a longer list, or
   * longer words, would be cut short.
   */
  private const val MAX_SEGMENT_LETTERS = 20

  /** More icons than this leave each too narrow to tap. */
  private const val MAX_SEGMENT_ICONS = 5

  /** HA's water heater modes, in the order its feature shows them (`OPERATION_MODES` reversed). */
  private val WATER_HEATER_MODES =
    listOf("off", "high_demand", "performance", "eco", "heat_pump", "gas", "electric")

  private val WATER_HEATER_ICONS =
    mapOf(
      "off" to "power",
      "high_demand" to "finance",
      "performance" to "rocket-launch",
      "eco" to "leaf",
      "heat_pump" to "heat-wave",
      "gas" to "fire-circle",
      "electric" to "lightning-bolt",
    )

  private val FAN_DIRECTION_ICONS = mapOf("forward" to "rotate-right", "reverse" to "rotate-left")

  /** The feature's key for the options it is narrowed to, where that isn't its default. */
  private val CONFIG_KEYS =
    mapOf(
      "climate-preset-modes" to "preset_modes",
      "climate-fan-modes" to "fan_modes",
      "climate-swing-modes" to "swing_modes",
      "climate-swing-horizontal-modes" to "swing_horizontal_modes",
      "fan-preset-modes" to "preset_modes",
      "light-effect" to "effects",
      "humidifier-modes" to "modes",
      "water-heater-operation-modes" to "operation_modes",
      "vacuum-fan-speed" to "fan_speeds",
      "media-player-source" to "sources",
      "media-player-sound-mode" to "sound_modes",
      "select-options" to "options",
    )

  /**
   * HA's mode selects ([EntityChoice]). Its default is a menu, which a document can't open: a short
   * list draws as buttons, and a long one as a button that shows the current option and opens the
   * entity's details, where the rest are.
   */
  private fun choice(type: String?, entity: EntityState, config: JsonObject): HaTileFeature? {
    val choice = entityChoices(entity).firstOrNull { it.feature == type } ?: return null
    val ordered =
      if (type == "water-heater-operation-modes")
        choice.options.sortedBy { WATER_HEATER_MODES.indexOf(it) }
      else choice.options
    val options = ordered.pick(CONFIG_KEYS[type]?.let { config.stringListOrNull(it) }) { it }
    if (options.isEmpty()) return null
    val icons =
      when (type) {
        "water-heater-operation-modes" -> WATER_HEATER_ICONS
        "fan-direction" -> FAN_DIRECTION_ICONS
        else -> emptyMap()
      }
    val style = config.string("style")
    val showIcons = icons.isNotEmpty() && (style == null || style == "icons")
    val fits =
      when {
        style == "buttons" || style == "icons" -> true
        showIcons -> options.size <= MAX_SEGMENT_ICONS
        else -> options.size * options.maxOf { choice.textOf(it).length } <= MAX_SEGMENT_LETTERS
      }
    if (!fits) {
      return HaTileFeature.Menu(
        label = choice.label,
        value = choice.selected?.takeIf { entity.isAvailable }?.let(choice::textOf),
        action = if (entity.isUsable) HaAction.MoreInfo(entity.entityId) else HaAction.None,
      )
    }
    return HaTileFeature.ModeSelect(
      options.map { option ->
        HaTileModeOption(
          label = choice.textOf(option),
          icon = icons[option]?.let(::mdi),
          selected = option == choice.selected,
          action = if (entity.isUsable) choice.choose(option) else HaAction.None,
        )
      },
      showIcons = showIcons,
    )
  }

  // --- shared ---------------------------------------------------------------------------------

  /**
   * A slider over [min] … [max] in whole [step]s, resting at [value] (at [min] without one). A
   * range that isn't a multiple of the step stops short of [max] rather than overshoot it (0 … 11
   * by 4 reaches 8).
   */
  fun slider(
    entity: EntityState,
    service: String,
    field: String,
    label: String,
    value: Double?,
    min: Double = 0.0,
    max: Double = 100.0,
    step: Double = 1.0,
    unit: String = "%",
    scale: Double = 1.0,
    decimals: Int = 0,
    available: Boolean = entity.isUsable,
  ): HaTileFeature.Slider? {
    if (step <= 0) return null
    // The hair absorbs float error in a range that is a multiple (0.1 steps up to 1.0).
    val maxTicks = floor((max - min) / step + 1e-9).toInt()
    // Past a few thousand steps a pixel moves more than one: still settable, not by the step.
    if (maxTicks !in 1..100_000) return null
    val ticks = kotlin.math.round(((value ?: min) - min) / step).toInt().coerceIn(0, maxTicks)
    return HaTileFeature.Slider(
      HaSliderSpec(
        HaAction.SetValue(
          domain = entity.domain,
          service = service,
          entityId = entity.entityId,
          field = field,
          min = min,
          step = step,
          maxTicks = maxTicks,
          from = ticks,
          ticks = ticks,
          scale = scale,
        ),
        label = label,
        unit = unit,
        decimals = decimals,
        available = available,
      ),
    )
  }

  /**
   * HA's `ha-control-number-buttons`: − value +, a [step] either way within [min] … [max]. The
   * buttons are disabled without a [value] to step from.
   */
  fun stepper(
    entity: EntityState,
    service: String,
    field: String,
    label: String,
    value: Double?,
    min: Double,
    max: Double,
    step: Double,
    unit: String,
    scale: Double = 1.0,
  ): HaTileFeature.NumberButtons? {
    if (step <= 0) return null
    if (value == null || !entity.isUsable) {
      return HaTileFeature.NumberButtons("—", HaAction.None, HaAction.None, label)
    }
    // Enough places for the value as well as the step: 4.25 by 0.5 is still 4.25.
    val digits = maxOf(places(step), places(value).coerceAtMost(3))
    fun setTo(to: Double): HaAction {
      val rounded = plainHalfUp(to * scale, if (scale == 1.0) digits else digits + 2).toDouble()
      val number =
        if (rounded == floor(rounded)) JsonPrimitive(rounded.toLong()) else JsonPrimitive(rounded)
      return HaAction.CallService(
        entity.domain,
        service,
        entity.entityId,
        JsonObject(mapOf(field to number)),
      )
    }
    return HaTileFeature.NumberButtons(
      valueLabel = "${plainHalfUp(value, digits)} $unit".trim(),
      decrement =
        if (value <= min) HaAction.None else setTo(decimalSum(value, -step).coerceAtLeast(min)),
      increment =
        if (value >= max) HaAction.None else setTo(decimalSum(value, step).coerceAtMost(max)),
      description = label,
    )
  }

  /** The decimal places [value] is written with: none for a whole number. */
  fun places(value: Double): Int = if (value == floor(value)) 0 else decimalPlaces(value)

  /**
   * The buttons for the feature's own [key] list (else [default]), skipping what [button] can't.
   */
  private fun commands(
    config: JsonObject,
    key: String,
    default: List<String>,
    button: (String) -> HaTileButton?,
  ): HaTileFeature? = buttons(*(config.stringListOrNull(key) ?: default).map(button).toTypedArray())

  private fun buttons(vararg buttons: HaTileButton?): HaTileFeature? =
    buttons.filterNotNull().takeIf { it.isNotEmpty() }?.let { HaTileFeature.Buttons(it) }

  private fun EntityState.button(
    label: String,
    icon: String?,
    service: String,
    enabled: Boolean = true,
    data: Map<String, JsonElement> = emptyMap(),
  ) =
    HaTileButton(
      label,
      icon?.let(::mdi),
      if (enabled) call(service, data) else HaAction.None,
    )

  private fun EntityState.call(
    service: String,
    data: Map<String, JsonElement> = emptyMap(),
  ): HaAction =
    if (state == "unavailable") HaAction.None
    else HaAction.CallService(domain, service, entityId, JsonObject(data))

  private fun EntityState.set(service: String, field: String, value: Any): HaAction =
    call(
      service,
      mapOf(field to if (value is Boolean) JsonPrimitive(value) else JsonPrimitive(value as Int)),
    )

  /** [selected]'s entries in its own order (HA's `filterModes`), or all without one. */
  private fun <T> List<T>.pick(selected: List<String>?, key: (T) -> String): List<T> =
    selected?.mapNotNull { name -> firstOrNull { key(it) == name } } ?: this

  private fun mdi(name: String): ImageVector =
    requireNotNull(HaIconMap.mdi(name)) { "mdi:$name is not an icon" }

  private val EntityState.domain: String
    get() = entityId.substringBefore('.')

  private fun EntityState.isIn(vararg domains: String): Boolean = domain in domains

  /** Any of [features]' bits; an entity that reports none supports nothing, as in HA. */
  private fun EntityState.supports(features: Int): Boolean =
    (number("supported_features")?.toInt() ?: 0) and features != 0

  private fun EntityState.isTrue(attribute: String): Boolean = string(attribute) == "true"

  private val EntityState.isAssumed: Boolean
    get() = isTrue("assumed_state")

  private val EntityState.isAvailable: Boolean
    get() = HaLiveBindings.isAvailable(state)

  /** HA disables a control only while its entity is `unavailable`: an `unknown` one can be set. */
  private val EntityState.isUsable: Boolean
    get() = state != "unavailable"

  /** HA's `stateActive`, for the domains here. */
  private val EntityState.isActive: Boolean
    get() = isAvailable && state != "off" && state != "standby"

  /** [attribute]'s number, or one equal to nothing. */
  private fun EntityState.numberOrNaN(attribute: String): Double = number(attribute) ?: Double.NaN

  private fun JsonObject.number(key: String): Double? = string(key)?.toDoubleOrNull()
}
