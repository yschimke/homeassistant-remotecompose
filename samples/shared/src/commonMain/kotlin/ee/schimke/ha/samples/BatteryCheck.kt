package ee.schimke.ha.samples

import androidx.compose.ui.graphics.Color
import ee.schimke.ha.embed.EntityRule
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.PreviewHome
import kotlinx.serialization.json.put

/**
 * Which batteries to buy. It crosses every integration in the home by the class of its sensors, and
 * is read-only: there is nothing in it that could change the home.
 */
val BatteryCheck: Sample =
  Sample(
    app =
      sampleApp(
        "battery-check",
        "Battery Check",
        "mdi:battery-30",
        HomeScope(listOf(EntityRule(deviceClass = "battery")), readOnly = true),
      ),
    accent = Color(0xFF3E9B4F),
    introduction = "Every battery in your home, emptiest first.",
    preview = ::madeUpBatteries,
  )

private fun madeUpBatteries(): PreviewHome =
  madeUpHome(BatteryCheck.app.scope, "zha") {
    fun battery(id: String, name: String, level: String) =
      device(name) {
        entity("sensor.${id}_battery", level, "Battery") {
          put("device_class", "battery")
          put("unit_of_measurement", "%")
        }
      }
    battery("hall_motion", "Hall motion sensor", "6")
    battery("bathroom_window", "Bathroom window", "18")
    battery("back_door", "Back door", "47")
    battery("bedroom_remote", "Bedroom remote", "83")
    battery("office_climate", "Office thermometer", "100")
    battery("shed", "Shed sensor", "unavailable")
  }
