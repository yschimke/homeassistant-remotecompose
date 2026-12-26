@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.encodeHaAction
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The web and desktop thermostat, humidifier and media-control cards' controls: each one sends its
 * own entity's service call as an [HaAction] payload through the host's dispatch (`onAction`), with
 * data computed from the live state. A test-only fake: nothing here reaches a Home Assistant.
 */
val CardControlsTest by testSuite {
  test("thermostat steps its target and sets its mode") {
    runComposeUiTest {
      val calls = mutableListOf<String>()
      setContent {
        MaterialTheme {
          NativeCard(thermostat, climateSnapshot, onAction = { calls += call(it) }, toggle = {})
        }
      }
      onNodeWithText("Target 21 °C").assertExists()
      onNodeWithContentDescription("Raise target temperature").performClick()
      onNodeWithContentDescription("Lower target temperature").performClick()
      // The current mode is shown, not sent again.
      onNodeWithContentDescription("HVAC mode Heat").assertIsNotEnabled()
      onNodeWithContentDescription("HVAC mode Cool").performClick()
      onNodeWithContentDescription("HVAC mode Off").performClick()
      runOnIdle {
        assertEquals(
          listOf(
            "climate.set_temperature climate.hall {\"temperature\":21.5}",
            "climate.set_temperature climate.hall {\"temperature\":20.5}",
            "climate.set_hvac_mode climate.hall {\"hvac_mode\":\"cool\"}",
            "climate.set_hvac_mode climate.hall {\"hvac_mode\":\"off\"}",
          ),
          calls,
        )
      }
    }
  }

  test("thermostat stops at its limit") {
    runComposeUiTest {
      val atMax =
        climateSnapshot.withCardControls("climate.hall") {
          it + ("temperature" to JsonPrimitive(30))
        }
      setContent { MaterialTheme { NativeCard(thermostat, atMax, onAction = {}, toggle = {}) } }
      onNodeWithContentDescription("Raise target temperature").assertIsNotEnabled()
      onNodeWithContentDescription("Lower target temperature").assertIsEnabled()
    }
  }

  test("humidifier steps its target humidity") {
    runComposeUiTest {
      val calls = mutableListOf<String>()
      setContent {
        MaterialTheme {
          NativeCard(humidifier, humidifierSnapshot, onAction = { calls += call(it) }, toggle = {})
        }
      }
      onNodeWithText("Target 45 %").assertExists()
      onNodeWithContentDescription("Raise target humidity").performClick()
      onNodeWithContentDescription("Lower target humidity").performClick()
      runOnIdle {
        assertEquals(
          listOf(
            "humidifier.set_humidity humidifier.bedroom {\"humidity\":50}",
            "humidifier.set_humidity humidifier.bedroom {\"humidity\":40}",
          ),
          calls,
        )
      }
    }
  }

  test("media control runs transport and volume") {
    runComposeUiTest {
      val calls = mutableListOf<String>()
      setContent {
        MaterialTheme {
          NativeCard(media, mediaSnapshot, onAction = { calls += call(it) }, toggle = {})
        }
      }
      onNodeWithContentDescription("Pause").performClick()
      onNodeWithContentDescription("Next track").performClick()
      onNodeWithContentDescription("Previous track").performClick()
      onNodeWithText("Volume 50 %").assertExists()
      onNodeWithContentDescription("Volume up").performClick()
      onNodeWithContentDescription("Volume down").performClick()
      runOnIdle {
        assertEquals(
          listOf(
            "media_player.media_pause media_player.living {}",
            "media_player.media_next_track media_player.living {}",
            "media_player.media_previous_track media_player.living {}",
            "media_player.volume_set media_player.living {\"volume_level\":0.55}",
            "media_player.volume_set media_player.living {\"volume_level\":0.45}",
          ),
          calls,
        )
      }
    }
  }

  test("paused media plays") {
    runComposeUiTest {
      val calls = mutableListOf<String>()
      val paused = mediaSnapshot.withState("media_player.living", "paused")
      setContent {
        MaterialTheme { NativeCard(media, paused, onAction = { calls += call(it) }, toggle = {}) }
      }
      onNodeWithContentDescription("Play").performClick()
      runOnIdle { assertEquals(listOf("media_player.media_play media_player.living {}"), calls) }
    }
  }

  test("read only card shows its controls disabled") {
    runComposeUiTest {
      setContent {
        MaterialTheme {
          NativeCard(
            media,
            mediaSnapshot,
            readOnly = true,
            onAction = { error("ran") },
            toggle = {},
          )
        }
      }
      onNodeWithContentDescription("Pause").assertIsNotEnabled()
      onNodeWithContentDescription("Volume up").assertIsNotEnabled()
    }
  }

  test("a designed card shows only what its design lacks") {
    val climate = cardControls(thermostat, climateSnapshot)!!
    assertEquals(
      listOf("HVAC mode Heat", "HVAC mode Cool", "HVAC mode Off"),
      climate.secondary.map { it.description },
    )
    assertEquals(
      listOf("Volume down", "Volume up"),
      cardControls(media, mediaSnapshot)!!.secondary.map { it.description },
    )
    // An unavailable entity has nothing to run.
    assertNull(cardControls(media, mediaSnapshot.withState("media_player.living", "unavailable")))
  }

  test("thermostat design steppers run the live set point") {
    val playback = CardDesignTemplates.playback(thermostat, ByteArray(0))
    // The template's own stepper, against its placeholder slot (20 °C, a 0.5° step).
    val tapped = setTemperature("climate.s0", 20.5)
    assertEquals(
      "climate.set_temperature climate.hall {\"temperature\":21.5}",
      call(cardActionPayload(libraryControlTap(thermostat, playback, tapped, climateSnapshot)!!)),
    )
    // A set point of the template's own choosing never runs: only the card's own tap.
    val forged = setTemperature("climate.s0", 35.0)
    val resolved = libraryControlTap(thermostat, playback, forged, climateSnapshot)
    assertEquals(HaAction.MoreInfo("climate.hall"), resolved)
  }

  test("humidifier design steppers run the live target") {
    val playback = CardDesignTemplates.playback(humidifier, ByteArray(0))
    // The template's own stepper: its placeholder target (50 %) and its 5 % step.
    val tapped =
      encodeHaAction(
        HaAction.CallService(
          "humidifier",
          "set_humidity",
          "humidifier.s0",
          JsonObject(mapOf("humidity" to JsonPrimitive(55f))),
        ),
      )
    assertEquals(
      "humidifier.set_humidity humidifier.bedroom {\"humidity\":50.0}",
      call(
        cardActionPayload(libraryControlTap(humidifier, playback, tapped, humidifierSnapshot)!!),
      ),
    )
  }

  test("media design transport runs on the live player") {
    val playback = CardDesignTemplates.playback(media, ByteArray(0))
    fun tap(service: String) =
      libraryControlTap(
          media,
          playback,
          encodeHaAction(
            HaAction.CallService(
              "media_player",
              service,
              "media_player.s0",
              JsonObject(emptyMap()),
            ),
          ),
          mediaSnapshot,
        )
        ?.let { call(cardActionPayload(it)) }
    assertEquals("media_player.media_pause media_player.living {}", tap("media_pause"))
    assertEquals("media_player.media_next_track media_player.living {}", tap("media_next_track"))
    assertEquals(
      "media_player.media_previous_track media_player.living {}",
      tap("media_previous_track"),
    )
  }

  test("design steppers stay within the entitys limits") {
    val humidifierTap =
      encodeHaAction(
        HaAction.CallService(
          "humidifier",
          "set_humidity",
          "humidifier.s0",
          JsonObject(mapOf("humidity" to JsonPrimitive(55f))),
        ),
      )
    val humidifierPlayback = CardDesignTemplates.playback(humidifier, ByteArray(0))
    fun humidityAt(target: Int) =
      humidifierSnapshot.withCardControls("humidifier.bedroom") {
        it + ("humidity" to JsonPrimitive(target))
      }
    // At max_humidity, + runs nothing; just below it, it stops at the limit.
    assertEquals(
      NO_CONTROL,
      libraryControlTap(humidifier, humidifierPlayback, humidifierTap, humidityAt(80)),
    )
    assertEquals(
      "humidifier.set_humidity humidifier.bedroom {\"humidity\":80}",
      call(
        cardActionPayload(
          libraryControlTap(humidifier, humidifierPlayback, humidifierTap, humidityAt(78))!!,
        ),
      ),
    )
    // The thermostat design's + at max_temp runs nothing either.
    val atMax =
      climateSnapshot.withCardControls("climate.hall") { it + ("temperature" to JsonPrimitive(30)) }
    assertEquals(
      NO_CONTROL,
      libraryControlTap(
        thermostat,
        CardDesignTemplates.playback(thermostat, ByteArray(0)),
        setTemperature("climate.s0", 20.5),
        atMax,
      ),
    )
  }

  test("design transport skips what the player does not support") {
    // PAUSE and PLAY only: no previous or next track.
    val noSkip =
      mediaSnapshot.withCardControls("media_player.living") {
        it + ("supported_features" to JsonPrimitive(1 or 16384))
      }
    val playback = CardDesignTemplates.playback(media, ByteArray(0))
    fun tap(service: String) =
      libraryControlTap(
        media,
        playback,
        encodeHaAction(
          HaAction.CallService("media_player", service, "media_player.s0", JsonObject(emptyMap())),
        ),
        noSkip,
      )
    assertEquals(NO_CONTROL, tap("media_next_track"))
    assertEquals(NO_CONTROL, tap("media_previous_track"))
    assertEquals(
      "media_player.media_pause media_player.living {}",
      call(cardActionPayload(tap("media_pause")!!)),
    )
  }

  test("other cards keep their own tap handling") {
    val tile = CardConfig("tile", buildJsonObject { put("entity", "climate.hall") })
    val playback = CardDesignTemplates.playback(tile, ByteArray(0))
    assertNull(
      libraryControlTap(tile, playback, setTemperature("climate.s0", 20.5), climateSnapshot),
    )
  }
}

