package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaEntityAction
import ee.schimke.ha.rc.components.encodeHaEntityAction
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

val HaActionParserTest by testSuite {
  test("null config is none") { assertEquals(HaAction.None, parseHaAction(null, "light.kitchen")) }

  test("missing action key is none") {
    assertEquals(HaAction.None, parseHaAction(buildJsonObject { put("entity", "light.x") }, null))
  }

  test("toggle falls back to default entity") {
    val cfg = buildJsonObject { put("action", "toggle") }
    assertEquals(HaAction.Toggle("light.kitchen"), parseHaAction(cfg, "light.kitchen"))
  }

  test("toggle without any entity is none") {
    assertEquals(HaAction.None, parseHaAction(buildJsonObject { put("action", "toggle") }, null))
  }

  test("explicit entity wins over default") {
    val cfg = buildJsonObject {
      put("action", "more-info")
      put("entity", "sensor.explicit")
    }
    assertEquals(HaAction.MoreInfo("sensor.explicit"), parseHaAction(cfg, "sensor.default"))
  }

  test("a confirmation rides on the action") {
    fun tap(confirmation: kotlinx.serialization.json.JsonElement) = buildJsonObject {
      put("action", "toggle")
      put("confirmation", confirmation)
    }
    val asked = HaAction.Toggle("cover.garage", ActionConfirmation("Open it?"))
    val parsed = parseHaAction(tap(buildJsonObject { put("text", "Open it?") }), "cover.garage")
    assertEquals(asked, parsed)
    // It survives the document: the host decodes the tap's payload.
    assertEquals(asked, decodeHaAction(encodeHaAction(parsed)))

    val plain = parseHaAction(tap(JsonPrimitive(true)), "cover.garage")
    assertEquals("Run this action?", plain.confirmation?.question)
    assertEquals(
      HaAction.Toggle("cover.garage"),
      parseHaAction(tap(JsonPrimitive(false)), "cover.garage"),
    )
  }

  test("a designs own controls ask the cards confirmation") {
    val card =
      CardConfig(
        "tile",
        buildJsonObject {
          put("type", "tile")
          put("entity", "cover.garage")
          putJsonObject("tap_action") {
            put("action", "more-info")
            put("confirmation", true)
          }
        },
      )
    val action =
      CardDesignTemplates.playback(card, ByteArray(0))
        .resolveEntityAction(encodeHaEntityAction(HaEntityAction("cover.s0", "open_cover")))
    assertEquals(
      HaAction.CallService(
        "cover",
        "open_cover",
        "cover.garage",
        confirmation = ActionConfirmation(),
      ),
      action,
    )
  }

  test("navigate requires path") {
    val ok = buildJsonObject {
      put("action", "navigate")
      put("navigation_path", "/lovelace/0")
    }
    assertEquals(HaAction.Navigate("/lovelace/0"), parseHaAction(ok, null))
    assertEquals(HaAction.None, parseHaAction(buildJsonObject { put("action", "navigate") }, null))
  }

  test("url requires path") {
    val ok = buildJsonObject {
      put("action", "url")
      put("url_path", "https://example.test")
    }
    assertEquals(HaAction.Url("https://example.test"), parseHaAction(ok, null))
    assertEquals(HaAction.None, parseHaAction(buildJsonObject { put("action", "url") }, null))
  }

  test("call service reads target entity and data") {
    val cfg = buildJsonObject {
      put("action", "call-service")
      put("service", "light.turn_on")
      putJsonObject("target") { put("entity_id", "light.den") }
      putJsonObject("data") { put("brightness", 128) }
    }
    val action = parseHaAction(cfg, "light.ignored") as HaAction.CallService
    assertEquals("light", action.domain)
    assertEquals("turn_on", action.service)
    assertEquals("light.den", action.entityId)
    assertEquals(JsonPrimitive(128), action.serviceData["brightness"])
  }

  test("perform action alias uses service data fallbacks") {
    // `perform-action` is HA's newer name for `call-service`; entity and
    // data fall back to the legacy `service_data` block when `target`/`data`
    // are absent.
    val cfg = buildJsonObject {
      put("action", "perform-action")
      put("perform_action", "switch.toggle")
      putJsonObject("service_data") { put("entity_id", "switch.fan") }
    }
    val action = parseHaAction(cfg, null) as HaAction.CallService
    assertEquals("switch", action.domain)
    assertEquals("toggle", action.service)
    assertEquals("switch.fan", action.entityId)
  }

  test("call service with a single entity list targets that entity") {
    val cfg = buildJsonObject {
      put("action", "perform-action")
      put("perform_action", "light.turn_on")
      putJsonObject("target") { putJsonArray("entity_id") { add("light.den") } }
    }
    val action = parseHaAction(cfg, "light.ignored") as HaAction.CallService
    assertEquals("light.den", action.entityId)
  }

  test("call service with several entities carries them in service data") {
    // A list used to throw from .jsonPrimitive and drop the whole card.
    val cfg = buildJsonObject {
      put("action", "perform-action")
      put("perform_action", "light.turn_off")
      putJsonObject("target") {
        putJsonArray("entity_id") {
          add("light.den")
          add("light.hall")
        }
      }
      putJsonObject("data") { put("transition", 2) }
    }
    val action = parseHaAction(cfg, "light.ignored") as HaAction.CallService
    assertNull(action.entityId)
    assertEquals(
      buildJsonArray {
        add("light.den")
        add("light.hall")
      },
      action.serviceData["entity_id"],
    )
    assertEquals(JsonPrimitive(2), action.serviceData["transition"])
  }

  test("call service with an area target does not fall back to the card entity") {
    val cfg = buildJsonObject {
      put("action", "perform-action")
      put("perform_action", "light.turn_on")
      putJsonObject("target") { put("area_id", "kitchen") }
    }
    val action = parseHaAction(cfg, "light.card_entity") as HaAction.CallService
    assertNull(action.entityId)
    assertEquals(JsonPrimitive("kitchen"), action.serviceData["area_id"])
  }

  test("call service with legacy service data entity list keeps it") {
    val cfg = buildJsonObject {
      put("action", "call-service")
      put("service", "switch.turn_on")
      putJsonObject("service_data") {
        putJsonArray("entity_id") {
          add("switch.a")
          add("switch.b")
        }
      }
    }
    val action = parseHaAction(cfg, "switch.card") as HaAction.CallService
    assertNull(action.entityId)
    assertEquals(2, (action.serviceData["entity_id"] as JsonArray).size)
  }

  test("call service without domain qualified service is none") {
    val cfg = buildJsonObject {
      put("action", "call-service")
      put("service", "toggle") // missing "<domain>." prefix
    }
    assertEquals(HaAction.None, parseHaAction(cfg, "light.x"))
  }

  test("explicit none and unknown actions are none") {
    assertEquals(HaAction.None, parseHaAction(buildJsonObject { put("action", "none") }, "light.x"))
    assertEquals(
      HaAction.None,
      parseHaAction(buildJsonObject { put("action", "fire-dom-event") }, "light.x"),
    )
  }

  test("default tap action toggles ha toggle domains") {
    // home-assistant/frontend src/common/const.ts DOMAINS_TOGGLE.
    listOf(
        "fan.a",
        "input_boolean.a",
        "light.a",
        "switch.a",
        "group.a",
        "automation.a",
        "humidifier.a",
        "valve.a",
      )
      .forEach { id -> assertEquals(HaAction.Toggle(id), defaultTapActionFor(id)) }
  }

  test("default tap action never actuates covers locks or media players") {
    // A tap on a garage door or a lock opens more-info in HA; it must not open or unlock it.
    listOf("cover.garage_door", "lock.front_door", "media_player.tv", "climate.hall").forEach { id
      ->
      assertEquals(HaAction.MoreInfo(id), defaultTapActionFor(id))
    }
  }

  test("default tap action shows more info for other domains") {
    assertEquals(HaAction.MoreInfo("sensor.temp"), defaultTapActionFor("sensor.temp"))
    assertEquals(HaAction.None, defaultTapActionFor(null))
  }

  testSuite("toggle cards toggle only ha toggle domains") {
    for (type in listOf("button", "tile", "picture-glance", "entity", "glance", "gauge")) {
      test(type) {
        assertEquals(
          HaAction.Toggle("light.kitchen"),
          defaultTapActionFor(CardConfig(type), "light.kitchen"),
        )
        assertEquals(
          HaAction.MoreInfo("cover.garage_door"),
          defaultTapActionFor(CardConfig(type), "cover.garage_door"),
        )
      }
    }
  }

  test("picture glance force dialog opens more info") {
    val card =
      CardConfig(
        "picture-glance",
        buildJsonObject {
          put("type", "picture-glance")
          put("force_dialog", true)
        },
      )
    assertEquals(HaAction.MoreInfo("light.kitchen"), defaultTapActionFor(card, "light.kitchen"))
  }
}
