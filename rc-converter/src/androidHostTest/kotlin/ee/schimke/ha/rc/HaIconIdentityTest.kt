package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The icon exception of `docs/architecture/card-information-hierarchy.md`: which icons may stand in
 * for the name on a 1×1 launcher widget.
 */
val HaIconIdentityTest by testSuite {
  testSuite("the guidelines evocative domains may drop the name") {
    for (domain in
      listOf(
        "lock",
        "climate",
        "alarm_control_panel",
        "vacuum",
        "media_player",
        "camera",
        "water_heater",
      )) {
      test(domain) {
        assertTrue(HaIconIdentity.isEvocative(domain, null, null), domain)
        assertFalse(HaIconIdentity.chipKeepsName(card("$domain.x"), entity("$domain.x")), domain)
      }
    }
  }

  testSuite("the guidelines generic domains keep the name") {
    for (domain in
      listOf(
        "light",
        "switch",
        "input_boolean",
        "fan",
        "sensor",
        "binary_sensor",
        "script",
        "scene",
        "button",
      )) {
      test(domain) {
        assertFalse(HaIconIdentity.isEvocative(domain, null, null), domain)
        assertTrue(HaIconIdentity.chipKeepsName(card("$domain.x"), entity("$domain.x")), domain)
      }
    }
  }

  testSuite("a cover is evocative only as a garage gate or door") {
    for (deviceClass in listOf("garage", "gate", "door")) {
      test(deviceClass) {
        assertTrue(HaIconIdentity.isEvocative(card("cover.x"), entity("cover.x", deviceClass)))
      }
    }
    for (deviceClass in listOf(null, "blind", "shade", "window", "curtain")) {
      test("not $deviceClass") {
        assertFalse(HaIconIdentity.isEvocative(card("cover.x"), entity("cover.x", deviceClass)))
      }
    }
  }

  test("the device class only matters for a cover") {
    // A garage-door binary sensor is still a generic sensor icon.
    assertFalse(HaIconIdentity.isEvocative("binary_sensor", "garage_door", null))
    assertFalse(HaIconIdentity.isEvocative("sensor", "door", null))
  }

  test("a configured icon is evocative whatever the domain") {
    assertTrue(HaIconIdentity.isEvocative(card("light.kitchen", "mdi:ceiling-light"), null))
    assertTrue(HaIconIdentity.isEvocative(card("sensor.t", "mdi:sofa"), entity("sensor.t")))
    assertFalse(HaIconIdentity.chipKeepsName(card(null, "mdi:rocket"), null))
  }

  test("a blank or null icon is not configured") {
    assertFalse(HaIconIdentity.isEvocative(card("light.kitchen", ""), null))
    assertFalse(HaIconIdentity.isEvocative(card("light.kitchen", "  "), null))
    val nullIcon =
      CardConfig(
        "button",
        JsonObject(
          mapOf(
            "entity" to kotlinx.serialization.json.JsonPrimitive("light.k"),
            "icon" to JsonNull,
          ),
        ),
      )
    assertFalse(HaIconIdentity.isEvocative(nullIcon, null))
  }

  test("an unknown or missing entity keeps the name") {
    assertTrue(HaIconIdentity.chipKeepsName(card(null), null))
    assertTrue(HaIconIdentity.chipKeepsName(card("weather.home"), null))
    assertTrue(HaIconIdentity.chipKeepsName(card("not-an-entity-id"), null))
  }

  test("the domain comes from the entity when the card has none") {
    assertFalse(HaIconIdentity.chipKeepsName(card(null), entity("lock.front_door")))
  }
}

private fun card(entity: String?, icon: String? = null) =
  CardConfig(
    type = "button",
    raw =
      buildJsonObject {
        put("type", "button")
        entity?.let { put("entity", it) }
        icon?.let { put("icon", it) }
      },
  )

private fun entity(id: String, deviceClass: String? = null) =
  EntityState(
    id,
    "on",
    buildJsonObject { deviceClass?.let { put("device_class", it) } },
  )
