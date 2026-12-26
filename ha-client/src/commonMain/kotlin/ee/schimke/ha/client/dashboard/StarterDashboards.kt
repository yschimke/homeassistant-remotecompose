package ee.schimke.ha.client.dashboard

import ee.schimke.ha.client.HaClient
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.room.HaArea
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * A ready-made dashboard filled in from the entities this home has. [config] is ordinary Lovelace
 * with Home Assistant's own cards, so once saved it draws the same in Home Assistant's web page,
 * and its owner edits it like any other. [contents] counts what is on it, for the chooser.
 */
data class StarterDashboard(
  val kind: Kind,
  val contents: String,
  val config: JsonObject,
) {
  enum class Kind(val title: String, val icon: String, val about: String, val urlPath: String) {
    Home("Home", "mdi:home", "Weather, doors and every room", "my-home"),
    Lights(
      "Lights",
      "mdi:lightbulb-group",
      "Every light by room, and one button for all off",
      "my-lights",
    ),
    Climate("Climate", "mdi:thermostat", "Heating, temperatures and the last day", "my-climate"),
    Security("Security", "mdi:shield-home", "Locks, doors, motion and cameras", "my-security"),
    Upkeep("Upkeep", "mdi:wrench", "Low batteries and waiting updates", "my-upkeep"),
  }

  /** A URL path for it that none of [taken] uses. Home Assistant requires a hyphen in one. */
  fun freeUrlPath(taken: Collection<String?>): String =
    generateSequence(1) { it + 1 }
      .map { if (it == 1) kind.urlPath else "${kind.urlPath}-$it" }
      .first { it !in taken }
}

/**
 * The [StarterDashboard]s this home has the entities for, the everyday one first. Needs no agent
 * and no integration: [snapshot]'s states, with its devices and areas where they could be read.
 * Entities Home Assistant hides, or marks as configuration or diagnostics, are left out as they are
 * from its own generated pages; batteries and updates, which are diagnostics, are looked for by
 * name of kind.
 */
fun starterDashboards(snapshot: HaSnapshot): List<StarterDashboard> =
  with(Home(snapshot)) {
    listOfNotNull(everyday(), lights(), climate(), security(), upkeep())
  }

/**
 * Add [starter] to Home Assistant and return its URL path: one no dashboard has, counting those the
 * app can't draw. Admin only, as [HaClient.createDashboard] is.
 */
suspend fun HaClient.addStarterDashboard(starter: StarterDashboard): String {
  val urlPath = starter.freeUrlPath(listDashboards().map { it.urlPath })
  createDashboard(urlPath, starter.kind.title, starter.config, starter.kind.icon)
  return urlPath
}

/** The home as [starterDashboards] reads it: every state, which device it is, and the rooms. */
suspend fun HaClient.starterSnapshot(): HaSnapshot =
  snapshotWithDevices()
    .copy(
      areas =
        try {
          fetchAreas()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          emptyMap() // Grouped by kind of device instead.
        },
    )

private class Home(private val snapshot: HaSnapshot) {
  private val all = snapshot.states.values.filter { snapshot.devices[it.entityId]?.hidden != true }
  private val shown = all.filter {
    snapshot.devices[it.entityId]?.entityCategory == null && it.state != "unavailable"
  }
  private val areas = snapshot.areas.values.toList()

  private fun domain(name: String, vararg classes: String) = shown.filter {
    it.domain == name && (classes.isEmpty() || it.deviceClass in classes)
  }

  private val lights = domain("light")
  private val climates = domain("climate")
  private val entries = domain("lock") + domain("cover", "garage", "gate", "door")

  private fun areaOf(entity: EntityState) = snapshot.devices[entity.entityId]?.areaId

  /** [entities] under each room that has any, then under [rest] those in none. */
  private fun byRoom(
    entities: List<EntityState>,
    rest: String,
    restIcon: String,
    limit: Int,
    card: (EntityState, HaArea?) -> JsonObject,
  ): List<JsonObject> {
    val rooms = areas.mapNotNull { area ->
      val inRoom = entities.filter { areaOf(it) == area.id }.take(limit)
      section(area.name, area.icon ?: "mdi:door", inRoom.map { card(it, area) })
    }
    val loose = entities.filter { e -> areas.none { it.id == areaOf(e) } }.take(limit)
    return rooms + listOfNotNull(section(rest, restIcon, loose.map { card(it, null) }))
  }

