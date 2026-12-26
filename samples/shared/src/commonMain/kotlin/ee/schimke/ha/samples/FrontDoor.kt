package ee.schimke.ha.samples

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import ee.schimke.ha.embed.EntityRule
import ee.schimke.ha.embed.Home
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.PreviewHome
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.put

/**
 * Who is at the door, and letting them in. The scope is by kind of thing, whoever made it, and says
 * yes to locks, which no app gets otherwise; each one asks before it moves.
 */
val FrontDoor: Sample =
  Sample(
    app =
      sampleApp(
        "front-door",
        "Front Door",
        "mdi:door",
        HomeScope(
          listOf(
            EntityRule(domain = "camera"),
            EntityRule(domain = "lock"),
            EntityRule(domain = "binary_sensor", deviceClass = "door"),
            EntityRule(domain = "binary_sensor", deviceClass = "occupancy"),
          ),
          allowHighRisk = true,
        ),
      ),
    accent = Color(0xFF1C8A7D),
    introduction = "See who is at the door, and open it, through your Home Assistant.",
    preview = ::madeUpDoor,
    header = { DoorSummary(it) },
  )

/** The app's own reading of the same live states its cards show. */
@Composable
private fun DoorSummary(home: Home) {
  val state by home.state.collectAsState()
  val locks = state.snapshot.states.values.filter { it.entityId.startsWith("lock.") }
  if (locks.isEmpty()) return
  val open = locks.filter { it.state != "locked" }
  Column {
    Text(
      when {
        open.isEmpty() -> "Locked up"
        locks.size == 1 -> "Unlocked"
        else -> "${open.size} of ${locks.size} unlocked"
      },
      color =
        if (open.isEmpty()) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.error,
      style = MaterialTheme.typography.headlineSmall,
    )
  }
}

private fun madeUpDoor(): PreviewHome =
  madeUpHome(FrontDoor.app.scope, "reolink") {
    device("Porch") {
      entity("camera.porch", "idle") { put("entity_picture", "porch.jpg") }
      entity("binary_sensor.porch_person", "off", "Person", ago = 12.minutes) {
        put("device_class", "occupancy")
      }
    }
    device("Front door") {
      entity("lock.front_door", "locked", ago = 95.minutes)
      entity("binary_sensor.front_door", "off", ago = 95.minutes) { put("device_class", "door") }
    }
  }
