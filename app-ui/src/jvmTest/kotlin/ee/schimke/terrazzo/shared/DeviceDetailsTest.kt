@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.HaConfig
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.room.HaArea
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

val DeviceDetailsTest by testSuite {
  test("a lock's details offer the command it isn't in") {
    runComposeUiTest {
      val called = mutableListOf<String>()
      show("lock.front") { domain, service -> called += "$domain.$service" }
      onNodeWithText("Front door").assertExists()
      onNodeWithText("Hall").assertExists()
      onNodeWithText("Lock").assertIsNotEnabled()
      onNodeWithText("Unlock").performClick()
      runOnIdle { assertEquals(listOf("lock.unlock"), called) }
    }
  }

  test("a light's details switch it, and keep its attributes folded away") {
    runComposeUiTest {
      val called = mutableListOf<String>()
      show("light.hall") { domain, service -> called += "$domain.$service" }
      onNodeWithText("Brightness").assertExists()
      onNodeWithText("light.hall").assertDoesNotExist()
      onNodeWithContentDescription("Hall light").performClick()
      runOnIdle { assertEquals(listOf("light.turn_off"), called) }
      onNodeWithText("Show attributes").performClick()
      onNodeWithText("light.hall").assertExists()
    }
  }

  test("a player's details list its sources and sound modes") {
    runComposeUiTest {
      val called = mutableListOf<String>()
      show("media_player.den") { domain, service -> called += "$domain.$service" }
      onNodeWithText("Sound mode").assertExists()
      onNodeWithText("Radio").performClick()
      onNodeWithText("PlayStation 5").performClick()
      runOnIdle { assertEquals(listOf("media_player.select_source"), called) }
    }
  }

  test("search finds by name or room, a name it starts first") {
    assertEquals(
      listOf("light.hall", "lock.front"),
      findDevices(home, "hall").map { it.entityId },
    )
    assertEquals(listOf("lock.front"), findDevices(home, "  door HALL ").map { it.entityId })
    assertEquals(emptyList(), findDevices(home, " "))
    assertEquals(emptyList(), findDevices(home, "garage"))
  }

  test("recent changes skip updates that changed no state") {
    fun at(hours: Int, state: String) = HistoryPoint(start + hours.hours, state)
    val points = listOf(at(0, "locked"), at(1, "locked"), at(2, "unlocked"), at(3, "locked"))
    assertEquals(
      listOf("locked" to 3, "unlocked" to 2, "locked" to 0),
      recentChanges(points).map { it.state to (it.ts - start).inWholeHours.toInt() },
    )
  }

  test("recent changes end at the live state, before history is fetched again") {
    val fetched =
      DashboardData(history = mapOf("lock.front" to listOf(HistoryPoint(start, "locked"))))
    val lock = home.states.getValue("lock.front")
    val unlocked = lock.copy(state = "unlocked", lastUpdated = start + 1.hours)
    val live = withDashboardData(home.copy(states = mapOf("lock.front" to unlocked)), fetched)
    assertEquals(
      listOf("unlocked", "locked"),
      recentChanges(live.history.getValue("lock.front")).map { it.state },
    )
  }

  mapOf(
      20.seconds to "just now",
      5.minutes to "5 min ago",
      3.hours to "3 h ago",
      30.hours to "yesterday",
      72.hours to "3 days ago",
      (-5).minutes to "just now",
    )
    .forEach { (past, text) ->
      test("$past ago reads '$text'") { assertEquals(text, sinceText(start, start + past)) }
    }
}

private fun ComposeUiTest.show(entityId: String, onService: (String, String) -> Unit) {
  val client = HaClient(HaConfig("https://home.example", ""))
  setContent {
    MaterialTheme {
      DeviceDetailsDialog(
        entityId,
        home,
        client,
        "home-assistant",
        dark = false,
        onService = { domain, service, _ -> onService(domain, service) },
        onAction = {},
        onOpenInHomeAssistant = {},
        onDismiss = {},
      )
    }
  }
}

private val start = Instant.parse("2026-01-01T00:00:00Z")

private val home =
  HaSnapshot(
    states =
      listOf(
          EntityState(
            "lock.front",
            "locked",
            buildJsonObject { put("friendly_name", "Front door") },
          ),
          EntityState(
            "light.hall",
            "on",
            buildJsonObject {
              put("friendly_name", "Hall light")
              put("brightness", 128)
            },
          ),
          EntityState(
            "media_player.den",
            "playing",
            buildJsonObject {
              put("friendly_name", "Den speaker")
              put("supported_features", 2048 or 65536)
              put("source", "Radio")
              putJsonArray("source_list") {
                add("Radio")
                add("PlayStation 5")
              }
              put("sound_mode", "music")
              putJsonArray("sound_mode_list") {
                add("music")
                add("night_mode")
              }
            },
          ),
        )
        .associateBy { it.entityId },
    devices = mapOf("lock.front" to DeviceInfo(areaId = "hall")),
    areas = mapOf("hall" to HaArea("hall", "Hall")),
  )