  fun everyday(): StarterDashboard? {
    val weather = domain("weather").take(1)
    // A person no phone or tracker follows is always unknown.
    val people = domain("person").filter { it.state != "unknown" }.take(4)
    val now =
      weather.map {
        card("weather-forecast") {
          put("entity", it.entityId)
          put("forecast_type", "daily")
        }
      } + (people + entries.take(4)).map { tile(it) }
    val inRooms = areas.any { a -> shown.any { it.domain in ROOM_DOMAINS && areaOf(it) == a.id } }
    val rooms =
      if (inRooms)
        areas.mapNotNull { area ->
          val here = shown.filter { areaOf(it) == area.id }
          val picked = ROOM_DOMAINS.flatMap { d -> here.filter { it.domain == d } }
          section(area.name, area.icon ?: "mdi:door", picked.take(6).map { tile(it, area) })
        }
      else emptyList()
    val loose = { entities: List<EntityState> ->
      entities.filter { !inRooms || areas.none { a -> a.id == areaOf(it) } }.take(6)
    }
    val rest =
      listOfNotNull(
        section("Lights".unlessRooms(inRooms), "mdi:lightbulb", loose(lights).map { tile(it) }),
        section(
          "Heating and cooling".unlessRooms(inRooms),
          "mdi:thermostat",
          loose(climates).map { tile(it) },
        ),
        section(
          "Blinds and curtains".unlessRooms(inRooms),
          "mdi:curtains",
          loose(domain("cover") - entries.toSet()).map { tile(it) },
        ),
      )
    val sections =
      listOfNotNull(section("Right now", "mdi:home", now)) + rooms.take(MAX_ROOMS) + rest
    if (sections.isEmpty()) return null
    val contents =
      if (rooms.isNotEmpty()) count(rooms.size.coerceAtMost(MAX_ROOMS), "room", "rooms")
      else count(lights.size.coerceAtMost(6), "light", "lights")
    return starter(StarterDashboard.Kind.Home, contents, sections)
  }

  fun lights(): StarterDashboard? {
    if (lights.isEmpty()) return null
    val off =
      card("button") {
        put("name", "Turn all lights off")
        put("icon", "mdi:lightbulb-group-off")
        putJsonObject("tap_action") {
          put("action", "perform-action")
          put("perform_action", "light.turn_off")
          putJsonObject("target") {
            putJsonArray("entity_id") { lights.forEach { add(it.entityId) } }
          }
        }
      }
    // Without rooms the one group needs no "other".
    val rest =
      if (lights.any { l -> areas.any { it.id == areaOf(l) } }) "Other lights" else "Lights"
    return starter(
      StarterDashboard.Kind.Lights,
      count(lights.size, "light", "lights"),
      byRoom(lights, rest, "mdi:lightbulb", 12, ::tile) +
        listOfNotNull(section("Whole home", "mdi:home-lightbulb", listOf(off))),
    )
  }

  fun climate(): StarterDashboard? {
    val temperatures = domain("sensor", "temperature").sortedBy { areaOf(it) == null }
    val humidities = domain("sensor", "humidity").sortedBy { areaOf(it) == null }
    if (climates.isEmpty() && temperatures.isEmpty()) return null
    val readings = temperatures.take(6) + humidities.take(4)
    val graph =
      temperatures
        .take(3)
        .takeIf { it.isNotEmpty() }
        ?.let { shownTemperatures ->
          card("history-graph") {
            put("hours_to_show", 24)
            putJsonArray("entities") { shownTemperatures.forEach { add(it.entityId) } }
          }
        }
    return starter(
      StarterDashboard.Kind.Climate,
      listOfNotNull(
          count(climates.size, "thermostat", "thermostats").takeIf { climates.isNotEmpty() },
          count(readings.size, "sensor", "sensors").takeIf { readings.isNotEmpty() },
        )
        .joinToString(", "),
      listOfNotNull(
        section(
          "Heating and cooling",
          "mdi:thermostat",
          climates.take(1).map { card("thermostat") { put("entity", it.entityId) } } +
            climates.drop(1).take(7).map { tile(it) },
        ),
        section(
          "Temperature and humidity",
          "mdi:thermometer",
          readings.map { tile(it) } + listOfNotNull(graph),
        ),
        section(
          "Air",
          "mdi:air-filter",
          (domain("humidifier") + domain("fan")).take(6).map { tile(it) },
        ),
      ),
    )
  }

  fun security(): StarterDashboard? {
    val alarms = domain("alarm_control_panel")
    val openings = domain("binary_sensor", "door", "window", "garage_door", "opening", "lock")
    val cameras = domain("camera")
    val motion = domain("binary_sensor", "motion", "occupancy", "presence")
    val hazards =
      domain("binary_sensor", "smoke", "gas", "carbon_monoxide", "moisture", "safety", "tamper")
    val sensors = motion + hazards
    if ((alarms + entries + openings + cameras + sensors).isEmpty()) return null
    return starter(
      StarterDashboard.Kind.Security,
      listOfNotNull(
          count(entries.size + openings.size, "lock or door", "locks and doors").takeIf {
            (entries + openings).isNotEmpty()
          },
          count(cameras.size, "camera", "cameras").takeIf { cameras.isNotEmpty() },
          // Named only where there is nothing better known to count.
          count(sensors.size, "sensor", "sensors").takeIf {
            sensors.isNotEmpty() && (entries + openings + cameras).isEmpty()
          },
        )
        .joinToString(", ")
        .ifEmpty { "Alarm" },
      listOfNotNull(
        section("Doors and alarm", "mdi:shield-home", (alarms + entries).take(10).map { tile(it) }),
        section("Openings", "mdi:window-closed-variant", openings.take(12).map { tile(it) }),
        section("Motion", "mdi:motion-sensor", motion.take(8).map { tile(it) }),
        section("Smoke, gas and leaks", "mdi:smoke-detector", hazards.take(8).map { tile(it) }),
        section(
          "Cameras",
          "mdi:cctv",
          cameras.take(4).map { card("picture-entity") { put("entity", it.entityId) } },
        ),
      ),
    )
  }

