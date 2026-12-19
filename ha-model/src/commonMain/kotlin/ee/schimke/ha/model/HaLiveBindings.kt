package ee.schimke.ha.model

import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Host-side derivations for the live named-binding wire contract.
 *
 * A captured `.rc` document carries named bindings (`<entityId>.state`, `<entityId>.is_on`,
 * `<entityId>.numeric_state`, `<entityId>.state_int`, …) that a running player updates by name
 * without a re-encode. Every host that pushes those updates — the in-process dashboard player
 * (`CachedCardPreview`) and the add-on server stream (`StreamRoute`) — must derive the same values
 * from the same entity state, or the same document would show different things depending on who fed
 * it.
 *
 * This object is that single source of truth for the *value* side of the contract. The *name* side
 * lives in `LiveValues` (rc-components), which bakes the matching names into the document at
 * capture time.
 *
 * Keep these in lockstep: a binding a converter bakes is only "live" if the host can reproduce its
 * value here from the snapshot alone (no card config). Bindings whose value is formatted, derived,
 * or structural — anything the host can't reproduce — must instead be refreshed by a document
 * re-encode (see `CardConverter.dataSignature`).
 */
object HaLiveBindings {

  /**
   * Whether the entity is in its active / on-like state ↔ `<entityId>.is_on`. Converters bake the
   * initial accent from [HaEntity.isActive], so the pushed value must come from the same place: a
   * heating thermostat, an open cover, a locked lock or a playing media player is active even
   * though its state isn't literally `"on"`. Domains without a modelled active concept (valves,
   * scenes, …) fall back to `"on"` or `"open"`. Converters seed `<id>.is_on` from this same
   * function, so the first push never changes an accent the document already shows.
   */
  fun isOn(entityId: String, state: String): Boolean =
    EntityState(entityId, state).toTyped().isActive ?: (state == "on" || state == "open")

  /**
   * Whether the entity reports a real state ↔ `<entityId>.is_available`: false for HA's
   * `unavailable` and `unknown`. Cards dim an entity that isn't available and drop its on/off
   * accent for a neutral one (design principle 7: an unavailable value looks unavailable), so the
   * host pushes this alongside `is_on` and an entity going offline, or coming back, restyles
   * without a re-encode.
   */
  fun isAvailable(state: String): Boolean = state != UNAVAILABLE && state != UNKNOWN

  /** HA's state for an entity whose integration can't reach it. */
  const val UNAVAILABLE: String = "unavailable"

  /** HA's state for an entity that has never reported a value. */
  const val UNKNOWN: String = "unknown"

  /**
   * Parsed numeric form of an entity's primary state ↔ `<entityId>.numeric_state`. Gauges / arcs
   * bind this and compute their sweep in-document, so pushing the raw number keeps them live
   * without a re-encode. Non-numeric or non-finite states (e.g. `"on"`, `"unavailable"`) have no
   * numeric form and return null.
   */
  fun numericState(state: String): Float? = state.toFloatOrNull()?.takeIf { it.isFinite() }

  /**
   * When the entity's state last changed ↔ `<entityId>.last_changed`: Home Assistant's own
   * `last_changed`, as whole Unix seconds, or [NO_TIME] when the snapshot has none. A document that
   * shows "5 min ago" subtracts this from the player's clock and formats the result itself, so the
   * label keeps up with the clock while no host formats or re-sends any text. Whole numbers keep
   * that subtraction exact: a 32-bit float can't hold today's epoch to the second.
   */
  fun lastChanged(state: EntityState): Int = state.lastChanged?.epochSeconds?.toInt() ?: NO_TIME

  /**
   * The UTC offset in force at [lastChanged] in the host's display [zone] ↔
   * `<entityId>.last_changed_offset`, in seconds; 0 when the snapshot has no `last_changed`. A
   * document that shows the date of a change a week or more old adds this, not the player's offset
   * now, so a change on the other side of a daylight-saving switch still lands on its own day. It
   * is Home Assistant's timestamp read in a time zone, not a value the host makes up.
   */
  fun lastChangedOffset(state: EntityState, zone: TimeZone): Int =
    state.lastChanged?.let { zone.offsetAt(it).totalSeconds } ?: 0