private val thermostat = card("thermostat", "climate.hall")

private val humidifier = card("humidifier", "humidifier.bedroom")

private val media = card("media-control", "media_player.living")

private val climateSnapshot =
  snapshot(
    "climate.hall",
    "heat",
    "friendly_name" to JsonPrimitive("Hall"),
    "temperature" to JsonPrimitive(21),
    "current_temperature" to JsonPrimitive(19.5),
    "min_temp" to JsonPrimitive(7),
    "max_temp" to JsonPrimitive(30),
    "target_temp_step" to JsonPrimitive(0.5),
    "hvac_modes" to JsonArray(listOf("heat", "cool", "off").map(::JsonPrimitive)),
  )

private val humidifierSnapshot =
  snapshot(
    "humidifier.bedroom",
    "on",
    "friendly_name" to JsonPrimitive("Bedroom"),
    "humidity" to JsonPrimitive(45),
    "current_humidity" to JsonPrimitive(40),
    "min_humidity" to JsonPrimitive(30),
    "max_humidity" to JsonPrimitive(80),
  )

private val mediaSnapshot =
  snapshot(
    "media_player.living",
    "playing",
    "friendly_name" to JsonPrimitive("Living room"),
    "media_title" to JsonPrimitive("Song"),
    "volume_level" to JsonPrimitive(0.5),
    // PAUSE, VOLUME_SET, PREVIOUS, NEXT, PLAY.
    "supported_features" to JsonPrimitive(1 or 4 or 16 or 32 or 16384),
  )

