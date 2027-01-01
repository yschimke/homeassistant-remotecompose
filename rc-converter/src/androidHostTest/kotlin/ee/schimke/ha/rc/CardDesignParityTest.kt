package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.ProvideHaTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.haThemeFor
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Visual parity for the design path: a tile rendered from its local-library template, with slot
 * bindings pushed, must draw the same pixels as the same tile captured directly through its
 * converter. This is what makes "server first, library fallback" safe as the one rendering path.
 */
val CardDesignParityTest by testSuite {
  robolectricTestSuite<CardDesignParityTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class CardDesignParityTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val registry = defaultRegistry()

        /**
         * A fixed "now" for the clock cards, so neither capture depends on when the test runs: one
         * second before midnight, where a wall-clock read on either path would show a different
         * date line.
         */
        val parityClock =
          FixedHaClock(
            java.time.ZonedDateTime.of(2026, 5, 5, 23, 59, 59, 0, java.time.ZoneOffset.UTC),
          )

        fun assertParity(name: String, card: CardConfig, state: EntityState, dark: Boolean) =
          assertParity(name, card, listOf(state), dark)

        fun assertParity(
          name: String,
          card: CardConfig,
          states: List<EntityState>,
          dark: Boolean,
          bitmapLoader: androidx.compose.remote.player.core.platform.BitmapLoader =
            androidx.compose.remote.player.core.platform.BitmapLoader.UNSUPPORTED,
          history: Map<String, List<ee.schimke.ha.model.HistoryPoint>> = emptyMap(),
          statistics: Map<String, List<ee.schimke.ha.model.StatisticPoint>> = emptyMap(),
          /** A colour both renders must show before capture: an image that loads asynchronously. */
          awaitColor: androidx.compose.ui.graphics.Color? = null,
          /**
           * Pins "now" for both renders. A clock card's time ticks in-document from the player's
           * time source, and the two captures are taken one after the other, so a minute rolling
           * over between them changes the digits; its date line is baked into the direct document
           * but pushed into the template as a binding, so both must read the same instant. Provided
           * around the players (the time source, and the template's bindings) and, unfrozen, to the
           * direct encode: that is a separate composition, and a frozen clock there would swap the
           * live time binding the template has for a static label.
           */
          clock: HaClock = SystemHaClock,
        ) {
          val snapshot =
            HaSnapshot(
              states = states.associateBy { it.entityId },
              history = history,
              statistics = statistics,
            )
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val key = assertNotNull(CardDesignTemplates.keyFor(card, snapshot, style, dark, registry))
          val playback =
            CardDesignTemplates.playback(
              CardDesignTemplates.designCard(card, snapshot, registry),
              CardDesignLibrary.template(context, key, registry),
            )
          val theme = haThemeFor(style, dark)

          var useTemplate by mutableStateOf(false)
          compose.setContent {
            CompositionLocalProvider(LocalHaClock provides clock) {
              Box(Modifier.width(360.dp).testTag("card")) {
                if (!useTemplate) {
                  CachedCardPreview(
                    cacheKey = "direct-$name",
                    profile = androidXExperimentalWrap,
                    card = card,
                    snapshot = snapshot,
                    bitmapLoader = bitmapLoader,
                  ) {
                    CompositionLocalProvider(LocalHaClock provides clock.unfrozen()) {
                      ProvideCardRegistry(registry) {
                        ProvideHaTheme(theme) {
                          RenderChild(card, snapshot, RemoteModifier.fillMaxWidth())
                        }
                      }
                    }
                  }
                } else {
                  CachedCardPreview(
                    cacheKey = "template-$name",
                    profile = androidXExperimentalWrap,
                    card = card,
                    snapshot = snapshot,
                    bitmapLoader = bitmapLoader,
                    template = playback,
                  ) {}
                }
              }
            }
          }
          compose.waitForIdle()
          awaitColor?.let { awaitPixel(it) }
          val direct = capture("direct-$name")
          compose.runOnIdle { useTemplate = true }
          compose.waitForIdle()
          awaitColor?.let { awaitPixel(it) }
          val templated = capture("template-$name")

          assertEquals(direct.width, templated.width, "$name width")
          assertEquals(direct.height, templated.height, "$name height")
          var differing = 0
          val colors = mutableSetOf<androidx.compose.ui.graphics.Color>()
          for (y in 0 until direct.height) for (x in 0 until direct.width) {
            colors += direct[x, y]
            if (direct[x, y] != templated[x, y]) differing++
          }
          assertTrue(colors.size > 2, "$name: the direct capture must draw real content")
          assertEquals(0, differing, "$name: pixels differing between direct and template render")
        }

        /**
         * Waits until the card shows [color] somewhere: the bitmap loader runs off the main thread.
         */
        fun awaitPixel(color: androidx.compose.ui.graphics.Color) {
          compose.waitUntil(timeoutMillis = 10_000) {
            val pixels = compose.onNodeWithTag("card").captureToImage().toPixelMap()
            (0 until pixels.height).any { y ->
              (0 until pixels.width).any { x -> pixels[x, y] == color }
            }
          }
        }

        fun capture(name: String) =
          compose
            .onNodeWithTag("card")
            .captureToImage()
            .also { image ->
              val dir = File("build/card-design-parity").also { it.mkdirs() }
              dir.resolve("$name.png").outputStream().use {
                image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
              }
            }
            .toPixelMap()

        /**
         * Serves a test image for exactly one URL, as a host's loader would for the real picture.
         */
        fun loaderFor(url: String) =
          androidx.compose.remote.player.core.platform.BitmapLoader { requested ->
            if (requested != url) throw java.io.IOException("unexpected image $requested")
            val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(bitmap).apply {
              drawColor(android.graphics.Color.rgb(30, 90, 160))
              drawCircle(
                32f,
                24f,
                14f,
                android.graphics.Paint().apply { color = android.graphics.Color.YELLOW },
              )
            }
            java.io
              .ByteArrayOutputStream()
              .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
              .toByteArray()
              .inputStream()
          }
      }
    } asContextForEach
      {
        test("light on") {
          assertParity(
            "light-on",
            tile("light.kitchen", "Kitchen"),
            entity("light.kitchen", "on"),
            dark = false,
          )
        }

        /**
         * `is_on` is false while unavailable, but HA draws a light's default `lightbulb` then, not
         * `lightbulb-off`: the template, captured off, follows `<slot>.is_available` to the same
         * glyph.
         */
        test("light unavailable") {
          assertParity(
            "light-unavailable",
            tile("light.kitchen", "Kitchen"),
            entity("light.kitchen", "unavailable"),
            dark = false,
          )
        }

        test("light off dark") {
          assertParity(
            "light-off-dark",
            tile("light.hall"),
            entity("light.hall", "off", "friendly_name" to "Hall"),
            dark = true,
          )
        }

        test("switch on") {
          assertParity(
            "switch-on",
            tile("switch.fan"),
            entity("switch.fan", "on", "friendly_name" to "Fan"),
            dark = false,
          )
        }

        test("temperature sensor") {
          assertParity(
            "sensor-temperature",
            tile("sensor.temp"),
            entity(
              "sensor.temp",
              "21.5",
              "friendly_name" to "Living room",
              "device_class" to "temperature",
              "unit_of_measurement" to "°C",
            ),
            dark = false,
          )
        }

        test("door open") {
          assertParity(
            "binary-sensor-door",
            tile("binary_sensor.front_door"),
            entity(
              "binary_sensor.front_door",
              "on",
              "friendly_name" to "Front door",
              "device_class" to "door",
            ),
            dark = false,
          )
        }

        /**
         * A cover's line is HA's `state` · `current_position`, computed in-document: the template,
         * captured from a placeholder cover in `off`, reads "Open · 70 %" as the converter does.
         */
        test("garage door open") {
          assertParity(
            "cover-garage-open",
            tile("cover.garage_door"),
            entity(
              "cover.garage_door",
              "open",
              "friendly_name" to "Garage door",
              "device_class" to "garage",
              "current_position" to "70",
            ),
            dark = false,
          )
        }

        test("garage door closed dark") {
          assertParity(
            "cover-garage-closed-dark",
            tile("cover.garage_door"),
            entity(
              "cover.garage_door",
              "closed",
              "friendly_name" to "Garage door",
              "device_class" to "garage",
              "current_position" to "0",
            ),
            dark = true,
          )
        }

        test("entity row light") {
          assertParity(
            "entity-light",
            card("entity") { put("entity", "light.kitchen") },
            entity("light.kitchen", "on", "friendly_name" to "Kitchen"),
            dark = false,
          )
        }

        test("entity row sensor dark") {
          assertParity(
            "entity-sensor-dark",
            card("entity") {
              put("entity", "sensor.temp")
              put("name", "Outside")
            },
            listStates[1],
            dark = true,
          )
        }

        test("button toggle") {
          assertParity(
            "button-switch",
            card("button") { put("entity", "switch.fan") },
            entity("switch.fan", "on", "friendly_name" to "Fan"),
            dark = false,
          )
        }

        test("button icon no name") {
          assertParity(
            "button-icon-no-name",
            card("button") {
              put("entity", "light.kitchen")
              put("icon", "mdi:lamp")
              put("show_name", false)
            },
            entity("light.kitchen", "off", "friendly_name" to "Kitchen"),
            dark = false,
          )
        }

        test("heading icon is its own design") {
          val plain = card("heading") { put("heading", "Broadband") }
          val withIcon =
            card("heading") {
              put("heading", "Broadband")
              put("icon", "mdi:speedometer")
            }
          val converter = registry.get("heading")!!
          val properties = converter.designProperties(withIcon, HaSnapshot())
          kotlin.test.assertEquals("speedometer", properties?.get("icon"))
          kotlin.test.assertNotEquals(converter.designProperties(plain, HaSnapshot()), properties)
          // An icon the app doesn't bundle can't be drawn by a design: the card converts on its
          // own.
          val unknown =
            card("heading") {
              put("heading", "Broadband")
              put("icon", "mdi:no-such-icon-anywhere")
            }
          kotlin.test.assertNull(converter.designProperties(unknown, HaSnapshot()))
        }

        test("heading with icon") {
          assertParity(
            "heading-icon",
            card("heading") {
              put("heading", "Known devices")
              put("icon", "mdi:account-multiple")
            },
            emptyList(),
            dark = false,
          )
        }

        test("heading without text has no design") {
          val heading = card("heading") { put("heading_style", "subtitle") }
          kotlin.test.assertNull(registry.get("heading")?.designProperties(heading, HaSnapshot()))
        }

        test("heading title") {
          assertParity(
            "heading-title",
            card("heading") { put("heading", "Living room") },
            emptyList(),
            dark = false,
          )
        }

        test("heading subtitle dark") {
          assertParity(
            "heading-subtitle-dark",
            card("heading") {
              put("heading", "Lights and switches")
              put("heading_style", "subtitle")
            },
            emptyList(),
            dark = true,
          )
        }

        test("glance") {
          assertParity("glance", listCard("glance", "At a glance"), listStates, dark = false)
        }

        test("glance no title dark") {
          assertParity("glance-no-title-dark", listCard("glance", null), listStates, dark = true)
        }

        test("entities") {
          assertParity(
            "entities",
            listCard("entities", "Downstairs, around the living room"),
            listStates,
            dark = false,
          )
        }

        test("tile unavailable motion") {
          assertParity(
            "tile-unavailable-motion",
            tile("binary_sensor.driveway", "Driveway"),
            entity("binary_sensor.driveway", "unavailable", "device_class" to "motion"),
            dark = false,
          )
        }

        test("tile motion on") {
          assertParity(
            "tile-motion-on",
            tile("binary_sensor.hall", "Hall"),
            entity("binary_sensor.hall", "on", "device_class" to "motion"),
            dark = false,
          )
        }

        test("button unavailable") {
          assertParity(
            "button-unavailable",
            card("button") { put("entity", "switch.fan") },
            entity("switch.fan", "unavailable", "friendly_name" to "Fan"),
            dark = false,
          )
        }

        test("tile problem on dark") {
          assertParity(
            "tile-problem-on",
            tile("binary_sensor.hms", "HMS errors"),
            entity("binary_sensor.hms", "on", "device_class" to "problem"),
            dark = true,
          )
        }

        test("tile connectivity off") {
          assertParity(
            "tile-connectivity-off",
            tile("binary_sensor.broker", "MQTT broker"),
            entity("binary_sensor.broker", "off", "device_class" to "connectivity"),
            dark = false,
          )
        }

        test("entities with unavailable rows") {
          assertParity(
            "entities-unavailable",
            listCard("entities", "Downstairs"),
            unavailableStates,
            dark = false,
          )
        }

        test("glance with unavailable cells dark") {
          assertParity(
            "glance-unavailable",
            listCard("glance", null),
            unavailableStates,
            dark = true,
          )
        }

        test("alarm panel armed away") {
          assertParity(
            "alarm-armed-away",
            card("alarm-panel") { put("entity", "alarm_control_panel.home") },
            entity("alarm_control_panel.home", "armed_away", "friendly_name" to "Home alarm"),
            dark = false,
          )
        }

        test("alarm panel no keypad dark") {
          assertParity(
            "alarm-no-keypad-dark",
            card("alarm-panel") {
              put("entity", "alarm_control_panel.home")
              put("name", "House")
              put("show_keypad", false)
              putJsonArray("states") {
                add("arm_home")
                add("arm_night")
                add("arm_away")
              }
            },
            entity("alarm_control_panel.home", "triggered"),
            dark = true,
          )
        }

        test("gauge warning band") {
          assertParity(
            "gauge-warning",
            gauge {
              put(
                "severity",
                buildJsonObject {
                  put("green", 0)
                  put("yellow", 50)
                  put("red", 80)
                },
              )
            },
            cpu,
            dark = false,
          )
        }

        test("gauge descending bands custom range dark") {
          assertParity(
            "gauge-descending-dark",
            gauge {
              put("min", 20)
              put("max", 90)
              put("name", "Processor")
              put(
                "severity",
                buildJsonObject {
                  put("green", 60)
                  put("yellow", 30)
                  put("red", 0)
                },
              )
            },
            cpu,
            dark = true,
          )
        }

        test("gauge no severity no unit") {
          assertParity(
            "gauge-plain",
            gauge(),
            entity("sensor.cpu", "37", "friendly_name" to "Load"),
            dark = false,
          )
        }

        test("gauge unavailable") {
          assertParity(
            "gauge-unavailable",
            gauge { put("severity", buildJsonObject { put("red", 10) }) },
            entity(
              "sensor.cpu",
              "unavailable",
              "friendly_name" to "CPU",
              "unit_of_measurement" to "%",
            ),
            dark = false,
          )
        }

        test("clock with title and date") {
          assertParity(
            "clock-title-date",
            card("clock") { put("title", "Kitchen clock") },
            emptyList(),
            dark = false,
            clock = parityClock,
          )
        }

        test("clock zoned12h large dark") {
          assertParity(
            "clock-zoned-dark",
            card("clock") {
              put("time_zone", "Asia/Tokyo")
              put("time_format", "12")
              put("clock_size", "large")
              put("display", "time")
            },
            emptyList(),
            dark = true,
            clock = parityClock,
          )
        }

        test("iframe placeholder") {
          assertParity(
            "iframe",
            card("iframe") { put("url", "https://example.com") },
            emptyList(),
            dark = false,
          )
        }

        test("gauge input number") {
          assertParity(
            "gauge-input-number",
            card("gauge") {
              put("entity", "input_number.volume")
              put("max", 10)
            },
            entity("input_number.volume", "7", "friendly_name" to "Volume"),
            dark = false,
          )
        }

        test("area with stats and actions") {
          assertParity(
            "area",
            card("area") {
              put("area", "living_room")
              putJsonArray("entities") {
                add("sensor.temp")
                add("light.kitchen")
                add("binary_sensor.front_door")
                add("switch.fan")
              }
            },
            listStates,
            dark = false,
          )
        }

        test("area name only dark") {
          assertParity(
            "area-name-dark",
            card("area") { put("name", "Garage") },
            emptyList(),
            dark = true,
          )
        }

        test("picture entity camera") {
          val url = "/api/camera_proxy/camera.driveway?token=abc"
          assertParity(
            "picture-entity-camera",
            card("picture-entity") { put("entity", "camera.driveway") },
            listOf(
              entity(
                "camera.driveway",
                "recording",
                "friendly_name" to "Driveway",
                "entity_picture" to url,
              ),
            ),
            dark = false,
            bitmapLoader = loaderFor(url),
            awaitColor = androidx.compose.ui.graphics.Color.Yellow,
          )
        }

        test("picture entity no picture no state dark") {
          assertParity(
            "picture-entity-icon-dark",
            card("picture-entity") {
              put("entity", "light.kitchen")
              put("show_state", false)
            },
            entity("light.kitchen", "on", "friendly_name" to "Kitchen"),
            dark = true,
          )
        }

        test("sensor with history") {
          assertParity(
            "sensor-history",
            card("sensor") {
              put("entity", "sensor.temp")
              put("hours_to_show", 12)
            },
            listOf(listStates[1]),
            dark = false,
            history =
              mapOf("sensor.temp" to series(19.5, 20, 20.5, 21.8, 21.2, 22, 21.5, 20.9, 21.5)),
          )
        }

        test("sensor no history dark") {
          assertParity(
            "sensor-empty-dark",
            card("sensor") { put("entity", "sensor.temp") },
            listOf(listStates[1]),
            dark = true,
          )
        }

        test("history graph") {
          assertParity(
            "history-graph",
            card("history-graph") {
              put("title", "Climate")
              putJsonArray("entities") {
                add("sensor.temp")
                add("sensor.humidity")
                add("binary_sensor.front_door")
              }
            },
            listOf(
              listStates[1],
              entity(
                "sensor.humidity",
                "48",
                "friendly_name" to "Humidity",
                "device_class" to "humidity",
              ),
              listStates[2],
            ),
            dark = false,
            history =
              mapOf(
                "sensor.temp" to series(19, 21, 20, 23, 22),
                "sensor.humidity" to series(40, 45, 52, 48),
              ),
          )
        }

        /** No series has history: the one card-level empty state, names from `name:` overrides. */
        test("history graph all empty") {
          assertParity("history-graph-empty", meterCard(), meterStates, dark = false)
        }

        /** Some series empty: graphs for the rest, one line for each empty series. */
        test("history graph partly empty") {
          assertParity(
            "history-graph-partly-empty",
            meterCard(),
            meterStates,
            dark = true,
            history = mapOf("sensor.solar_power" to series(0, 2, 3, 1)),
          )
        }

        /**
         * A text state's bar under a number's line, the bar's window ending at the pinned clock.
         */
        test("history graph with a state bar") {
          assertParity(
            "history-graph-state-bar",
            card("history-graph") {
              putJsonArray("entities") {
                add("sensor.boiler")
                add("sensor.temp")
              }
            },
            listOf(entity("sensor.boiler", "Idle", "friendly_name" to "Boiler"), listStates[1]),
            dark = false,
            history =
              mapOf(
                "sensor.boiler" to
                  listOf("Idle", "Heating", "Pump only", "Idle").mapIndexed { i, state ->
                    ee.schimke.ha.model.HistoryPoint(
                      kotlin.time.Instant.fromEpochSeconds(i * 5 * 3600L),
                      state,
                    )
                  },
                "sensor.temp" to series(19, 21, 20),
              ),
            clock = FixedHaClock(kotlin.time.Instant.fromEpochSeconds(24 * 3600L)),
          )
        }

        test("statistic with unit and period") {
          assertParity(
            "statistic",
            card("statistic") {
              put("entity", "sensor.temp")
              put("period", "day")
              put("stat_type", "max")
            },
            listOf(listStates[1]),
            dark = false,
            statistics = mapOf("sensor.temp" to stats(19.0, 22.5, 21.0)),
          )
        }

        test("statistics graph line") {
          assertParity(
            "statistics-graph",
            card("statistics-graph") {
              put("title", "Temperature")
              putJsonArray("entities") { add("sensor.temp") }
            },
            listOf(listStates[1]),
            dark = true,
            statistics = mapOf("sensor.temp" to stats(18.0, 19.5, 21.0, 20.0, 22.0, 21.5)),
          )
        }

        test("thermostat cooling") {
          assertParity(
            "thermostat-cool",
            card("thermostat") { put("entity", "climate.office") },
            entity(
              "climate.office",
              "cool",
              "friendly_name" to "Office",
              "current_temperature" to "24.5",
              "temperature" to "22",
              "hvac_action" to "cooling",
            ),
            dark = false,
          )
        }

        test("thermostat off no target dark") {
          assertParity(
            "thermostat-off-dark",
            card("thermostat") { put("entity", "climate.office") },
            entity(
              "climate.office",
              "off",
              "friendly_name" to "Office",
              "current_temperature" to "18",
            ),
            dark = true,
          )
        }

        test("humidifier") {
          assertParity(
            "humidifier",
            card("humidifier") { put("entity", "humidifier.bedroom") },
            entity(
              "humidifier.bedroom",
              "on",
              "friendly_name" to "Bedroom",
              "current_humidity" to "38",
              "humidity" to "45",
              "action" to "humidifying",
            ),
            dark = false,
          )
        }

        test("vertical stack") {
          assertParity(
            "vertical-stack",
            stack(
              "vertical-stack",
              card("heading") { put("heading", "Kitchen") },
              tile("light.kitchen"),
              listCard("glance", "Around"),
            ),
            listStates,
            dark = false,
          )
        }

        test("horizontal stack dark") {
          assertParity(
            "horizontal-stack-dark",
            stack(
              "horizontal-stack",
              card("button") { put("entity", "switch.fan") },
              card("button") {
                put("entity", "light.kitchen")
                put("show_name", false)
              },
            ),
            listStates,
            dark = true,
          )
        }

        test("grid of mixed cards") {
          assertParity(
            "grid",
            stack(
              "grid",
              tile("sensor.temp"),
              card("entity") { put("entity", "binary_sensor.front_door") },
              card("gauge") { put("entity", "sensor.temp") },
            ),
            listStates,
            dark = false,
          )
        }

        /** The grid's own `columns` / `square` are structure: the template keeps them. */
        test("grid of buttons with columns") {
          assertParity(
            "grid-columns",
            card("grid") {
              put("columns", 4)
              put("square", false)
              put(
                "cards",
                kotlinx.serialization.json.JsonArray(
                  listOf("light.kitchen", "switch.fan", "light.kitchen", "switch.fan").map { id ->
                    card("button") { put("entity", id) }.raw
                  },
                ),
              )
            },
            listStates,
            dark = true,
          )
        }

        test("nested stacks") {
          assertParity(
            "nested-stack",
            stack(
              "vertical-stack",
              card("heading") { put("heading", "Upstairs") },
              stack("horizontal-stack", tile("light.kitchen"), tile("switch.fan")),
              card("heading") {
                put("heading", "Downstairs")
                put("heading_style", "subtitle")
              },
            ),
            listStates,
            dark = false,
          )
        }

        test("conditional showing its card") {
          assertParity(
            "conditional",
            card("conditional") {
              putJsonArray("conditions") {
                addJsonObject {
                  put("entity", "light.kitchen")
                  put("state", "on")
                }
              }
              put("card", tile("switch.fan").raw)
            },
            listStates,
            dark = false,
          )
        }

        test("entity filter on lights") {
          assertParity(
            "entity-filter",
            card("entity-filter") {
              putJsonArray("entities") {
                add("light.kitchen")
                add("switch.fan")
                add("sensor.temp")
              }
              putJsonArray("state_filter") { add("on") }
              put("card", buildJsonObject { put("title", "On now") })
            },
            listStates,
            dark = false,
          )
        }

        test("picture") {
          assertParity(
            "picture",
            card("picture") { put("name", "Garden") },
            emptyList(),
            dark = false,
          )
        }

        test("picture glance dark") {
          assertParity(
            "picture-glance-dark",
            card("picture-glance") {
              // No `image`: a glance with a picture draws it on the direct path, not from the
              // design.
              put("title", "Living room")
              putJsonArray("entities") {
                add("light.kitchen")
                add("switch.fan")
                add("binary_sensor.front_door")
              }
            },
            listStates,
            dark = true,
          )
        }

        test("markdown with state tokens") {
          assertParity(
            "markdown",
            card("markdown") {
              put("title", "House notes")
              put(
                "content",
                "## Climate\n\nIt is {{ states('sensor.temp') }} inside.\n\n- Kitchen light: {{ states('light.kitchen') }}\n- Fan: {{ states('switch.fan') }}\n\n---\n\nHave a nice day.",
              )
            },
            listStates,
            dark = false,
          )
        }

        test("markdown jinja dark") {
          assertParity(
            "markdown-jinja-dark",
            card("markdown") {
              put(
                "content",
                "{% if is_state('light.kitchen', 'on') %}# Lights on{% else %}# Lights off{% endif %}\n\nTemperature {{ states('sensor.temp') | float | round(0) }}",
              )
            },
            listStates,
            dark = true,
          )
        }

        test("markdown whole block emphasis") {
          assertParity(
            "markdown-emphasis",
            card("markdown") {
              put("title", "Repo")
              put(
                "content",
                "## **meshcore-mobile**\n\n_Mobile companion for MeshCore_\n\n_It is {{ states('sensor.temp') }} inside_\n\n- ***Kitchen light***\n- `gradlew check`",
              )
            },
            listStates,
            dark = false,
          )
        }

        test("logbook") {
          assertParity(
            "logbook",
            card("logbook") {
              put("title", "Activity")
              putJsonArray("entities") {
                add("light.kitchen")
                add("binary_sensor.front_door")
              }
            },
            listStates,
            dark = false,
          )
        }

        test("calendar") {
          fun events(vararg e: Pair<String, String>) =
            kotlinx.serialization.json.JsonArray(
              e.map { (summary, start) ->
                buildJsonObject {
                  put("summary", summary)
                  put("start", start)
                }
              },
            )
          assertParity(
            "calendar",
            card("calendar") {
              putJsonArray("entities") {
                add("calendar.family")
                add("calendar.work")
              }
            },
            listOf(
              entityJson(
                "calendar.family",
                "on",
                buildJsonObject {
                  put("friendly_name", "Family")
                  put(
                    "events",
                    events("Dentist" to "2026-10-12T09:30:00", "Football" to "2026-10-13"),
                  )
                },
              ),
              entityJson(
                "calendar.work",
                "off",
                buildJsonObject { put("events", events("Standup" to "2026-10-12T10:00:00")) },
              ),
            ),
            dark = false,
          )
        }

        test("todo list dark") {
          assertParity(
            "todo-dark",
            card("todo-list") { put("entity", "todo.shopping") },
            listOf(
              entityJson(
                "todo.shopping",
                "2",
                buildJsonObject {
                  put("friendly_name", "Shopping")
                  put(
                    "items",
                    kotlinx.serialization.json.JsonArray(
                      listOf(
                        buildJsonObject {
                          put("summary", "Milk")
                          put("status", "needs_action")
                        },
                        buildJsonObject {
                          put("summary", "Bread")
                          put("status", "needs_action")
                        },
                        buildJsonObject {
                          put("summary", "Eggs")
                          put("status", "completed")
                        },
                      ),
                    ),
                  )
                },
              ),
            ),
            dark = true,
          )
        }

        test("weather forecast") {
          assertParity(
            "weather",
            card("weather-forecast") { put("entity", "weather.home") },
            listOf(
              entityJson(
                "weather.home",
                "partlycloudy",
                buildJsonObject {
                  put("friendly_name", "Home")
                  put("temperature", "17.5")
                  put("temperature_unit", "°C")
                  put("humidity", "62")
                  put("wind_speed", "11")
                  put("wind_speed_unit", "km/h")
                  put(
                    "forecast",
                    kotlinx.serialization.json.JsonArray(
                      listOf(
                          "sunny" to "2026-10-12",
                          "rainy" to "2026-10-13",
                          "cloudy" to "2026-10-14",
                        )
                        .mapIndexed { i, (cond, dt) ->
                          buildJsonObject {
                            put("condition", cond)
                            put("temperature", "${18 + i}")
                            put("templow", "${9 + i}")
                            put("datetime", "${dt}T00:00:00")
                          }
                        },
                    ),
                  )
                },
              ),
            ),
            dark = false,
          )
        }

        test("light on dial") {
          assertParity(
            "light-dial-on",
            card("light") { put("entity", "light.kitchen") },
            entity("light.kitchen", "on", "friendly_name" to "Kitchen", "brightness" to "200"),
            dark = false,
          )
        }

        test("light off dial dark") {
          assertParity(
            "light-dial-off-dark",
            card("light") { put("entity", "light.kitchen") },
            entity("light.kitchen", "off", "friendly_name" to "Kitchen"),
            dark = true,
          )
        }

        test("media playing") {
          assertParity(
            "media-playing",
            card("media-control") { put("entity", "media_player.lounge") },
            entity(
              "media_player.lounge",
              "playing",
              "friendly_name" to "Lounge",
              "media_title" to "Blue in Green",
              "media_artist" to "Miles Davis",
              "media_position" to "95",
              "media_duration" to "337",
            ),
            dark = false,
          )
        }

        test("media paused dark") {
          assertParity(
            "media-paused-dark",
            card("media-control") { put("entity", "media_player.lounge") },
            entity(
              "media_player.lounge",
              "paused",
              "friendly_name" to "Lounge",
              "media_title" to "Podcast",
            ),
            dark = true,
          )
        }

        test("map") {
          assertParity(
            "map",
            card("map") {
              put("title", "Family")
              putJsonArray("entities") {
                add("person.alex")
                add("device_tracker.car")
              }
            },
            listOf(
              entity(
                "person.alex",
                "home",
                "friendly_name" to "Alex",
                "latitude" to "59.43",
                "longitude" to "24.75",
              ),
              entity("device_tracker.car", "away", "friendly_name" to "Car"),
            ),
            dark = false,
          )
        }

        /**
         * A row whose coordinates HA withholds draws no position line, in the template as directly.
         */
        test("map redacted position") {
          assertParity(
            "map-redacted",
            card("map") {
              putJsonArray("entities") {
                add("zone.home")
                add("person.alex")
              }
            },
            listOf(
              entity(
                "zone.home",
                "zoning",
                "friendly_name" to "Home",
                "latitude" to "<redacted>",
                "longitude" to "<redacted>",
              ),
              entity(
                "person.alex",
                "home",
                "friendly_name" to "Alex",
                "latitude" to "59.43",
                "longitude" to "24.75",
              ),
            ),
            dark = false,
          )
        }

        test("picture elements") {
          assertParity(
            "picture-elements",
            card("picture-elements") {
              putJsonArray("elements") {
                addJsonObject {
                  put("type", "state-icon")
                  put("entity", "light.kitchen")
                  put(
                    "style",
                    buildJsonObject {
                      put("left", "20%")
                      put("top", "30%")
                    },
                  )
                }
                addJsonObject {
                  put("type", "state-label")
                  put("entity", "sensor.temp")
                  put(
                    "style",
                    buildJsonObject {
                      put("left", "55%")
                      put("top", "40%")
                    },
                  )
                }
                addJsonObject {
                  put("type", "service-button")
                  put("title", "All off")
                  put("service", "light.turn_off")
                }
              }
            },
            listStates,
            dark = false,
          )
        }

        test("statistics graph bars") {
          assertParity(
            "statistics-bars",
            card("statistics-graph") {
              put("title", "Energy")
              put("chart_type", "bar")
              putJsonArray("entities") { add("sensor.temp") }
            },
            listOf(listStates[1]),
            dark = false,
            statistics = mapOf("sensor.temp" to stats(3.0, 5.5, 2.0, 7.25, 4.0)),
          )
        }

        test("statistics graph stacked dark") {
          assertParity(
            "statistics-stacked-dark",
            card("statistics-graph") {
              put("chart_type", "bar")
              put("stack", true)
              putJsonArray("entities") {
                add("sensor.temp")
                add("sensor.humidity")
              }
            },
            listOf(
              listStates[1],
              entity(
                "sensor.humidity",
                "48",
                "friendly_name" to "Humidity",
                "device_class" to "humidity",
              ),
            ),
            dark = true,
            statistics =
              mapOf(
                "sensor.temp" to stats(3.0, 5.5, 2.0, 7.0),
                "sensor.humidity" to stats(1.0, -2.0, 4.0),
              ),
          )
        }

        test("bambu ams") {
          assertParity(
            "bambu-ams",
            card("custom:ha-bambulab-ams-card") { put("entity_prefix", "x1c") },
            printer,
            dark = false,
          )
        }

        test("bambu spool dark") {
          assertParity(
            "bambu-spool-dark",
            card("custom:ha-bambulab-spool-card") {
              put("entity_prefix", "x1c")
              put("slot", 2)
            },
            printer,
            dark = true,
          )
        }

        test("bambu print status") {
          assertParity(
            "bambu-print-status",
            card("custom:ha-bambulab-print_status-card") { put("entity_prefix", "x1c") },
            printer,
            dark = false,
          )
        }

        test("bambu print status idle") {
          assertParity(
            "bambu-print-status-idle",
            card("custom:ha-bambulab-print_status-card") { put("entity_prefix", "a1mini_sn1") },
            listOf(
              entity(
                "sensor.a1mini_sn1_print_progress",
                "0",
                "friendly_name" to "A1MINI_sn1 Print progress",
              ),
              entity("sensor.a1mini_sn1_print_status", "idle"),
              entity("sensor.a1mini_sn1_current_stage", "idle"),
              entity("sensor.a1mini_sn1_current_layer", "0"),
              entity("sensor.a1mini_sn1_total_layer_count", "0"),
              entity("sensor.a1mini_sn1_nozzle_temperature", "23", "unit_of_measurement" to "°C"),
              entity("sensor.a1mini_sn1_bed_temperature", "22", "unit_of_measurement" to "°C"),
            ),
            dark = true,
          )
        }

        test("bambu print status finished") {
          assertParity(
            "bambu-print-status-finished",
            card("custom:ha-bambulab-print_status-card") { put("entity_prefix", "x1c") },
            listOf(
              entity("sensor.x1c_print_progress", "100", "friendly_name" to "X1C Print progress"),
              entity("sensor.x1c_print_status", "finish"),
              entity("sensor.x1c_nozzle_temperature", "60", "unit_of_measurement" to "°C"),
            ),
            dark = false,
          )
        }

        test("bambu print control") {
          assertParity(
            "bambu-print-control",
            card("custom:ha-bambulab-print_control-card") { put("entity_prefix", "x1c") },
            printer,
            dark = false,
          )
        }

        test("custom card renders its entities") {
          assertParity(
            "custom-card",
            card("custom:mushroom-light-card") { put("entity", "light.kitchen") },
            listStates,
            dark = false,
          )
        }

        test("custom card placeholder") {
          assertParity(
            "custom-card-placeholder",
            card("custom:clock-weather-card") { put("locale", "en") },
            listStates,
            dark = false,
          )
        }
      }
  })

