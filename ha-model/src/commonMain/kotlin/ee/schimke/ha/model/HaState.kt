package ee.schimke.ha.model

import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Snapshot of Home Assistant state that a card converter may read.
 *
 * Cards in HA pull live data from a mutable `hass` object — state of every entity plus service
 * handles. A converter operating outside that runtime needs a pre-resolved snapshot: the entities
 * the card cares about, their history/statistics/forecast payloads, and enough registry info to
 * resolve names and units.
 */
@Serializable
data class HaSnapshot(
  val states: Map<String, EntityState> = emptyMap(),
  val themes: ThemeSet = ThemeSet(),
  val locale: Locale = Locale("en", "US"),
  val history: Map<String, List<HistoryPoint>> = emptyMap(),
  val statistics: Map<String, List<StatisticPoint>> = emptyMap(),
  val forecasts: Map<String, JsonObject> = emptyMap(),
  /**
   * What is on each list by entity id, as `todo.get_items` and `calendar.get_events` answer: a
   * to-do list's items, a calendar's upcoming events. Home Assistant doesn't put them in the
   * entity's attributes ([listItemsOf] reads those too). An entity without an entry wasn't read.
   */
  val listItems: Map<String, JsonArray> = emptyMap(),
  /**
   * The recorder's answer to each statistics card's own question, by [StatisticsRequest.key]
   * ([statisticsFor]).
   */
  val cardStatistics: Map<String, CardStatistics> = emptyMap(),
  /**
   * The device behind each entity id, where Home Assistant's registries say: what device-specific
   * card designs match on. Empty when the registries weren't read.
   */
  val devices: Map<String, ee.schimke.ha.design.DeviceInfo> = emptyMap(),
  /**
   * Home Assistant's configured temperature unit (`get_config` → `unit_system.temperature`, `°C` or
   * `°F`): the unit a climate entity's temperatures are in. Null when the config wasn't read.
   */
  val temperatureUnit: String? = null,
  /**
   * Home Assistant's areas (the rooms entities are placed in,
   * [ee.schimke.ha.design.DeviceInfo.areaId]) by area id. Empty when the area registry wasn't read.
   */
  val areas: Map<String, ee.schimke.ha.room.HaArea> = emptyMap(),
  /**
   * The signed-in Home Assistant user's id (`auth/current_user`), for `user` conditions
   * ([lovelaceConditions]). Null when it wasn't read.
   */
  val userId: String? = null,
  /**
   * The width in dp of the whole window the cards are drawn in, for `screen` conditions. Set by a
   * dashboard on screen as it draws; null for a widget or a watch card, which has no such window.
   */
  @Transient val windowWidthDp: Float? = null,
)

/**
 * The unit [entity]'s temperatures are shown in, the way Home Assistant's climate cards pick it:
 * the entity's own `temperature_unit` / `unit_of_measurement` attribute, else the instance's unit
 * system ([HaSnapshot.temperatureUnit]), else `°C`.
 */
fun HaSnapshot.temperatureUnitFor(entity: EntityState?): String =
  temperatureUnitFor(entity, temperatureUnit)

/**
 * [HaSnapshot.temperatureUnitFor] with the instance's [unitSystem] temperature unit given alone.
 */
fun temperatureUnitFor(entity: EntityState?, unitSystem: String?): String {
  fun attribute(key: String) =
    (entity?.attributes?.get(key) as? kotlinx.serialization.json.JsonPrimitive)
      ?.takeIf { it.isString }
      ?.content
      ?.takeIf { it.isNotBlank() }
  return attribute("temperature_unit")
    ?: attribute("unit_of_measurement")
    ?: unitSystem?.takeIf { it.isNotBlank() }
    ?: "°C"
}

@Serializable
data class EntityState(
  val entityId: String,
  val state: String,
  val attributes: JsonObject = JsonObject(emptyMap()),
  val lastChanged: Instant? = null,
  val lastUpdated: Instant? = null,
)

@Serializable
data class HistoryPoint(
  val ts: Instant,
  val state: String,
  val attributes: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class StatisticPoint(
  val start: Instant,
  val mean: Double? = null,
  val min: Double? = null,
  val max: Double? = null,
  val sum: Double? = null,
  val state: Double? = null,
  /** How much a meter counted in this period. */
  val change: Double? = null,
)

@Serializable
data class ThemeSet(
  val active: String? = null,
  val dark: Boolean = false,
  val tokens: Map<String, String> = emptyMap(),
)

@Serializable
data class Locale(val language: String, val country: String, val timeZone: String? = null)
