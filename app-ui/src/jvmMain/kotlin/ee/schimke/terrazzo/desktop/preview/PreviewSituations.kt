package ee.schimke.terrazzo.desktop.preview

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.cardEntityIds
import kotlin.time.Duration.Companion.hours
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A name for a set of states a card is drawn with, and whether anyone made them up. */
internal class Situation(
  val name: String,
  val snapshot: HaSnapshot,
  /** Its names are long on purpose, so one that ends in "…" is the card coping, not failing. */
  val longNames: Boolean = false,
)

/** What a preview draws besides the states it was given: `--situations`. */
internal sealed interface Situations {
  /** [Auto] for a draft of one card, which is one being designed; [Given] for a dashboard. */
  data object Default : Situations

  /** Only the states given. */
  data object Given : Situations

  /** Those the app makes up for each kind of entity. */
  data object Auto : Situations

  /** The agent's own, by name: states laid over those given. */
  class Own(val states: Map<String, PreviewStates>) : Situations
}

/**
 * The agent's own situations: `{"Heating": {"climate.hall": {"state": "heat", "attributes": …}}}`,
 * each in any form `--states` takes.
 */
internal fun parseSituations(text: String): Situations.Own {
  val root =
    parsePreviewJson(text, "The situations") as? JsonObject
      ?: throw PreviewInputException("The situations must be an object of states, by name.")
  if (root.isEmpty()) throw PreviewInputException("The situations are empty.")
  return Situations.Own(root.mapValues { (_, states) -> parsePreviewStates(states.toString()) })
}

/** The [card]'s situations on top of [given], the given states first. */
internal fun situationsFor(
  card: CardConfig,
  given: HaSnapshot,
  situations: Situations,
): List<Situation> {
  val now = Situation(GIVEN_SITUATION, given)
  return when (situations) {
    Situations.Default,
    Situations.Given -> listOf(now)
    is Situations.Own ->
      listOf(now) +
        situations.states.map { (name, states) ->
          Situation(name, given.over(states.snapshot.states))
        }
    Situations.Auto -> listOf(now) + autoSituations(card, given)
  }
}

internal const val GIVEN_SITUATION = "Now"

/**
 * [states] laid over this snapshot. An entity keeps the attributes a situation doesn't name, so a
 * situation can say only what differs: `{"state": "off"}`.
 */
private fun HaSnapshot.over(changed: Map<String, EntityState>): HaSnapshot =
  copy(
    states =
      states +
        changed.mapValues { (id, state) ->
          val before = states[id] ?: return@mapValues state
          state.copy(
            attributes = JsonObject(before.attributes + state.attributes),
            lastChanged = state.lastChanged ?: before.lastChanged,
            lastUpdated = state.lastUpdated ?: before.lastUpdated,
          )
        },
  )

/** One entity's change in a made-up situation. */
private class Change(val state: String, vararg val attributes: Pair<String, Any?>)

private fun change(state: String, vararg attributes: Pair<String, Any?>) =
  Change(state, *attributes)

/**
 * The situations a kind of entity goes through, which a design is most often wrong in: each named
 * for what a person would see. The first entity on the card decides which are drawn.
 */
