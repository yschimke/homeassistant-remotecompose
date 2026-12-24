package ee.schimke.terrazzo.tv.dashboard

import android.util.Log
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.terrazzo.core.session.CoverCommand
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.shared.CHAT_READ_ONLY_DOMAINS
import ee.schimke.terrazzo.shared.CardControl
import ee.schimke.terrazzo.shared.CardControls
import ee.schimke.terrazzo.shared.cardControls
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

private val SWITCHED = setOf("light", "switch", "fan", "input_boolean", "humidifier")

/**
 * What the TV can do to [entityId], as buttons: on and off, a cover's three, a light's brightness,
 * a thermostat's set point and mode, a player's transport and volume, and running a scene or
 * script. Null for anything only shown. Locks and alarms are always only shown, as in the chat: a
 * remote says nothing about who holds it.
 */
internal fun entityControls(entityId: String, snapshot: HaSnapshot): CardControls? {
  val entity = snapshot.states[entityId] ?: return null
  if (entity.domain in CHAT_READ_ONLY_DOMAINS || entity.state == "unavailable") return null
  val shared =
    when (entity.domain) {
      "climate" -> CardTypes.THERMOSTAT
      "humidifier" -> CardTypes.HUMIDIFIER
      "media_player" -> CardTypes.MEDIA_CONTROL
      else -> null
    }?.let { type ->
      cardControls(
        CardConfig(type, JsonObject(mapOf("entity" to JsonPrimitive(entityId)))),
        snapshot,
      )
    }
  val primary =
    when (entity.domain) {
      in SWITCHED -> onOff(entity)
      "cover" -> cover(entity)
      "scene",
      "script" -> listOf(run(entity, "turn_on", "Run"))
      "button",
      "input_button" -> listOf(run(entity, "press", "Press"))
      else -> emptyList()
    }
  val all =
    CardControls(
      reading = shared?.reading,
      primary = primary + shared?.primary.orEmpty(),
      secondary = if (entity.domain == "light") brightness(entity) else shared?.secondary.orEmpty(),
    )
  return all.takeUnless { it.isEmpty }
}

private fun call(
  entity: EntityState,
  service: String,
  data: Map<String, JsonPrimitive> = emptyMap(),
) = HaAction.CallService(entity.domain, service, entity.entityId, JsonObject(data))

private fun run(entity: EntityState, service: String, label: String) =
  CardControl(label, label, call(entity, service))

private fun onOff(entity: EntityState) =
  listOf(
    CardControl("Turn on", "On", call(entity, "turn_on"), selected = entity.state == "on"),
    CardControl("Turn off", "Off", call(entity, "turn_off"), selected = entity.state == "off"),
  )

private fun cover(entity: EntityState) =
  listOf(
    CardControl("Open", "Open", call(entity, "open_cover").takeIf { entity.state != "open" }),
    CardControl("Stop", "Stop", call(entity, "stop_cover").takeIf { entity.state.endsWith("ing") }),
    CardControl("Close", "Close", call(entity, "close_cover").takeIf { entity.state != "closed" }),
  )

private fun brightness(entity: EntityState): List<CardControl> {
  val now = (entity.attributes["brightness"] as? JsonPrimitive)?.doubleOrNull ?: return emptyList()
  val percent = (now / 255 * 100).roundToInt()
  fun set(value: Int) =
    call(entity, "turn_on", mapOf("brightness_pct" to JsonPrimitive(value.coerceIn(1, 100))))
  return listOf(
    CardControl("Dimmer", "Dimmer", set(percent - BRIGHTNESS_STEP).takeIf { percent > 1 }),
    CardControl("Brighter", "Brighter", set(percent + BRIGHTNESS_STEP).takeIf { percent < 100 }),
  )
}

private const val BRIGHTNESS_STEP = 20

/** Whether [entity] draws a chart worth a TV's room: a reading, or something that switches. */
internal fun hasHistory(entity: EntityState): Boolean =
  entity.domain in setOf("sensor", "binary_sensor", "climate", "cover", "input_number") ||
    entity.domain in SWITCHED

/**
 * Runs [action], one of [entityControls]'s, in [session]; false when Home Assistant refused it. The
 * demo home, which has no Home Assistant, changes in place.
 */
internal suspend fun runControl(
  session: HaSession,
  action: HaAction.CallService,
  snapshot: HaSnapshot,
): Boolean {
  if (session is DemoHaSession) {
    session.runDemo(action, snapshot)
    return true
  }
  return try {
    session.callService(action.domain, action.service, action.entityId, action.serviceData)
    true
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Log.w("EntityControls", "${action.domain}.${action.service} failed", e)
    false
  }
}

private fun DemoHaSession.runDemo(action: HaAction.CallService, snapshot: HaSnapshot) {
  val entity = action.entityId?.let { snapshot.states[it] } ?: return
  when (action.service) {
    "turn_on" -> if (entity.state == "off") actionRouter.applyToggle(entity.entityId, "off")
    "turn_off" -> if (entity.state == "on") actionRouter.applyToggle(entity.entityId, "on")
    "open_cover",
    "close_cover",
    "stop_cover" ->
      actionRouter.requestCover(
        entity.entityId,
        when (action.service) {
          "open_cover" -> CoverCommand.Open
          "close_cover" -> CoverCommand.Close
          else -> CoverCommand.Stop
        },
        nowMs = System.currentTimeMillis(),
        currentPosition =
          (entity.attributes["current_position"] as? JsonPrimitive)?.longOrNull?.toInt()
            ?: if (entity.state == "open") 100 else 0,
      )
    else -> actionRouter.applySetPoint(entity.entityId, action.service, action.serviceData)
  }
}
