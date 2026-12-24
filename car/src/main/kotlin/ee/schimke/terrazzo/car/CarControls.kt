package ee.schimke.terrazzo.car

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.parseActionConfirmation
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * What tapping a tile does: one service call on its own entity.
 *
 * It says what it will do ([label], "Close garage door") and calls exactly that service, never
 * `toggle`: a car on a poor connection may be showing a state from a while ago, and a second tap on
 * a door that already moved must not send it the other way.
 */
data class CarControl(
  /** "Close", for a button beside the question. */
  val verb: String,
  val label: String,
  val service: String,
  val entityId: String,
  /** What to ask before doing it, or null to do it on the tap. */
  val question: String? = null,
) {
  val domain: String
    get() = entityId.substringBefore('.')
}

private val SWITCHED = setOf("light", "switch", "fan", "input_boolean", "humidifier")

/** What these do is up to whoever made them, and nothing in their state says. */
private val UNKNOWN_EFFECT = setOf("button", "input_button", "script")

/**
 * The control a car offers for [entity] now, or null to only show it. Google's rules for home apps
 * allow one-touch controls (on and off, open and close, run a scene) and no adjusting, so nothing
 * here sets a brightness or a temperature. Anything that opens the house, changes the heating,
 * can't be told from here what it does (a button or a script may move the garage door), or that the
 * dashboard's author wants confirmed ([config]'s `confirmation:`) asks first. Alarms and locks that
 * want a code are for the phone.
 */
internal fun carControl(
  entity: EntityState,
  name: String,
  config: JsonObject,
  snapshot: HaSnapshot,
): CarControl? {
  val state = entity.state
  if (state == HaLiveBindings.UNAVAILABLE) return null
  // The author made the card one that does nothing.
  if ((config["tap_action"] as? JsonObject)?.text("action") == "none") return null
  val domain = entity.entityId.substringBefore('.')
  val (verb, service) =
    when (domain) {
      in SWITCHED ->
        when (state) {
          "on" -> "Turn off" to "turn_off"
          "off" -> "Turn on" to "turn_on"
          else -> return null
        }
      "cover" ->
        when (state) {
          "opening",
          "closing" -> if (entity.has(COVER_STOP)) "Stop" to "stop_cover" else return null
          "open" -> if (entity.has(COVER_CLOSE)) "Close" to "close_cover" else return null
          "closed" -> if (entity.has(COVER_OPEN)) "Open" to "open_cover" else return null
          else -> return null
        }
      "lock" ->
        when {
          entity.attributes.text("code_format") != null -> return null
          state == "locked" -> "Unlock" to "unlock"
          state == "unlocked" -> "Lock" to "lock"
          else -> return null
        }
      "climate" ->
        when {
          state == "off" -> if (entity.has(CLIMATE_TURN_ON)) "Turn on" to "turn_on" else return null
          entity.has(CLIMATE_TURN_OFF) -> "Turn off" to "turn_off"
          else -> return null
        }
      "scene",
      "script" -> "Run" to "turn_on"
      "button",
      "input_button" -> "Press" to "press"
      else -> return null
    }
  val label = "$verb $name"
  val asked =
    listOf("tap_action", "icon_tap_action").firstNotNullOfOrNull {
      parseActionConfirmation(config[it] as? JsonObject)
    }
  val highRisk =
    HighRiskActions.isHighRisk(HaAction.CallService(domain, service, entity.entityId), snapshot)
  return CarControl(
    verb = verb,
    label = label,
    service = service,
    entityId = entity.entityId,
    question =
      when {
        asked != null -> asked.text ?: "$label?"
        highRisk || domain == "climate" || domain in UNKNOWN_EFFECT -> "$label?"
        else -> null
      },
  )
}

/** Whether the entity says it can do [feature]; one that lists no features isn't held to any. */
private fun EntityState.has(feature: Long): Boolean {
  val features = (attributes["supported_features"] as? JsonPrimitive)?.longOrNull ?: return true
  return features and feature != 0L
}

// Home Assistant's CoverEntityFeature and ClimateEntityFeature bits.
private const val COVER_OPEN = 1L
private const val COVER_CLOSE = 2L
private const val COVER_STOP = 8L
private const val CLIMATE_TURN_OFF = 128L
private const val CLIMATE_TURN_ON = 256L