  /**
   * The entity's display name ↔ `<entityId>.name`: its `friendly_name`, else its id. A card that
   * shows the entity's own name (not a configured `name:`) binds this, so renaming the entity in
   * Home Assistant reaches the card without a new document.
   */
  fun name(state: EntityState): String =
    (state.attributes["friendly_name"] as? JsonPrimitive)?.contentOrNull ?: state.entityId

  /** [lastChanged] for an entity with no `last_changed`; documents show no time for it. */
  const val NO_TIME: Int = 0

  /** The `<entityId>.last_changed` binding suffix. */
  const val LAST_CHANGED: String = "last_changed"

  /** The `<entityId>.last_changed_offset` binding suffix. */
  const val LAST_CHANGED_OFFSET: String = "last_changed_offset"

  /**
   * Domain-specific integer key for an entity's state ↔ `<entityId>.state_int`. The document drives
   * a `RemoteStateLayout(RemoteInt, …)` variant off this, flipping chrome (alarm armed/disarmed, …)
   * without a re-encode. Only domains with a stable `String → Int` wire mapping return a value;
   * everything else returns null and the host pushes no int.
   */
  fun stateInt(entityId: String, state: String): Int? =
    when (entityId.substringBefore('.', missingDelimiterValue = "")) {
      "alarm_control_panel" -> alarmStateIntFromRaw(state)
      "cover" -> coverStateInt(state)
      else -> null
    }

  /**
   * A cover's `<id>.state_int`: [COVER_CLOSED], [COVER_OPEN], [COVER_OPENING], [COVER_CLOSING],
   * [COVER_UNAVAILABLE], else [COVER_UNKNOWN]. Wire keys: never reorder them. The shutter cards
   * draw the door, its motion arrow and which buttons work from this and the position floats.
   */
  fun coverStateInt(state: String): Int =
    when (state) {
      "closed" -> COVER_CLOSED
      "open" -> COVER_OPEN
      "opening" -> COVER_OPENING
      "closing" -> COVER_CLOSING
      UNAVAILABLE -> COVER_UNAVAILABLE
      else -> COVER_UNKNOWN
    }

  const val COVER_CLOSED: Int = 0
  const val COVER_OPEN: Int = 1
  const val COVER_OPENING: Int = 2
  const val COVER_CLOSING: Int = 3
  const val COVER_UNAVAILABLE: Int = 4
  const val COVER_UNKNOWN: Int = 5

  /**
   * Numeric attributes a domain publishes as their own float bindings, by binding suffix:
   * `<entityId>.<suffix>`. A climate entity's state is its mode (`heat`), so a thermostat dial
   * can't sweep on `numeric_state`; it binds `current_temperature` and `target_temperature` instead
   * and computes its fraction and labels in-document, and `current_humidity`; its `hvac_action` and
   * `preset_mode` arrive as codes ([hvacActionCode], [presetCode]), always present. A cover
   * publishes its `current_position` and `supported_features`, from which the shutter cards draw
   * the door and pick their buttons. Attributes that are missing or not numeric have no binding.
   */
  fun attributeFloats(entityId: String, attributes: JsonObject): Map<String, Float> {
    val keys = AttributeFloats[entityId.substringBefore('.', missingDelimiterValue = "")]
    if (keys.isNullOrEmpty()) return emptyMap()
    return buildMap {
      for ((suffix, attribute) in keys) {
        val value = (attributes[attribute] as? JsonPrimitive)?.contentOrNull?.toFloatOrNull()
        put(suffix, value?.takeIf { it.isFinite() } ?: ABSENT)
      }
      if (entityId.startsWith("climate.")) {
        fun text(name: String) = (attributes[name] as? JsonPrimitive)?.contentOrNull
        put(HVAC_ACTION_CODE, hvacActionCode(text("hvac_action")).toFloat())
        put(PRESET_CODE, presetCode(text("preset_mode")).toFloat())
      }
    }
  }

