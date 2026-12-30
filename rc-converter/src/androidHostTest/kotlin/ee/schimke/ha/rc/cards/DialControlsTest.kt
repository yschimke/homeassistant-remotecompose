package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardConverter
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `controls: beside`, which puts a dial's steppers beside it for a low screen, is a design of its
 * own.
 */
val DialControlsTest by testSuite {
  for ((type, converter, shape) in
    listOf(
      Triple("thermostat", ThermostatCardConverter(), "has_target=1"),
      Triple("humidifier", HumidifierCardConverter(), "has_target=1"),
      Triple("light", LightCardConverter(), "on=1"),
    )) {
    val entity = entityOf(type)
    val snapshot = HaSnapshot(states = mapOf(entity.entityId to entity))

    test("a $type without it keeps the design it had") {
      assertEquals(shape, propertiesOf(converter, card(type, entity.entityId), snapshot).shape)
    }

    test("a $type with it has a design whose template has it too") {
      val properties = propertiesOf(converter, card(type, entity.entityId, "beside"), snapshot)
      assertEquals(DesignProperties.parse("beside=1;$shape"), properties)
      val template = assertNotNull(converter.designTemplate(properties))
      assertEquals(properties, converter.designProperties(template.card, template.snapshot))
    }
  }
}

private fun propertiesOf(converter: CardConverter, card: CardConfig, snapshot: HaSnapshot) =
  assertNotNull(converter.designProperties(card, snapshot))

private fun card(type: String, entity: String, controls: String? = null) =
  CardConfig(
    type = type,
    raw =
      buildJsonObject {
        put("type", type)
        put("entity", entity)
        controls?.let { put("controls", it) }
      },
  )

private fun entityOf(type: String): EntityState {
  val (id, state, attributes) =
    when (type) {
      "thermostat" ->
        Triple("climate.hall", "heat", mapOf("temperature" to 20, "current_temperature" to 19))
      "humidifier" ->
        Triple("humidifier.hall", "on", mapOf("humidity" to 50, "current_humidity" to 40))
      else -> Triple("light.hall", "on", mapOf("brightness" to 128))
    }
  return EntityState(
    id,
    state,
    JsonObject(attributes.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }),
  )
}
