package ee.schimke.terrazzo.shared

import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.designs.LibraryCaptureProfile
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CommonCaptureHost
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * The web app asks the design server for a card's design by its exact key, and plays what comes
 * back with its own bindings: the key must be the phone app's, carry no values, and the design the
 * server captures for it must bind completely from the host.
 */
class ExactDesignKeyTest {
  private val host = CommonCaptureHost(LibraryCaptureProfile.OPERATIONS)

  private fun card(json: String) =
    Json.parseToJsonElement(json).jsonObject.let { CardConfig(it["type"].toString().trim('"'), it) }

  private fun state(id: String, state: String, attributes: String = "{}") =
    id to EntityState(id, state, Json.parseToJsonElement(attributes) as JsonObject)

  private val cases =
    listOf(
      card("""{"type":"tile","entity":"light.kitchen","name":"Kitchen"}""") to
        HaSnapshot(mapOf(state("light.kitchen", "on", """{"friendly_name":"Kitchen"}"""))),
      card("""{"type":"entity","entity":"sensor.outside"}""") to
        HaSnapshot(
          mapOf(
            state(
              "sensor.outside",
              "12.5",
              """{"friendly_name":"Outside","unit_of_measurement":"°C","device_class":"temperature"}""",
            ),
          ),
        ),
      card("""{"type":"gauge","entity":"sensor.power","min":0,"max":3000}""") to
        HaSnapshot(
          mapOf(
            state(
              "sensor.power",
              "1100",
              """{"friendly_name":"Power","unit_of_measurement":"W"}""",
            ),
          ),
        ),
    )

  @Test
  fun theKeyIsThePhoneAppsAndCarriesNoValues() {
    for ((card, snapshot) in cases) {
      val key = assertNotNull(exactDesignKey(card, snapshot, "classic", dark = true), card.type)
      assertEquals(
        CardDesignTemplates.keyFor(card, snapshot, ThemeStyle.entries.first(), true),
        key,
      )
      assertEquals(DesignSurface.MobileApp, key.surface)
      val wire = key.toString()
      for (value in listOf("kitchen", "Kitchen", "outside", "12.5", "1100", "power")) {
        assertFalse(value in wire, "${card.type}'s key must not carry \"$value\": $wire")
      }
    }
  }

  @Test
  fun aCardStyleIsPartOfTheKey() {
    val (card, snapshot) = cases.first()
    val styled = HaUberTheme.all.first { it.id != HaUberTheme.Classic.id }
    assertEquals(
      CardDesignTemplates.keyFor(
        card,
        snapshot,
        ThemeStyle.entries.first(),
        false,
        cardStyle = styled,
      ),
      exactDesignKey(card, snapshot, styled.id, dark = false),
    )
  }

  @Test
  fun theServersDesignForTheKeyBindsFromTheHost() {
    for ((card, snapshot) in cases) {
      val key = assertNotNull(exactDesignKey(card, snapshot, "classic", dark = false))
      val bytes = CardDesignTemplates.capture(host, key).bytes
      assertTrue(canPlayWithCmp(bytes), "${card.type} plays in the web player")
      assertTrue(
        canBindWithCmp(bytes, exactTemplateBindings(card, snapshot, bytes)),
        "${card.type}'s design binds every value it declares",
      )
    }
  }

  private val doorbell =
    HaSnapshot(
      mapOf(
        "event.front_door" to
          EntityState(
            "event.front_door",
            (Clock.System.now() - 41.minutes).toString(),
            Json.parseToJsonElement(
              """{"friendly_name":"Front door","device_class":"motion","event_type":"Person"}""",
            ) as JsonObject,
          ),
      ),
    )

  private val doorbellTile =
    card(
      """{"type":"tile","entity":"event.front_door","icon":"mdi:cctv",
        "state_content":["state","event_type"],"grid_options":{"columns":6},
        "tap_action":{"action":"more-info"}}""",
    )