private fun card(type: String, entity: String) =
  CardConfig(
    type,
    buildJsonObject {
      put("type", type)
      put("entity", entity)
    },
  )

private fun snapshot(id: String, state: String, vararg attributes: Pair<String, JsonElement>) =
  HaSnapshot(states = mapOf(id to EntityState(id, state, JsonObject(mapOf(*attributes)))))

private fun HaSnapshot.withCardControls(
  id: String,
  change: (Map<String, JsonElement>) -> Map<String, JsonElement>,
) =
  copy(
    states =
      states +
        (id to states.getValue(id).let { it.copy(attributes = JsonObject(change(it.attributes))) }),
  )

private fun HaSnapshot.withState(id: String, state: String) =
  copy(states = states + (id to states.getValue(id).copy(state = state)))

private fun setTemperature(slot: String, value: Double) =
  encodeHaAction(
    HaAction.CallService(
      "climate",
      "set_temperature",
      slot,
      JsonObject(mapOf("temperature" to JsonPrimitive(value))),
    ),
  )

/** The service call [payload] runs, as the host's dispatch reads it ([cardActionCall]). */
private fun call(payload: String): String {
  val call = requireNotNull(cardActionCall(payload))
  return "${call.domain}.${call.service} ${call.entityId} ${call.serviceData}"
}
