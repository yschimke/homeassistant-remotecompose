package ee.schimke.ha.embed

import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.room.HaArea
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A home with two LED strips, a printer's sensors, a lock and an unrelated lamp. */
internal val testHome =
  HaSnapshot(
    states =
      listOf(
          entity("light.kitchen", "on", "Kitchen strip"),
          entity("sensor.kitchen_wifi", "71", "Kitchen strip Wi-Fi", "signal_strength"),
          entity("select.kitchen_preset", "Movie", "Kitchen strip Preset"),
          entity("light.porch", "off", "Porch strip"),
          entity("light.lamp", "on", "Lamp"),
          entity("lock.front", "locked", "Front door"),
          entity("sensor.remote_battery", "9", "Remote battery", "battery"),
          entity("sensor.phone_battery", "80", "Phone battery", "battery"),
          entity("sensor.broken_battery", "unavailable", "Broken battery", "battery"),
          entity("sun.sun", "above_horizon", "Sun"),
        )
        .associateBy { it.entityId },
    devices =
      mapOf(
        "light.kitchen" to DeviceInfo("wled", "WLED", "ESP32", deviceId = "d1", areaId = "kitchen"),
        "sensor.kitchen_wifi" to
          DeviceInfo(
            "wled",
            "WLED",
            "ESP32",
            "wifi",
            deviceId = "d1",
            entityCategory = "diagnostic",
          ),
        "select.kitchen_preset" to
          DeviceInfo("wled", "WLED", "ESP32", "preset", deviceId = "d1", entityCategory = "config"),
        "light.porch" to DeviceInfo("wled", "WLED", "ESP8266", deviceId = "d2"),
        "light.lamp" to DeviceInfo("hue", "Signify", "LCT015", deviceId = "d3"),
      ),
    areas = mapOf("kitchen" to HaArea("kitchen", "Kitchen")),
  )

internal val deviceNames = mapOf("d1" to "Kitchen strip", "d2" to "Porch strip")

internal fun entity(id: String, state: String, name: String, deviceClass: String? = null) =
  EntityState(
    id,
    state,
    buildJsonObject {
      put("friendly_name", name)
      if (deviceClass != null) put("device_class", deviceClass)
    },
  )

internal fun json(text: String) = Json.parseToJsonElement(text).jsonObject

internal fun template(groups: String) =
  AppTemplate.parse("""{"id":"test","title":"Test","groups":[$groups]}""", "test")

internal fun String.asJson() = JsonPrimitive(this)

/** Answers on the caller's thread, so the test's skipped time never runs out before the answer. */
fun mockHome(answer: MockRequestHandler): MockEngine =
  MockEngine(
    MockEngineConfig().apply {
      dispatcher = Dispatchers.Unconfined
      addHandler(answer)
    },
  )