  /**
   * A thermostat's `hvac_action` as a number ↔ `<climate>.hvac_action_code`: its position in
   * [HVAC_ACTIONS], 0 ([HVAC_ACTION_NONE]) for none or one Home Assistant doesn't define. A
   * document can't compare text, so a dial that glows while heating tests this number instead. Wire
   * keys: never reorder [HVAC_ACTIONS], only append.
   */
  fun hvacActionCode(action: String?): Int = HVAC_ACTIONS.indexOf(action).coerceAtLeast(0)

  /**
   * A thermostat's `preset_mode` as a number ↔ `<climate>.preset_code`: its position in
   * [CLIMATE_PRESETS] (Home Assistant's own preset constants), 0 ([PRESET_NONE]) for none or a
   * preset of the device's own. Wire keys: never reorder [CLIMATE_PRESETS], only append.
   */
  fun presetCode(preset: String?): Int = CLIMATE_PRESETS.indexOf(preset).coerceAtLeast(0)

  /** `HVACAction`'s values, by [hvacActionCode]; the empty first entry is none. */
  val HVAC_ACTIONS: List<String> =
    listOf("", "off", "idle", "heating", "cooling", "drying", "fan", "preheating", "defrosting")

  /** Home Assistant's `PRESET_*` constants, by [presetCode]; `none` first. */
  val CLIMATE_PRESETS: List<String> =
    listOf("none", "eco", "away", "boost", "comfort", "home", "sleep", "activity")

  const val HVAC_ACTION_NONE: Int = 0
  const val HVAC_ACTION_OFF: Int = 1
  const val HVAC_ACTION_IDLE: Int = 2
  const val HVAC_ACTION_HEATING: Int = 3
  const val HVAC_ACTION_COOLING: Int = 4
  const val PRESET_NONE: Int = 0
  const val PRESET_ECO: Int = 1

  /** Binding suffix → attribute, per domain, for [attributeFloats]. */
  private val AttributeFloats: Map<String, Map<String, String>> =
    mapOf(
      "climate" to
        mapOf(
          CURRENT_TEMPERATURE to "current_temperature",
          TARGET_TEMPERATURE to "temperature",
          CURRENT_HUMIDITY to "current_humidity",
        ),
      "cover" to
        mapOf(
          CURRENT_POSITION to "current_position",
          SUPPORTED_FEATURES to "supported_features",
        ),
    )

  /**
   * The value [attributeFloats] pushes for an attribute the entity doesn't have: far below any
   * temperature (absolute zero is −273 °C), position or feature mask, so a document tests `value >
   * -1000` for presence. Not NaN, which Remote Compose reserves for variable references.
   */
  const val ABSENT: Float = -9999f

  /** `<cover>.current_position`: 0 closed to 100 open, [ABSENT] for a cover without one. */
  const val CURRENT_POSITION: String = "current_position"

  /** `<cover>.supported_features`: the `CoverEntityFeature` bits, [ABSENT] when not reported. */
  const val SUPPORTED_FEATURES: String = "supported_features"

  /** `<climate>.current_temperature`: the room temperature a thermostat reads. */
  const val CURRENT_TEMPERATURE: String = "current_temperature"

  /** `<climate>.target_temperature`: the set point (HA's `temperature` attribute). */
  const val TARGET_TEMPERATURE: String = "target_temperature"

  /** `<climate>.current_humidity`: the room humidity, 0 to 100, [ABSENT] without one. */
  const val CURRENT_HUMIDITY: String = "current_humidity"

  /** `<climate>.hvac_action_code`: [hvacActionCode]. */
  const val HVAC_ACTION_CODE: String = "hvac_action_code"

  /** `<climate>.preset_code`: [presetCode]. */
  const val PRESET_CODE: String = "preset_code"
}