private fun situationsOf(entity: EntityState): Map<String, Change> {
  val domain = entity.entityId.substringBefore('.')
  fun modes(name: String): List<String> =
    (entity.attributes[name] as? JsonArray).orEmpty().mapNotNull {
      (it as? JsonPrimitive)?.contentOrNull
    }
  return when (domain) {
    "climate",
    "water_heater" ->
      buildMap {
        put(
          "Heating",
          change("heat", "hvac_action" to "heating", "current_temperature" to 17.5),
        )
        put("Idle", change("heat", "hvac_action" to "idle", "current_temperature" to 21.5))
        if ("cool" in modes("hvac_modes"))
          put("Cooling", change("cool", "hvac_action" to "cooling", "current_temperature" to 26.5))
        put("Off", change("off", "hvac_action" to "off", "temperature" to null))
      }
    "cover",
    "valve" ->
      mapOf(
        "Open" to change("open", "current_position" to 100),
        "Closing" to change("closing", "current_position" to 40),
        "Closed" to change("closed", "current_position" to 0),
      )
    "lock" ->
      mapOf(
        "Locked" to change("locked"),
        "Unlocked" to change("unlocked"),
        "Jammed" to change("jammed"),
      )
    "alarm_control_panel" ->
      mapOf(
        "Disarmed" to change("disarmed"),
        "Armed" to change("armed_away"),
        "Triggered" to change("triggered"),
      )
    "person",
    "device_tracker" -> mapOf("Home" to change("home"), "Away" to change("not_home"))
    "media_player" ->
      mapOf(
        "Playing" to
          change(
            "playing",
            "media_title" to "A Song With Quite a Long Title",
            "media_artist" to "The Example Band",
          ),
        "Idle" to change("idle", "media_title" to null, "media_artist" to null),
      )
    "vacuum",
    "lawn_mower" -> mapOf("Working" to change("cleaning"), "Fault" to change("error"))
    "light" ->
      mapOf(
        "On" to change("on", "brightness" to 204),
        "Off" to change("off", "brightness" to null),
      )
    "sensor",
    "number",
    "input_number",
    "counter" -> {
      val unit = (entity.attributes["unit_of_measurement"] as? JsonPrimitive)?.contentOrNull
      when {
        entity.state.toDoubleOrNull() == null -> emptyMap()
        unit == "%" -> mapOf("Lowest" to change("0"), "Highest" to change("100"))
        unit == "°C" || unit == "°F" ->
          mapOf("Freezing" to change("-12.5"), "Hot" to change("38.5"))
        else -> mapOf("Zero" to change("0"), "Large number" to change("12345.6"))
      }
    }
    "binary_sensor",
    "switch",
    "fan",
    "humidifier",
    "siren",
    "input_boolean",
    "automation",
    "update" -> mapOf("On" to change("on"), "Off" to change("off"))
    else -> emptyMap()
  }
}

private fun autoSituations(card: CardConfig, given: HaSnapshot): List<Situation> {
  val entities = cardEntityIds(card).mapNotNull(given.states::get)
  if (entities.isEmpty()) return emptyList()
  val lead = entities.first().entityId.substringBefore('.')
  val alike = entities.filter { it.entityId.substringBefore('.') == lead }
  val byEntity = alike.associateWith(::situationsOf)
  val names = byEntity.values.flatMap { it.keys }.distinct()
  fun with(name: String, longNames: Boolean = false, change: (EntityState) -> EntityState?) =
    Situation(
      name,
      given.copy(
        states = given.states + entities.mapNotNull(change).associateBy { it.entityId },
      ),
      longNames,
    )
  return names.map { name -> with(name) { entity -> byEntity[entity]?.get(name)?.on(entity) } } +
    with("Unavailable") { entity ->
      // As Home Assistant drops them: an entity that has gone keeps only what describes it.
      entity.copy(
        state = "unavailable",
        attributes = JsonObject(entity.attributes.filterKeys { it in KEPT_WHEN_UNAVAILABLE }),
      )
    } +
    with("Long name", longNames = true) { entity ->
      entity.copy(
        attributes =
          JsonObject(
            entity.attributes +
              ("friendly_name" to JsonPrimitive("Upstairs guest bedroom ${entity.plainName()}")),
          ),
      )
    }
}

private val KEPT_WHEN_UNAVAILABLE =
  setOf(
    "friendly_name",
    "device_class",
    "unit_of_measurement",
    "icon",
    "supported_features",
    "hvac_modes",
    "min_temp",
    "max_temp",
    "options",
  )

private fun Change.on(entity: EntityState): EntityState {
  val attributes = entity.attributes.toMutableMap<String, JsonElement>()
  for ((name, value) in this.attributes) {
    when (value) {
      null -> attributes -= name
      is Number -> attributes[name] = JsonPrimitive(value)
      else -> attributes[name] = JsonPrimitive(value.toString())
    }
  }
  return entity.copy(state = state, attributes = JsonObject(attributes))
}

