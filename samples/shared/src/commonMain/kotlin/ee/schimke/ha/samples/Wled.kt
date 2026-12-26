package ee.schimke.ha.samples

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import ee.schimke.ha.embed.EntityRule
import ee.schimke.ha.embed.Home
import ee.schimke.ha.embed.HomeCallException
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.PreviewHome
import ee.schimke.ha.rc.components.HaAction
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put

/**
 * Every WLED light strip in the home. The scope is one integration, so nothing else in the home is
 * ever seen, and the app's own "All off" works beside the cards through [Home.call].
 */
val Wled: Sample =
  Sample(
    app = sampleApp("wled", "WLED", "mdi:led-strip", HomeScope(EntityRule(integration = "wled"))),
    accent = Color(0xFF7A5CFF),
    introduction = "Your WLED lights, found by your Home Assistant.",
    preview = ::madeUpStrips,
    header = { AllStrips(it) },
  )

@Composable
private fun AllStrips(home: Home) {
  val state by home.state.collectAsState()
  val scope = rememberCoroutineScope()
  val lights = state.snapshot.states.values.filter { it.entityId.startsWith("light.") }
  if (lights.isEmpty()) return
  val on = lights.filter { it.state == "on" }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(
      if (on.isEmpty()) "Everything is off" else "${on.size} of ${lights.size} on",
      Modifier.weight(1f),
      style = MaterialTheme.typography.titleMedium,
    )
    FilledTonalButton(
      enabled = on.isNotEmpty(),
      onClick = {
        // All at once, so a strip that doesn't answer holds up none of the others.
        on.forEach {
          scope.launch {
            try {
              home.call(HaAction.CallService("light", "turn_off", it.entityId))
            } catch (_: HomeCallException) {
              // One that doesn't answer is still shown on.
            }
          }
        }
      },
    ) {
      Text("All off")
    }
  }
}

private fun madeUpStrips(): PreviewHome =
  madeUpHome(Wled.app.scope, "wled") {
    fun strip(
      id: String,
      name: String,
      on: Boolean,
      brightness: Int,
      preset: String,
      look: String,
    ) =
      device(name, "ESP32") {
        entity("light.$id", if (on) "on" else "off", key = "main") {
          if (on) put("brightness", brightness)
          put("effect", look)
          put("supported_color_modes", buildJsonArray { add("rgb") })
          put("color_mode", "rgb")
          put("supported_features", 36)
        }
        entity("select.${id}_preset", preset, "Preset", "preset") {
          put(
            "options",
            buildJsonArray { listOf("Movie night", "Party", "Reading").forEach { add(it) } },
          )
        }
        entity("select.${id}_palette", "Sunset", "Color palette", "segment_color_palette") {
          put("options", buildJsonArray { listOf("Sunset", "Ocean", "Forest").forEach { add(it) } })
        }
        entity("number.${id}_speed", "128", "Speed", "segment_speed") {
          put("min", 0)
          put("max", 255)
          put("step", 1)
        }
        entity("number.${id}_intensity", "90", "Intensity", "segment_intensity") {
          put("min", 0)
          put("max", 255)
          put("step", 1)
        }
        entity("switch.${id}_nightlight", "off", "Nightlight", "nightlight")
      }
    strip("bookshelf", "Bookshelf", true, 178, "Reading", "Candle Multi")
    strip("tv_wall", "TV wall", true, 90, "Movie night", "Solid")
    strip("balcony", "Balcony", false, 0, "Party", "Rainbow")
  }
