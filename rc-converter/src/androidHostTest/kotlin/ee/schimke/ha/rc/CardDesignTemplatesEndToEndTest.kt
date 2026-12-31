package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.client.design.DesignRepository
import ee.schimke.ha.client.design.DesignServerConfig
import ee.schimke.ha.client.design.RefreshResult
import ee.schimke.ha.design.CardBindingRecipe
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSourceKind
import ee.schimke.ha.design.InMemoryDesignStore
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The card design server spike end to end, with no real server: capture a values-free tile
 * template, publish it as the static files a host would serve, fetch it through the client
 * repository from a fake host, then resolve it for a live card and derive the slot bindings the
 * player receives.
 */
val CardDesignTemplatesEndToEndTest by testSuite {
  robolectricTestSuite<CardDesignTemplatesEndToEndTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class CardDesignTemplatesEndToEndTestContent :
  RobolectricTestSuiteContent({
    test("a card style is keyed by its own palette and captures") {
      fun key(style: ThemeStyle, dark: Boolean, cardStyle: HaUberTheme) =
        assertNotNull(
          CardDesignTemplates.keyFor(card, snapshot, style, dark, cardStyle = cardStyle),
        )

      // Its own palette: the app palette doesn't change the design, so the key doesn't name it.
      val lcd = key(ThemeStyle.TerrazzoHome, dark = true, HaUberTheme.Lcd)
      assertEquals(DesignKey.styledTheme(HaUberTheme.Lcd.id, dark = true), lcd.theme)
      assertEquals(lcd, key(ThemeStyle.Material3, dark = true, HaUberTheme.Lcd))
      assertEquals(HaUberTheme.Lcd.id, lcd.cardStyle)
      // Console is dark only, so light and dark ask for the same design.
      assertEquals(
        key(ThemeStyle.Material3, dark = false, HaUberTheme.Console),
        key(ThemeStyle.Material3, dark = true, HaUberTheme.Console),
      )
      assertEquals(listOf(true), CardDesignTemplates.modesOf(HaUberTheme.Console))
      // Classic keeps its baked app palette.
      assertEquals(
        DesignKey.bakedTheme(ThemeStyle.Material3.name, dark = false),
        key(ThemeStyle.Material3, dark = false, HaUberTheme.Classic).theme,
      )

      val context = org.robolectric.RuntimeEnvironment.getApplication()
      assertTrue(CardDesignTemplates.capture(context, lcd).bytes.isNotEmpty())
    }

    test("the library reads its store before capturing and writes what it captures") {
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val stored = key(ThemeStyle.Material3, HaUberTheme.Braun, dark = false)
      val captured = key(ThemeStyle.Material3, HaUberTheme.Braun, dark = true)
      val written = HashMap<DesignKey, ByteArray>()
      val marker = "a template from the store".encodeToByteArray()
      CardDesignLibrary.store =
        object : LocalDesignStore {
          override fun read(key: DesignKey) = if (key == stored) marker else null

          override fun write(key: DesignKey, bytes: ByteArray) {
            written[key] = bytes
          }
        }
      try {
        assertContentEquals(marker, CardDesignLibrary.template(context, stored))
        assertFalse(stored in written, "a stored template isn't captured again")
        val bytes = CardDesignLibrary.template(context, captured)
        assertContentEquals(bytes, written[captured])
      } finally {
        CardDesignLibrary.store = null
      }
    }

    test("template is values free published fetched and bound") {
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val key =
        assertNotNull(
          CardDesignTemplates.keyFor(card, snapshot, ThemeStyle.TerrazzoHome, dark = false),
        )

      // Pipeline: capture the template and publish the host's files.
      val built = CardDesignTemplates.capture(context, key)
      val document = String(built.bytes, Charsets.ISO_8859_1)
      for (binding in listOf("light.s0.state", "light.s0.name", "light.s0.is_on")) {
        assertTrue(binding in document, "template binds $binding")
      }
      assertFalse("light.kitchen" in document, "template must not name a real entity")
      assertFalse("Kitchen" in document, "template must not bake the card's name")
      // The placeholder name appears once, as the `light.s0.name` binding's initial value. Content
      // descriptions read that binding too, so TalkBack never gets a baked placeholder.
      assertEquals(
        1,
        Regex(Regex.escape(CardDesignSlots.NAME_PLACEHOLDER)).findAll(document).count(),
        "placeholder name baked outside its binding",
      )
      val output = DesignPublisher.publish(listOf(built), serial = 1, nowEpochMs = NOW)

      // Client: fetch from a fake static host and resolve the live card's key.
      val host =
        HttpClient(
          MockEngine { request ->
            val body =
              output.files[request.url.encodedPath.removePrefix("/designs/")]
                ?: return@MockEngine respondError(HttpStatusCode.NotFound)
            respond(body, HttpStatusCode.OK)
          },
        )
      val repository =
        DesignRepository(
          DesignServerConfig(baseUrl = "https://example.test/designs", allowUnsigned = true),
          InMemoryDesignStore(),
          host,
        ) {
          NOW
        }
      assertEquals(RefreshResult.Updated, repository.refresh())
      val blob = assertNotNull(repository.resolve(key))
      assertEquals(DesignSourceKind.Fresh, blob.source)
      assertContentEquals(built.bytes, blob.bytes)

      // Host: the values the player receives, under the template's slot names.
      val bindings = CardDesignSlots.slotBindings(card, snapshot)
      assertEquals("Kitchen", bindings.strings["light.s0.name"])
      assertEquals(true, bindings.booleans["light.s0.is_on"])
    }

    test("a designed sensor tile draws its meter on the numeric binding") {
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val sensorCard =
        CardConfig(
          type = "tile",
          raw =
            buildJsonObject {
              put("type", "tile")
              put("entity", "sensor.porch")
            },
        )
      fun porch(state: String) =
        HaSnapshot(
          states =
            mapOf(
              "sensor.porch" to
                EntityState(
                  "sensor.porch",
                  state,
                  kotlinx.serialization.json.JsonObject(
                    mapOf(
                      "device_class" to kotlinx.serialization.json.JsonPrimitive("temperature"),
                      "unit_of_measurement" to kotlinx.serialization.json.JsonPrimitive("°F"),
                    ),
                  ),
                ),
            ),
        )
      val key =
        assertNotNull(
          CardDesignTemplates.keyFor(
            sensorCard,
            porch("71.6"),
            ThemeStyle.Material3,
            dark = true,
            cardStyle = HaUberTheme.Lcd,
          ),
        )
      assertEquals("device_class=temperature;domain=sensor;unit=°F", key.shape)

      // The LCD family draws its segment-column glyph off the slot's numeric binding.
      val document = String(CardDesignLibrary.template(context, key), Charsets.ISO_8859_1)
      assertTrue("sensor.s0.numeric_state" in document, "the meter glyph reads numeric_state")
      assertTrue(CardBindingRecipe.BINDING in document, "the template carries the tile recipe")

      // Host: slot bindings with the card's on top, as playback pushes them. A numeric state goes
      // through as is; a non-numeric one rests the glyph at 0 rather than NaN.
      val tile = assertNotNull(defaultRegistry().get("tile"))
      fun pushed(state: String): Float? =
        tile.designBindings(sensorCard, porch(state))?.floats?.get("sensor.s0.numeric_state")
          ?: CardDesignSlots.slotBindings(sensorCard, porch(state))
            .floats["sensor.s0.numeric_state"]
      assertEquals(71.6f, pushed("71.6"))
      assertEquals(0f, pushed("unavailable"))
    }

    test("library serves shapes the server does not") {
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val doorCard =
        CardConfig(
          type = "tile",
          raw =
            buildJsonObject {
              put("type", "tile")
              put("entity", "binary_sensor.front_door")
            },
        )
      val doorSnapshot =
        HaSnapshot(
          states =
            mapOf(
              "binary_sensor.front_door" to
                EntityState(
                  "binary_sensor.front_door",
                  "on",
                  kotlinx.serialization.json.JsonObject(
                    mapOf("device_class" to kotlinx.serialization.json.JsonPrimitive("door")),
                  ),
                ),
            ),
        )
      val key =
        assertNotNull(
          CardDesignTemplates.keyFor(doorCard, doorSnapshot, ThemeStyle.Material3, dark = true),
        )
      assertEquals("device_class=door;domain=binary_sensor", key.shape)
      assertFalse(
        key in CardDesignTemplates.spikeKeys(),
        "a shape the server spike doesn't publish",
      )

      val bytes = CardDesignLibrary.template(context, key)
      val document = String(bytes, Charsets.ISO_8859_1)
      assertTrue("binary_sensor.s0.state" in document)
      assertTrue("binary_sensor.s0.name" in document)
      assertFalse("front_door" in document)
      // Memoized: the second lookup is the same document, not a fresh capture.
      assertTrue(bytes === CardDesignLibrary.template(context, key))
    }

    for ((type, entity) in
      listOf(
        "weather-forecast" to EntityState("weather.home", "cloudy"),
        "sensor" to EntityState("sensor.porch", "71.6"),
        "statistic" to EntityState("sensor.porch", "71.6"),
      )) {
      test("a tap on a $type card opens its details") {
        val oneEntity =
          CardConfig(
            type = type,
            raw =
              buildJsonObject {
                put("type", type)
                put("entity", entity.entityId)
              },
          )
        val states = HaSnapshot(states = mapOf(entity.entityId to entity))
        val key =
          assertNotNull(
            CardDesignTemplates.keyFor(oneEntity, states, ThemeStyle.Material3, dark = true),
          )
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val document = String(CardDesignLibrary.template(context, key), Charsets.ISO_8859_1)
        assertTrue("HaAction.MoreInfo" in document)
      }
    }

    test("configured off resolves nothing") {
      val repository = DesignRepository(DesignServerConfig.Off, InMemoryDesignStore(), null) { NOW }
      assertEquals(RefreshResult.Disabled, repository.refresh(force = true))
      val key =
        assertNotNull(
          CardDesignTemplates.keyFor(card, snapshot, ThemeStyle.TerrazzoHome, dark = false),
        )
      assertEquals(null, repository.resolve(key))
    }

    test("template tap runs the cards own action") {
      val playback = CardDesignTemplates.playback(card, ByteArray(0))
      // The tile's default tap for a light, on the real entity — never anything the template
      // encodes.
      assertEquals(defaultTapActionFor("light.kitchen"), playback.tapAction)
    }

    test("a tile's icon toggles and the rest of it opens details") {
      val toggle = ee.schimke.ha.rc.components.HaAction.Toggle("light.s0")
      val details = ee.schimke.ha.rc.components.HaAction.MoreInfo("light.s0")
      val playback = CardDesignTemplates.playback(card, ByteArray(0))
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.Toggle("light.kitchen"),
        playback.resolveTap(toggle),
      )
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.MoreInfo("light.kitchen"),
        playback.resolveTap(details),
      )
      // Its own tap_action is the whole tile's.
      val configured =
        CardConfig(
          type = card.type,
          raw =
            buildJsonObject {
              card.raw.forEach { (key, value) -> put(key, value) }
              put("tap_action", buildJsonObject { put("action", "toggle") })
            },
        )
      val whole = CardDesignTemplates.playback(configured, ByteArray(0))
      for (tap in listOf(toggle, details)) {
        assertEquals(
          ee.schimke.ha.rc.components.HaAction.Toggle("light.kitchen"),
          whole.resolveTap(tap),
        )
      }
    }

    test("template default taps never actuate covers or locks") {
      fun tap(type: String, entity: String) =
        CardDesignTemplates.playback(
            CardConfig(
              type = type,
              raw =
                buildJsonObject {
                  put("type", type)
                  put("entity", entity)
                },
            ),
            ByteArray(0),
          )
          .tapAction
      // A light still toggles, but a garage door or a lock opens more-info, as in HA.
      for (type in listOf("button", "tile", "entity")) {
        assertEquals(
          ee.schimke.ha.rc.components.HaAction.Toggle("light.kitchen"),
          tap(type, "light.kitchen"),
        )
        assertEquals(
          ee.schimke.ha.rc.components.HaAction.MoreInfo("cover.garage_door"),
          tap(type, "cover.garage_door"),
        )
        assertEquals(
          ee.schimke.ha.rc.components.HaAction.MoreInfo("lock.front_door"),
          tap(type, "lock.front_door"),
        )
      }
    }

    test("list template tap runs the tapped rows own action") {
      val list =
        CardConfig(
          type = "glance",
          raw =
            buildJsonObject {
              put("type", "glance")
              put(
                "entities",
                kotlinx.serialization.json.buildJsonArray {
                  add(kotlinx.serialization.json.JsonPrimitive("light.kitchen"))
                  add(
                    buildJsonObject {
                      put("entity", "sensor.temp")
                      put("tap_action", buildJsonObject { put("action", "none") })
                    },
                  )
                },
              )
            },
        )
      val playback = CardDesignTemplates.playback(list, ByteArray(0))
      val toggleS0 = ee.schimke.ha.rc.components.HaAction.Toggle("light.s0")
      assertEquals(defaultTapActionFor("light.kitchen"), playback.resolveTap(toggleS0))
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.None,
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.MoreInfo("sensor.s1")),
      )
      // Anything the template encodes beyond a slot reference is ignored.
      assertEquals(
        playback.tapAction,
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.Url("https://evil.test")),
      )
      assertEquals(
        playback.tapAction,
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.Toggle("light.s9")),
      )
    }

    test("alarm template taps are rebuilt from the cards own config") {
      val alarm =
        CardConfig(
          type = "alarm-panel",
          raw =
            buildJsonObject {
              put("type", "alarm-panel")
              put("entity", "alarm_control_panel.home")
              put(
                "states",
                kotlinx.serialization.json.buildJsonArray {
                  add(kotlinx.serialization.json.JsonPrimitive("arm_home"))
                },
              )
            },
        )
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "alarm_control_panel.home" to
                EntityState(
                  "alarm_control_panel.home",
                  "disarmed",
                  kotlinx.serialization.json.JsonObject(
                    mapOf("code_arm_required" to kotlinx.serialization.json.JsonPrimitive(false)),
                  ),
                ),
            ),
        )
      val playback = CardDesignTemplates.playback(alarm, ByteArray(0))
      val slot = "alarm_control_panel.s0"
      // The template's code length is ignored; the entity says no code is needed.
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.AlarmIntent("alarm_control_panel.home", "arm_home", 0),
        playback.resolveTap(
          ee.schimke.ha.rc.components.HaAction.AlarmIntent(slot, "arm_home", 4),
          snapshot,
        ),
      )
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.AlarmKey("alarm_control_panel.home", "7"),
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.AlarmKey(slot, "7"), snapshot),
      )
      // A service this card doesn't offer, or a key that isn't on the keypad, never runs.
      for (forged in
        listOf(
          ee.schimke.ha.rc.components.HaAction.AlarmIntent(slot, "disarm", 0),
          ee.schimke.ha.rc.components.HaAction.AlarmKey(slot, "1234"),
        )) {
        assertEquals(playback.slotTapActions[0], playback.resolveTap(forged, snapshot))
      }
      // With the keypad hidden, no key is accepted at all.
      val noKeypad =
        CardDesignTemplates.playback(
          CardConfig(
            type = "alarm-panel",
            raw =
              kotlinx.serialization.json.JsonObject(
                alarm.raw + ("show_keypad" to kotlinx.serialization.json.JsonPrimitive(false)),
              ),
          ),
          ByteArray(0),
        )
      assertEquals(
        noKeypad.slotTapActions[0],
        noKeypad.resolveTap(ee.schimke.ha.rc.components.HaAction.AlarmKey(slot, "7"), snapshot),
      )
    }

    test("template images resolve only to the cards own picture") {
      val camera =
        CardConfig(
          type = "picture-entity",
          raw =
            buildJsonObject {
              put("type", "picture-entity")
              put("entity", "camera.driveway")
            },
        )
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "camera.driveway" to
                EntityState(
                  "camera.driveway",
                  "idle",
                  kotlinx.serialization.json.JsonObject(
                    mapOf("entity_picture" to kotlinx.serialization.json.JsonPrimitive("/cam?t=1")),
                  ),
                ),
            ),
        )
      val playback = CardDesignTemplates.playback(camera, ByteArray(0))
      assertEquals(
        "/cam?t=1",
        playback.bitmapUrl(CardDesignSlots.pictureUrl("camera.s0"), snapshot),
      )
      // Another slot, another attribute, or a URL of the template's own choosing: never fetched.
      for (url in
        listOf(
          CardDesignSlots.pictureUrl("camera.s1"),
          "rc-slot://camera.s0/token",
          "https://tracker.test/pixel.png",
        )) {
        assertEquals(null, playback.bitmapUrl(url, snapshot), url)
      }
    }

    test("thermostat stepper is rebuilt from the live target") {
      val card =
        CardConfig(
          type = "thermostat",
          raw =
            buildJsonObject {
              put("type", "thermostat")
              put("entity", "climate.office")
            },
        )
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "climate.office" to
                EntityState(
                  "climate.office",
                  "heat",
                  kotlinx.serialization.json.JsonObject(
                    mapOf(
                      "temperature" to kotlinx.serialization.json.JsonPrimitive("21"),
                      "target_temp_step" to kotlinx.serialization.json.JsonPrimitive("1"),
                    ),
                  ),
                ),
            ),
        )
      val registry = CardDesignTemplates.defaultTemplateRegistry
      val converter = registry.get("thermostat")!!
      val input = converter.designTemplate(converter.designProperties(card, snapshot)!!)!!
      // The steppers the template itself renders, against its placeholder slot.
      val templateDial = ee.schimke.ha.rc.cards.thermostatDial(input.card, input.snapshot)
      val liveDial = ee.schimke.ha.rc.cards.thermostatDial(card, snapshot)
      val playback = CardDesignTemplates.playback(card, ByteArray(0))
      assertEquals(
        liveDial.incrementAction,
        playback.resolveTap(templateDial.incrementAction, snapshot),
      )
      assertEquals(
        liveDial.decrementAction,
        playback.resolveTap(templateDial.decrementAction, snapshot),
      )
      // A set_temperature of the template's own choosing never runs.
      val forged =
        ee.schimke.ha.rc.components.HaAction.CallService(
          "climate",
          "set_temperature",
          "climate.s0",
          kotlinx.serialization.json.JsonObject(
            mapOf("temperature" to kotlinx.serialization.json.JsonPrimitive(35)),
          ),
        )
      assertEquals(playback.slotTapActions[0], playback.resolveTap(forged, snapshot))
    }

    test("container taps resolve through the tapped child") {
      val glance = buildJsonObject {
        put("type", "glance")
        put(
          "entities",
          kotlinx.serialization.json.buildJsonArray {
            add(kotlinx.serialization.json.JsonPrimitive("switch.fan"))
            add(
              buildJsonObject {
                put("entity", "sensor.temp")
                put("tap_action", buildJsonObject { put("action", "none") })
              },
            )
          },
        )
      }
      val stack =
        CardConfig(
          type = "vertical-stack",
          raw =
            buildJsonObject {
              put("type", "vertical-stack")
              put(
                "cards",
                kotlinx.serialization.json.buildJsonArray {
                  add(card.raw)
                  add(glance)
                },
              )
            },
        )
      val playback = CardDesignTemplates.playback(stack, ByteArray(0))
      // Slot 0 is the tile's light; slots 1 and 2 are the glance rows.
      assertEquals(
        defaultTapActionFor("light.kitchen"),
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.Toggle("light.s0"), snapshot),
      )
      assertEquals(
        defaultTapActionFor("switch.fan"),
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.Toggle("switch.s1"), snapshot),
      )
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.None,
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.MoreInfo("sensor.s2"), snapshot),
      )
      // Children's card-level bindings are namespaced per child; slots are one sequence.
      val bindings = playback.bindings(snapshot, SystemHaClock)
      assertEquals("Kitchen", bindings.strings["light.s0.name"])
      assertTrue("switch.s1.state" in bindings.strings)
    }

    test("todo tap runs the live item at the tapped position") {
      val todo =
        CardConfig(
          type = "todo-list",
          raw =
            buildJsonObject {
              put("type", "todo-list")
              put("entity", "todo.shopping")
            },
        )
      fun item(summary: String, status: String) = buildJsonObject {
        put("summary", summary)
        put("status", status)
      }
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "todo.shopping" to
                EntityState(
                  "todo.shopping",
                  "1",
                  kotlinx.serialization.json.JsonObject(
                    mapOf(
                      "items" to
                        kotlinx.serialization.json.JsonArray(
                          listOf(item("Milk", "needs_action"), item("Eggs", "completed")),
                        ),
                    ),
                  ),
                ),
            ),
        )
      val playback = CardDesignTemplates.playback(todo, ByteArray(0))
      fun update(entity: String, summary: String, status: String) =
        ee.schimke.ha.rc.components.HaAction.CallService(
          "todo",
          "update_item",
          entity,
          buildJsonObject {
            put("item", summary)
            put("status", status)
          },
        )
      // The template's first active item completes the live first active item.
      assertEquals(
        update("todo.shopping", "Milk", "completed"),
        playback.resolveTap(update("todo.s0", "Item a0", "completed"), snapshot),
      )
      assertEquals(
        update("todo.shopping", "Eggs", "needs_action"),
        playback.resolveTap(update("todo.s0", "Item d0", "needs_action"), snapshot),
      )
      // An item the template names itself never reaches Home Assistant.
      assertEquals(
        playback.slotTapActions[0],
        playback.resolveTap(update("todo.s0", "Buy a boat", "completed"), snapshot),
      )
    }

    test("picture element taps run the elements own config") {
      val card =
        CardConfig(
          type = "picture-elements",
          raw =
            buildJsonObject {
              put("type", "picture-elements")
              put(
                "elements",
                kotlinx.serialization.json.buildJsonArray {
                  add(
                    buildJsonObject {
                      put("type", "service-button")
                      put("title", "All off")
                      put(
                        "tap_action",
                        buildJsonObject {
                          put("action", "navigate")
                          put("navigation_path", "/lovelace/1")
                        },
                      )
                    },
                  )
                },
              )
            },
        )
      val playback = CardDesignTemplates.playback(card, ByteArray(0))
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.Navigate("/lovelace/1"),
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.Navigate("#el-0"), snapshot),
      )
      // A navigation of the template's own choosing goes nowhere new.
      assertEquals(
        playback.tapAction,
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.Navigate("/admin"), snapshot),
      )
    }

    test("bambu control tap presses the clients printer button") {
      val card =
        CardConfig(
          type = "custom:ha-bambulab-print_control-card",
          raw =
            buildJsonObject {
              put("type", "custom:ha-bambulab-print_control-card")
              put("entity_prefix", "x1c")
            },
        )
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "button.x1c_pause_printing" to EntityState("button.x1c_pause_printing", "unknown"),
              "button.x1c_stop_printing" to EntityState("button.x1c_stop_printing", "unknown"),
            ),
        )
      val playback = CardDesignTemplates.playback(card, ByteArray(0))
      fun press(entity: String) =
        ee.schimke.ha.rc.components.HaAction.CallService(
          "button",
          "press",
          entity,
          kotlinx.serialization.json.JsonObject(emptyMap()),
        )
      assertEquals(
        press("button.x1c_pause_printing"),
        playback.resolveTap(press("button.rcslot_pause_printing"), snapshot),
      )
      // A button this printer doesn't have, or any other entity, is never pressed.
      assertEquals(
        playback.tapAction,
        playback.resolveTap(press("button.rcslot_resume_printing"), snapshot),
      )
      assertEquals(
        playback.tapAction,
        playback.resolveTap(press("button.garage_door_open"), snapshot),
      )
    }

    test("picture card tap runs its own configured tap") {
      val picture =
        CardConfig(
          type = "picture",
          raw =
            buildJsonObject {
              put("type", "picture")
              put("name", "Garden")
              put(
                "tap_action",
                buildJsonObject {
                  put("action", "navigate")
                  put("navigation_path", "/lovelace/cameras")
                },
              )
            },
        )
      val converter = CardDesignTemplates.defaultTemplateRegistry.get("picture")!!
      val input = converter.designTemplate(converter.designProperties(picture, HaSnapshot())!!)!!
      // The template carries a tap marker, so it is clickable at all.
      assertTrue(input.card.raw["tap_action"] != null)
      val playback = CardDesignTemplates.playback(picture, ByteArray(0))
      assertEquals(
        ee.schimke.ha.rc.components.HaAction.Navigate("/lovelace/cameras"),
        playback.resolveTap(ee.schimke.ha.rc.components.HaAction.Navigate("#card"), snapshot),
      )
    }

    test("repeated pictures in a stack each resolve") {
      fun camera() = buildJsonObject {
        put("type", "picture-entity")
        put("entity", "camera.driveway")
      }
      val stack =
        CardConfig(
          type = "vertical-stack",
          raw =
            buildJsonObject {
              put("type", "vertical-stack")
              put(
                "cards",
                kotlinx.serialization.json.buildJsonArray {
                  add(camera())
                  add(camera())
                },
              )
            },
        )
      val snapshot =
        HaSnapshot(
          states =
            mapOf(
              "camera.driveway" to
                EntityState(
                  "camera.driveway",
                  "idle",
                  kotlinx.serialization.json.JsonObject(
                    mapOf("entity_picture" to kotlinx.serialization.json.JsonPrimitive("/cam")),
                  ),
                ),
            ),
        )
      val playback = CardDesignTemplates.playback(stack, ByteArray(0))
      assertEquals("/cam", playback.bitmapUrl(CardDesignSlots.pictureUrl("camera.s0"), snapshot))
      assertEquals("/cam", playback.bitmapUrl(CardDesignSlots.pictureUrl("camera.s1"), snapshot))
      assertEquals(null, playback.bitmapUrl(CardDesignSlots.pictureUrl("light.s1"), snapshot))
    }

    /**
     * With `-PcardDesignsOut=<dir>`, writes every spike design as the files a static host serves.
     * Skipped otherwise.
     */
    test("publish spike designs") {
      val out = System.getProperty("cardDesignsOut") ?: return@test
      val context = org.robolectric.RuntimeEnvironment.getApplication()
      val output =
        DesignPublisher.publish(
          CardDesignTemplates.buildAll(context),
          serial = System.currentTimeMillis(),
          nowEpochMs = System.currentTimeMillis(),
        )
      for ((path, bytes) in output.files) {
        java.io.File(out, path).apply { parentFile?.mkdirs() }.writeBytes(bytes)
      }
    }
  })

private const val NOW = 1_700_000_000_000L

private val card by lazy {
  CardConfig(
    type = "tile",
    raw =
      buildJsonObject {
        put("type", "tile")
        put("entity", "light.kitchen")
        put("name", "Kitchen")
      },
  )
}

private val snapshot by lazy {
  HaSnapshot(states = mapOf("light.kitchen" to EntityState("light.kitchen", "on")))
}

private fun key(style: ThemeStyle, cardStyle: HaUberTheme, dark: Boolean) =
  assertNotNull(CardDesignTemplates.keyFor(card, snapshot, style, dark, cardStyle = cardStyle))
