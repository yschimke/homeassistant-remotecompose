package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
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
val ExactDesignKeyTest by testSuite {
  testFixture {
    object {
      val host = CommonCaptureHost(LibraryCaptureProfile.OPERATIONS)
    }
  } asContextForEach
    {
      for ((card, snapshot) in cases) {
        test("the key is the phone apps and carries no values: ${card.type}") {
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

      test("a card style is part of the key") {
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

      for ((card, snapshot) in cases) {
        test("the servers design for the key binds from the host: ${card.type}") {
          val key = assertNotNull(exactDesignKey(card, snapshot, "classic", dark = false))
          val bytes = CardDesignTemplates.capture(host, key).bytes
          assertTrue(canPlayWithCmp(bytes), "${card.type} plays in the web player")
          assertTrue(
            canBindWithCmp(bytes, exactTemplateBindings(card, snapshot, bytes)),
            "${card.type}'s design binds every value it declares",
          )
        }
      }

      test("a tile with state content keeps its own icon") {
        val key = assertNotNull(exactDesignKey(doorbellTile, doorbell, "classic", dark = false))
        val plain = card("""{"type":"tile","entity":"event.front_door","icon":"mdi:cctv"}""")
        assertEquals(exactDesignKey(plain, doorbell, "classic", dark = false), key)
        assertTrue("state_icon=cctv" in key.shape, key.shape)
        for (value in listOf("front_door", "Front door", "Person", "event_type")) {
          assertFalse(value in key.toString(), "the key must not carry \"$value\": $key")
        }
      }

      test("a tiles state content is pushed under the state its design draws") {
        val label = stateContentBindings(doorbellTile, doorbell)
        assertEquals(mapOf("event.s0.state" to RcNamedValue.Text("41 min ago · Person")), label)

        val key = assertNotNull(exactDesignKey(doorbellTile, doorbell, "classic", dark = false))
        val bytes = CardDesignTemplates.capture(host, key).bytes
        val bindings = exactTemplateBindings(doorbellTile, doorbell, bytes)
        assertTrue(label.keys.single() in bindings, "the design's own state line is replaced")
        assertTrue(canBindWithCmp(bytes, bindings + label))
      }

      test("only a tiles state content replaces its state") {
        val plain = card("""{"type":"tile","entity":"event.front_door"}""")
        assertEquals(emptyMap(), stateContentBindings(plain, doorbell))
        val entity =
          card("""{"type":"entity","entity":"event.front_door","state_content":"event_type"}""")
        assertEquals(emptyMap(), stateContentBindings(entity, doorbell))
      }

      test("a tile whose config this host cannot play still has no exact key") {
        // A cover's design writes its position after the state, so it can't take a composed line.
        val cover =
          card(
            """{"type":"tile","entity":"cover.garage","state_content":["state","last_changed"]}""",
          )
        val garage = HaSnapshot(mapOf(state("cover.garage", "open")))
        assertNull(exactDesignKey(cover, garage, "classic", dark = false))
        assertEquals(emptyMap(), stateContentBindings(cover, garage))
        val vertical = card("""{"type":"tile","entity":"event.front_door","vertical":true}""")
        assertNull(exactDesignKey(vertical, doorbell, "classic", dark = false))
      }
    }
}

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

// A getter, because its age is asserted: a stored value ages while other tests run.
private val doorbell
  get() =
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