private val style by lazy { ThemeStyle.TerrazzoHome }

private fun tile(entity: String, name: String? = null) =
  CardConfig(
    type = "tile",
    raw =
      buildJsonObject {
        put("type", "tile")
        put("entity", entity)
        name?.let { put("name", it) }
      },
  )

private fun entity(id: String, state: String, vararg attrs: Pair<String, String>) =
  EntityState(id, state, JsonObject(attrs.associate { (k, v) -> k to JsonPrimitive(v) }))

private fun card(type: String, block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
  CardConfig(
    type = type,
    raw =
      buildJsonObject {
        put("type", type)
        block()
      },
  )

private val listStates =
  listOf(
    entity("light.kitchen", "on", "friendly_name" to "Kitchen"),
    entity(
      "sensor.temp",
      "21.5",
      "friendly_name" to "Living room",
      "device_class" to "temperature",
      "unit_of_measurement" to "°C",
    ),
    entity("binary_sensor.front_door", "off", "device_class" to "door"),
    entity("switch.fan", "on", "friendly_name" to "Fan"),
  )

private fun listCard(type: String, title: String?) =
  card(type) {
    title?.let { put("title", it) }
    putJsonArray("entities") {
      add("light.kitchen")
      addJsonObject {
        put("entity", "sensor.temp")
        put("name", "Temperature")
      }
      addJsonObject {
        put("entity", "binary_sensor.front_door")
        put("name", "Front door")
        put("tap_action", buildJsonObject { put("action", "more-info") })
      }
      add("switch.fan")
    }
  }

/** This clock's instant and zone, without [HaClock.isFrozen]: the live document path. */
private fun HaClock.unfrozen(): HaClock =
  if (!isFrozen) this
  else
    object : HaClock {
      override fun now() = this@unfrozen.now()

      override fun zone() = this@unfrozen.zone()
    }

// Availability: a template is captured available (placeholder `off`) and dims only once the
// pushed `<slot>.is_available` says otherwise, so these also prove the dimming follows the live
// binding rather than the capture.

private val unavailableStates =
  listOf(
    entity("light.kitchen", "unavailable", "friendly_name" to "Kitchen"),
    entity(
      "sensor.temp",
      "unknown",
      "device_class" to "temperature",
      "unit_of_measurement" to "°C",
    ),
    entity("binary_sensor.front_door", "off", "device_class" to "door"),
    entity("switch.fan", "on", "friendly_name" to "Fan"),
  )

private fun gauge(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) =
  card("gauge") {
    put("entity", "sensor.cpu")
    block()
  }

private val cpu = entity("sensor.cpu", "64", "friendly_name" to "CPU", "unit_of_measurement" to "%")

private fun series(vararg values: Number) = values.mapIndexed { i, v ->
  ee.schimke.ha.model.HistoryPoint(
    kotlin.time.Instant.fromEpochMilliseconds(i * 600_000L),
    v.toString(),
  )
}

private val meterStates =
  listOf(
    entity("sensor.meter_import", "1.2", "friendly_name" to "Electricity Meter Import Rate"),
    entity("sensor.meter_export", "0.4", "friendly_name" to "Electricity Meter Export Rate"),
    entity("sensor.solar_power", "3.1", "friendly_name" to "solaredge Current power"),
  )

private fun meterCard() =
  card("history-graph") {
    put("title", "Energy")
    put("hours_to_show", 48)
    putJsonArray("entities") {
      addJsonObject {
        put("entity", "sensor.meter_import")
        put("name", "Import")
      }
      addJsonObject {
        put("entity", "sensor.meter_export")
        put("name", "Export")
      }
      add("sensor.solar_power")
    }
  }

private fun stats(vararg means: Double) = means.mapIndexed { i, v ->
  ee.schimke.ha.model.StatisticPoint(
    kotlin.time.Instant.fromEpochMilliseconds(i * 3_600_000L),
    mean = v,
    min = v - 1,
    max = v + 1,
  )
}

private fun stack(type: String, vararg children: CardConfig) =
  card(type) { put("cards", kotlinx.serialization.json.JsonArray(children.map { it.raw })) }

private fun entityJson(id: String, state: String, attrs: JsonObject) = EntityState(id, state, attrs)

private val printer =
  listOf(
    entity(
      "sensor.x1c_ams_1_tray_1",
      "Bambu PLA Basic",
      "color" to "#F2C200FF",
      "remain" to "80",
      "active" to "true",
    ),
    entity(
      "sensor.x1c_ams_1_tray_2",
      "Generic PETG",
      "color" to "#1E5AA8FF",
      "remain" to "35",
      "active" to "false",
    ),
    entity(
      "sensor.x1c_ams_1_tray_3",
      "unknown",
      "remain_enabled" to "false",
      "active" to "false",
    ),
    entity("sensor.x1c_print_progress", "42", "friendly_name" to "X1C Print progress"),
    entity("sensor.x1c_current_stage", "printing"),
    entity("sensor.x1c_current_layer", "120"),
    entity("sensor.x1c_total_layer_count", "300"),
    entity("sensor.x1c_remaining_time", "95"),
    entity("sensor.x1c_nozzle_temperature", "219.5", "unit_of_measurement" to "°C"),
    entity("sensor.x1c_target_nozzle_temperature", "220"),
    entity("button.x1c_pause_printing", "unknown"),
    entity("button.x1c_stop_printing", "unknown"),
  )