  @Test
  fun aTileWithStateContentKeepsItsOwnIcon() {
    val key = assertNotNull(exactDesignKey(doorbellTile, doorbell, "classic", dark = false))
    val plain = card("""{"type":"tile","entity":"event.front_door","icon":"mdi:cctv"}""")
    assertEquals(exactDesignKey(plain, doorbell, "classic", dark = false), key)
    assertTrue("state_icon=cctv" in key.shape, key.shape)
    for (value in listOf("front_door", "Front door", "Person", "event_type")) {
      assertFalse(value in key.toString(), "the key must not carry \"$value\": $key")
    }
  }

  @Test
  fun aTilesStateContentIsPushedUnderTheStateItsDesignDraws() {
    val label = stateContentBindings(doorbellTile, doorbell)
    assertEquals(mapOf("event.s0.state" to RcNamedValue.Text("41 min ago · Person")), label)

    val key = assertNotNull(exactDesignKey(doorbellTile, doorbell, "classic", dark = false))
    val bytes = CardDesignTemplates.capture(host, key).bytes
    val bindings = exactTemplateBindings(doorbellTile, doorbell, bytes)
    assertTrue(label.keys.single() in bindings, "the design's own state line is replaced")
    assertTrue(canBindWithCmp(bytes, bindings + label))
  }

  @Test
  fun aClimateTileHasADesignThatShowsItsStateContent() {
    val thermostat =
      """{"friendly_name":"Downstairs","hvac_action":"idle","current_temperature":22.2,
        "temperature":20.9}"""
    val tiles =
      mapOf(
        """{"type":"tile","entity":"climate.downstairs"}""" to "Heat · 22.2 °C",
        """{"type":"tile","entity":"climate.downstairs","name":"Downstairs",
          "state_content":["hvac_action","current_temperature"],
          "tap_action":{"action":"more-info"}}""" to
          "Idle · 22.2 °C",
        """{"type":"tile","entity":"climate.downstairs","state_content":"state"}""" to "Heat",
      )
    val heating =
      HaSnapshot(mapOf(state("climate.downstairs", "heat", thermostat)), temperatureUnit = "°C")
    for ((config, line) in tiles) {
      val tile = card(config)
      val key = assertNotNull(exactDesignKey(tile, heating, "classic", dark = false), config)
      for (value in listOf("downstairs", "Downstairs", "22.2", "20.9")) {
        assertFalse(value in key.toString(), "the key must not carry \"$value\": $key")
      }
      val label = stateContentBindings(tile, heating)
      assertEquals(mapOf("climate.s0.state_label" to RcNamedValue.Text(line)), label)
      val bytes = CardDesignTemplates.capture(host, key).bytes
      assertTrue(canBindWithCmp(bytes, exactTemplateBindings(tile, heating, bytes) + label), config)
    }
    val offline = HaSnapshot(mapOf(state("climate.downstairs", "unavailable")))
    for ((config, _) in tiles) {
      val tile = card(config)
      val key = assertNotNull(exactDesignKey(tile, offline, "classic", dark = false), config)
      val bytes = CardDesignTemplates.capture(host, key).bytes
      val label = stateContentBindings(tile, offline)
      assertEquals(RcNamedValue.Text("Unavailable"), label.values.single())
      assertTrue(canBindWithCmp(bytes, exactTemplateBindings(tile, offline, bytes) + label), config)
    }
  }

  @Test
  fun onlyATilesStateContentReplacesItsState() {
    val plain = card("""{"type":"tile","entity":"event.front_door"}""")
    assertEquals(emptyMap(), stateContentBindings(plain, doorbell))
    val entity =
      card("""{"type":"entity","entity":"event.front_door","state_content":"event_type"}""")
    assertEquals(emptyMap(), stateContentBindings(entity, doorbell))
  }

  @Test
  fun aTileWhoseConfigThisHostCannotPlayStillHasNoExactKey() {
    // A cover's design writes its position after the state, so it can't take a composed line.
    val cover =
      card("""{"type":"tile","entity":"cover.garage","state_content":["state","last_changed"]}""")
    val garage = HaSnapshot(mapOf(state("cover.garage", "open")))
    assertNull(exactDesignKey(cover, garage, "classic", dark = false))
    assertEquals(emptyMap(), stateContentBindings(cover, garage))
    val vertical = card("""{"type":"tile","entity":"event.front_door","vertical":true}""")
    assertNull(exactDesignKey(vertical, doorbell, "classic", dark = false))
  }
}