private fun EntityState.plainName(): String =
  (attributes["friendly_name"] as? JsonPrimitive)?.contentOrNull ?: nameFromId(entityId)

private fun nameFromId(id: String): String =
  id.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() }

/**
 * This snapshot with a believable state for each of [ids] it hasn't one for: a card can be designed
 * and checked with no home at all. A state it was given is never touched.
 */
internal fun HaSnapshot.withMadeUpStates(ids: Collection<String>, clock: HaClock): HaSnapshot =
  copy(
    states = states + ids.filter { it !in states }.associateWith { madeUpState(it, clock) },
  )

/** An ordinary state for [id], from its domain and, for a sensor, what its name says it reads. */
internal fun madeUpState(id: String, clock: HaClock): EntityState {
  val domain = id.substringBefore('.')
  val name = id.substringAfter('.')
  fun named(vararg words: String) = words.any { it in name }
  val made =
    when (domain) {
      "climate" ->
        change(
          "heat",
          "hvac_action" to "heating",
          "current_temperature" to 19.5,
          "temperature" to 21,
          "min_temp" to 7,
          "max_temp" to 35,
          "target_temp_step" to 0.5,
          "supported_features" to 1,
        )
      "water_heater" -> change("eco", "current_temperature" to 48, "temperature" to 55)
      "humidifier" ->
        change("on", "current_humidity" to 45, "humidity" to 55, "action" to "humidifying")
      "light" -> change("on", "brightness" to 204)
      "cover",
      "valve" ->
        change(
          "open",
          "current_position" to 100,
          "supported_features" to 15,
          "device_class" to if (named("garage", "gate", "door")) "garage" else "blind",
        )
      "lock" -> change("locked")
      "alarm_control_panel" -> change("disarmed")
      "person",
      "device_tracker" -> change("home")
      "media_player" ->
        change("playing", "media_title" to "A Song", "media_artist" to "The Example Band")
      "vacuum",
      "lawn_mower" -> change("docked", "battery_level" to 82)
      "weather" ->
        change("partlycloudy", "temperature" to 18, "humidity" to 62, "temperature_unit" to "°C")
      "sun" -> change("above_horizon")
      "camera" -> change("idle")
      "timer" -> change("idle", "duration" to "0:15:00")
      "binary_sensor" ->
        when {
          named("door") -> change("off", "device_class" to "door")
          named("window") -> change("off", "device_class" to "window")
          named("motion", "presence") -> change("on", "device_class" to "motion")
          else -> change("off")
        }
      "sensor",
      "number",
      "input_number" ->
        when {
          named("temp") -> change("21.4", *measured("temperature", "°C"))
          named("humid") -> change("48", *measured("humidity", "%"))
          named("battery") -> change("82", *measured("battery", "%"))
          named("energy") -> change("12.3", *measured("energy", "kWh"))
          named("power", "watt") -> change("640", *measured("power", "W"))
          named("co2") -> change("612", *measured("carbon_dioxide", "ppm"))
          named("illumin", "lux") -> change("320", *measured("illuminance", "lx"))
          else -> change("42")
        }
      "input_datetime" -> change("07:30:00")
      "select",
      "input_select" -> change("Auto")
      "event",
      "button",
      "scene",
      "script",
      "automation",
      "switch",
      "fan",
      "input_boolean" -> change("on")
      else -> change("on")
    }
  val at = clock.now() - 2.hours
  val bare = EntityState(id, "", JsonObject(emptyMap()), lastChanged = at, lastUpdated = at)
  val filled = made.on(bare)
  val lists =
    if (domain == "climate")
      mapOf("hvac_modes" to JsonArray(listOf("off", "heat").map(::JsonPrimitive)))
    else emptyMap()
  return filled.copy(
    attributes =
      JsonObject(filled.attributes + lists + ("friendly_name" to JsonPrimitive(nameFromId(id)))),
  )
}

private fun measured(deviceClass: String, unit: String): Array<Pair<String, Any?>> =
  arrayOf("device_class" to deviceClass, "unit_of_measurement" to unit)
