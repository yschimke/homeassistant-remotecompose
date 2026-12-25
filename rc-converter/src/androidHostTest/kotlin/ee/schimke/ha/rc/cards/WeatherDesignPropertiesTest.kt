package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.icons.HaIconMap
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The weather card's design keys keep every condition glyph apart. */
val WeatherDesignPropertiesTest by testSuite {
  testSuite("conditions with different glyphs have different designs") {
    for ((a, b) in listOf("sunny" to "clear-night", "rainy" to "pouring", "snowy" to "hail")) {
      test("$a and $b") {
        assertNotEquals(
          converter.designProperties(card, snapshot(a, a))?.shape,
          converter.designProperties(card, snapshot(b, b))?.shape,
          "$a vs $b",
        )
      }
    }
  }

  testSuite("a template draws the conditions own glyph") {
    for (condition in listOf("clear-night", "pouring", "lightning-rainy", "exceptional", "odd")) {
      test(condition) {
        val properties =
          assertNotNull(converter.designProperties(card, snapshot(condition, condition)))
        val input = assertNotNull(converter.designTemplate(properties))
        val entity = input.snapshot.states.values.single()
        assertEquals(
          HaIconMap.weatherCondition(condition).name,
          HaIconMap.weatherCondition(entity.state).name,
          condition,
        )
        val day = entity.attributes.getValue("forecast").jsonArray.first().jsonObject
        assertEquals(
          HaIconMap.weatherCondition(condition).name,
          HaIconMap.weatherCondition(day["condition"]?.jsonPrimitive?.content).name,
          condition,
        )
      }
    }
  }

  test("showing the current weather keys the same design hiding it has none") {
    val snapshot = snapshot("sunny", "rainy")
    fun with(show: Boolean) =
      CardConfig(card.type, JsonObject(card.raw + ("show_current" to JsonPrimitive(show))))
    assertEquals(
      converter.designProperties(card, snapshot),
      converter.designProperties(with(true), snapshot),
    )
    kotlin.test.assertNull(converter.designProperties(with(false), snapshot))
  }

  test("a maps aspect ratio keys the same design") {
    val map = MapCardConverter()
    val people = HaSnapshot(states = mapOf("person.yuri" to EntityState("person.yuri", "home")))
    fun config(vararg extra: Pair<String, String>) =
      CardConfig(
        "map",
        buildJsonObject {
          put("type", "map")
          put("entities", buildJsonArray { add(JsonPrimitive("person.yuri")) })
          for ((k, v) in extra) put(k, v)
        },
      )
    val plain = assertNotNull(map.designProperties(config(), people))
    assertEquals(plain, map.designProperties(config("aspect_ratio" to "16:9"), people))
  }

  test("forecasts the host loaded are the days") {
    val day = buildJsonObject {
      put("condition", "rainy")
      put("temperature", 12)
      put("templow", 4)
      put("datetime", "2026-10-26T00:00:00")
    }
    // A current entity carries no `forecast` attribute; the host loads it into the snapshot.
    val entity =
      EntityState("weather.home", "cloudy", JsonObject(mapOf("temperature" to JsonPrimitive(13))))
    val loaded =
      HaSnapshot(
        states = mapOf("weather.home" to entity),
        forecasts =
          mapOf(
            "weather.home" to
              JsonObject(
                mapOf(
                  "daily" to
                    buildJsonArray {
                      add(day)
                      add(day)
                    },
                ),
              ),
          ),
      )
    val properties = assertNotNull(converter.designProperties(card, loaded))
    assertEquals("2", properties["days"])
    assertEquals(2, weatherData(card, loaded).days.size)
    // Asked for hourly, the daily list isn't used.
    val hourly =
      CardConfig(card.type, JsonObject(card.raw + ("forecast_type" to JsonPrimitive("hourly"))))
    assertEquals("0", converter.designProperties(hourly, loaded)?.get("days"))
  }
}

private val converter = WeatherForecastCardConverter()

private val card =
  CardConfig(
    type = "weather-forecast",
    raw =
      buildJsonObject {
        put("type", "weather-forecast")
        put("entity", "weather.home")
      },
  )

private fun snapshot(condition: String, dayCondition: String) =
  HaSnapshot(
    states =
      mapOf(
        "weather.home" to
          EntityState(
            "weather.home",
            condition,
            JsonObject(
              mapOf(
                "temperature" to JsonPrimitive(17),
                "forecast" to
                  buildJsonArray {
                    add(
                      buildJsonObject {
                        put("condition", dayCondition)
                        put("temperature", 18)
                        put("templow", 9)
                        put("datetime", "2026-10-17T00:00:00")
                      },
                    )
                  },
              ),
            ),
          ),
      ),
  )