  fun upkeep(): StarterDashboard? {
    val batteries =
      all
        .filter {
          it.domain == "sensor" && it.deviceClass == "battery" && it.state.toDoubleOrNull() != null
        }
        .sortedBy { it.state.toDouble() }
        .take(40)
    val updates = all.filter { it.domain == "update" && it.state != "unavailable" }.take(40)
    if (batteries.isEmpty() && updates.isEmpty()) return null
    // Every battery and update is on it, each shown only while it needs someone, so what is wrong
    // next month appears then.
    val lowBatteries = batteries.map { it to batteryLow(it) }
    val waiting = updates.map { it to condition("state", it) { put("state", "on") } }
    val wrong = lowBatteries + waiting
    val fine =
      card("markdown") {
        put("content", "Nothing needs you: no low batteries and no updates waiting.")
        putJsonArray("visibility") {
          addJsonObject {
            put("condition", "not")
            put("conditions", buildJsonArray { add(anyOf(wrong.map { it.second })) })
          }
        }
      }
    val onlyWhen = { entity: EntityState, condition: JsonObject ->
      JsonObject(tile(entity) + ("visibility" to JsonArray(listOf(condition))))
    }
    return starter(
      StarterDashboard.Kind.Upkeep,
      listOfNotNull(
          count(batteries.size, "battery", "batteries").takeIf { batteries.isNotEmpty() },
          count(updates.size, "update", "updates").takeIf { updates.isNotEmpty() },
        )
        .joinToString(", "),
      listOfNotNull(
        section(
          "Needs you",
          "mdi:alert-circle-outline",
          wrong.map { (e, c) -> onlyWhen(e, c) } + fine,
        ),
        section("All batteries", "mdi:battery", batteries.map { tile(it) }),
      ),
    )
  }

  private fun batteryLow(battery: EntityState) =
    condition("numeric_state", battery) { put("below", LOW_BATTERY) }

  /**
   * [entity]'s tile, with a slider for a light that dims. In [area]'s own section its name goes
   * without the room's: "Living room lamp" under Living room is "Lamp".
   */
  private fun tile(entity: EntityState, area: HaArea? = null): JsonObject =
    card("tile") {
      put("entity", entity.entityId)
      shortName(entity, area)?.let { put("name", it) }
      if (entity.dims)
        putJsonArray("features") { addJsonObject { put("type", "light-brightness") } }
    }

  private fun shortName(entity: EntityState, area: HaArea?): String? {
    val name = entity.attribute("friendly_name") ?: return null
    if (area == null || !name.startsWith("${area.name} ", ignoreCase = true)) return null
    return name.drop(area.name.length).trim().replaceFirstChar { it.uppercase() }.ifEmpty { null }
  }
}

private fun starter(kind: StarterDashboard.Kind, contents: String, sections: List<JsonObject>) =
  StarterDashboard(
    kind,
    contents,
    buildJsonObject {
      putJsonArray("views") {
        addJsonObject {
          put("title", kind.title)
          put("path", kind.name.lowercase())
          put("icon", kind.icon)
          put("type", "sections")
          put("sections", JsonArray(sections))
        }
      }
    },
  )

/** A section under a heading, or null with no [cards]. */
private fun section(title: String, icon: String, cards: List<JsonObject>): JsonObject? =
  if (cards.isEmpty()) null
  else
    buildJsonObject {
      put("type", "grid")
      putJsonArray("cards") {
        add(
          card("heading") {
            put("heading", title)
            put("icon", icon)
          },
        )
        cards.forEach { add(it) }
      }
    }

private fun card(type: String, content: JsonObjectBuilder.() -> Unit) = buildJsonObject {
  put("type", type)
  content()
}

private fun condition(type: String, entity: EntityState, content: JsonObjectBuilder.() -> Unit) =
  buildJsonObject {
    put("condition", type)
    put("entity", entity.entityId)
    content()
  }

private fun anyOf(conditions: List<JsonObject>) = buildJsonObject {
  put("condition", "or")
  put("conditions", JsonArray(conditions))
}

private fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

private fun String.unlessRooms(rooms: Boolean) = if (rooms) "Other ${lowercase()}" else this

private val EntityState.domain
  get() = entityId.substringBefore('.')

private fun EntityState.attribute(key: String) =
  (attributes[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private val EntityState.deviceClass
  get() = attribute("device_class")

private val EntityState.dims
  get() =
    domain == "light" &&
      (attributes["supported_color_modes"] as? JsonArray).orEmpty().any {
        (it as? JsonPrimitive)?.contentOrNull !in setOf("onoff", "unknown", null)
      }

/** What a room's section shows, most used first. */
private val ROOM_DOMAINS =
  listOf("light", "climate", "cover", "lock", "fan", "switch", "media_player")
private const val MAX_ROOMS = 10
private const val LOW_BATTERY = 20
