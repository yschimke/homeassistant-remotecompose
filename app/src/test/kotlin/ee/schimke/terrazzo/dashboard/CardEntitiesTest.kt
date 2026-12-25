package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

val CardEntitiesTest by testSuite {
  test("extracts single entity") {
    val c = card {
      put("type", "tile")
      put("entity", "sensor.living_room_temperature")
    }
    assertEquals(listOf("sensor.living_room_temperature"), c.historyEntityIds())
  }

  test("extracts entities array both forms") {
    val c = card {
      put("type", "entities")
      putJsonArray("entities") {
        add("light.kitchen")
        addJsonObject { put("entity", "switch.fan") }
      }
    }
    assertEquals(listOf("light.kitchen", "switch.fan"), c.historyEntityIds())
  }

  test("dedupes and drops non entity strings") {
    val c = card {
      put("type", "entities")
      put("entity", "sensor.power")
      putJsonArray("entities") {
        add("sensor.power") // duplicate of top-level entity
        add("not an entity id")
        add("climate.bedroom")
      }
    }
    assertEquals(listOf("sensor.power", "climate.bedroom"), c.historyEntityIds())
  }

  test("empty when no entity reference") {
    val c = card {
      put("type", "markdown")
      put("content", "# notes")
    }
    assertEquals(emptyList(), c.historyEntityIds())
  }

  test("title prefers title then entity") {
    assertEquals(
      "Boiler",
      card {
        put("type", "tile")
        put("title", "Boiler")
        put("entity", "sensor.boiler")
      }
        .historyTitle(),
    )
    assertEquals(
      "sensor.boiler",
      card {
        put("type", "tile")
        put("entity", "sensor.boiler")
      }
        .historyTitle(),
    )
    assertEquals("markdown", card { put("type", "markdown") }.historyTitle())
  }

  test("markdown title is its first heading") {
    assertEquals(
      "🖨️ P2s",
      card {
        put("type", "markdown")
        put("content", "Intro\n## 🖨️ P2s\n**Status:** finish")
      }
        .historyTitle(),
    )
    assertEquals(
      "markdown",
      card {
        put("type", "markdown")
        put("content", "## {{ states('sensor.name') }}")
      }
        .historyTitle(),
    )
  }

  test("an untitled grid is named by its cards") {
    val grid = card {
      put("type", "grid")
      putJsonArray("cards") {
        addJsonObject {
          put("type", "tile")
          put("entity", "cover.garage")
          put("name", "State")
        }
        addJsonObject {
          put("type", "tile")
          put("entity", "light.garage")
          put("name", "Garage light")
        }
        addJsonObject {
          put("type", "tile")
          put("entity", "binary_sensor.bridge")
        }
      }
    }
    assertEquals("State, Garage light +1", grid.historyTitle())
    assertEquals(
      listOf("cover.garage", "light.garage", "binary_sensor.bridge"),
      grid.chartedEntityIds(),
    )
    assertEquals(
      "Hall",
      card {
        put("type", "vertical-stack")
        putJsonArray("cards") { addJsonObject { put("title", "Hall") } }
      }
        .historyTitle(),
    )
    assertEquals("grid", card { put("type", "grid") }.historyTitle())
  }

  test("unwraps remote compose card for history and title") {
    val wrapped = card {
      put("type", "custom:remote-compose-card")
      put("design_id", "user:garage-door-yschimke-2")
      put(
        "card",
        buildJsonObject {
          put("type", "tile")
          put("entity", "cover.garage_door_garage_door_2")
          put("name", "Garage Door")
        },
      )
    }
    assertEquals(listOf("cover.garage_door_garage_door_2"), wrapped.historyEntityIds())
    assertEquals("Garage Door", wrapped.historyTitle())
  }
}

private fun card(build: JsonObjectBuilder.() -> Unit): CardConfig {
  val raw = buildJsonObject(build)
  val type = raw["type"]?.jsonPrimitive?.content ?: "unknown"
  return CardConfig(type = type, raw = raw)
}
