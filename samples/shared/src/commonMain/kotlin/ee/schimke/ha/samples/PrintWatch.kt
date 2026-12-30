package ee.schimke.ha.samples

import androidx.compose.ui.graphics.Color
import ee.schimke.ha.embed.EntityRule
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.PreviewHome
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

/**
 * A Bambu Lab printer, from across the house. All of it is the template's: the picture of the
 * print, the status, the pause and stop buttons, and the filament for each AMS.
 */
val PrintWatch: Sample =
  Sample(
    app =
      sampleApp(
        "print-watch",
        "Print Watch",
        "mdi:printer-3d-nozzle",
        HomeScope(EntityRule(integration = "bambu_lab")),
      ),
    accent = Color(0xFFFF7A28),
    introduction = "See how your print is going, wherever you are in the house.",
    preview = ::madeUpPrinter,
  )

private fun madeUpPrinter(): PreviewHome =
  madeUpHome(PrintWatch.app.scope, "bambu_lab") {
    fun unit(value: String): JsonObjectBuilder.() -> Unit = { put("unit_of_measurement", value) }
    device("P1S", "P1S") {
      entity(
        "sensor.p1s_print_progress",
        "64",
        "Print progress",
        "print_progress",
        attributes = unit("%"),
      )
      entity("sensor.p1s_print_status", "running", "Print status", "print_status")
      entity("sensor.p1s_current_stage", "printing", "Current stage", "stage")
      entity("sensor.p1s_current_layer", "112", "Current layer", "current_layer")
      entity("sensor.p1s_total_layer_count", "174", "Total layer count", "total_layers")
      entity(
        "sensor.p1s_remaining_time",
        "0.7",
        "Remaining time",
        "remaining_time",
        attributes = unit("h"),
      )
      entity(
        "sensor.p1s_nozzle_temperature",
        "220",
        "Nozzle temperature",
        "nozzle_temp",
        attributes = unit("°C"),
      )
      entity(
        "sensor.p1s_nozzle_target_temperature",
        "220",
        "Nozzle target",
        "target_nozzle_temp",
        attributes = unit("°C"),
      )
      entity(
        "sensor.p1s_bed_temperature",
        "55",
        "Bed temperature",
        "bed_temp",
        attributes = unit("°C"),
      )
      entity(
        "sensor.p1s_bed_target_temperature",
        "55",
        "Bed target",
        "target_bed_temp",
        attributes = unit("°C"),
      )
      entity("sensor.p1s_task_name", "Little boat", "Task name", "subtask_name")
      entity("binary_sensor.p1s_online", "on", "Online", "online")
      entity("button.p1s_pause_printing", "unknown", "Pause printing", "pause")
      entity("button.p1s_resume_printing", "unknown", "Resume printing", "resume")
      entity("button.p1s_stop_printing", "unknown", "Stop printing", "stop")
      entity("image.p1s_cover_image", "2026-12-26T10:00:00+00:00", "Cover image", "cover_image") {
        put("entity_picture", "boat.jpg")
      }
      entity("camera.p1s_camera", "idle", "Camera", "camera") {
        put("entity_picture", "printer.jpg")
      }
    }
    device("P1S AMS 1", "AMS") {
      listOf(
          Triple("PLA Basic", "#FF7A28FF", 72),
          Triple("PLA Matte", "#F4F1E8FF", 35),
          Triple("PETG HF", "#1F6FEBFF", 90),
          Triple("PLA Silk", "#2F2F33FF", 12),
        )
        .forEachIndexed { index, (type, color, remain) ->
          val tray = index + 1
          entity("sensor.p1s_ams_1_tray_$tray", "Bambu $type", "Tray $tray", "tray_$tray") {
            put("type", type.substringBefore(' '))
            put("name", "Bambu $type")
            put("color", color)
            put("remain", remain)
            put("remain_enabled", true)
            put("active", index == 0)
            put("empty", false)
          }
        }
    }
  }
