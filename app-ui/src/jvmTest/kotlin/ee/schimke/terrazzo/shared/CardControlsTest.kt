package ee.schimke.terrazzo.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.encodeHaAction
import kotlin.test.Test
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
@OptIn(ExperimentalTestApi::class)
class CardControlsTest {
  @Test
  fun thermostatStepsItsTargetAndSetsItsMode() = runComposeUiTest {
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

  @Test
  fun thermostatStopsAtItsLimit() = runComposeUiTest {
    val atMax = climateSnapshot.with("climate.hall") { it + ("temperature" to JsonPrimitive(30)) }
    setContent { MaterialTheme { NativeCard(thermostat, atMax, onAction = {}, toggle = {}) } }
    onNodeWithContentDescription("Raise target temperature").assertIsNotEnabled()
    onNodeWithContentDescription("Lower target temperature").assertIsEnabled()
  }

  @Test
  fun humidifierStepsItsTargetHumidity() = runComposeUiTest {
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

  @Test
  fun mediaControlRunsTransportAndVolume() = runComposeUiTest {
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

  @Test
  fun pausedMediaPlays() = runComposeUiTest {
    val calls = mutableListOf<String>()
    val paused = mediaSnapshot.withState("media_player.living", "paused")
    setContent {
      MaterialTheme { NativeCard(media, paused, onAction = { calls += call(it) }, toggle = {}) }
    }
    onNodeWithContentDescription("Play").performClick()
    runOnIdle { assertEquals(listOf("media_player.media_play media_player.living {}"), calls) }
  }

  @Test
  fun readOnlyCardShowsItsControlsDisabled() = runComposeUiTest {
    setContent {
      MaterialTheme {
        NativeCard(media, mediaSnapshot, readOnly = true, onAction = { error("ran") }, toggle = {})
      }
    }
    onNodeWithContentDescription("Pause").assertIsNotEnabled()
    onNodeWithContentDescription("Volume up").assertIsNotEnabled()
  }

  @Test
  fun aDesignedCardShowsOnlyWhatItsDesignLacks() {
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

  @Test
  fun thermostatDesignSteppersRunTheLiveSetPoint() {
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

  @Test
  fun humidifierDesignSteppersRunTheLiveTarget() {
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

  @Test
  fun mediaDesignTransportRunsOnTheLivePlayer() {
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

  @Test
  fun designSteppersStayWithinTheEntitysLimits() {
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
      humidifierSnapshot.with("humidifier.bedroom") { it + ("humidity" to JsonPrimitive(target)) }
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
    val atMax = climateSnapshot.with("climate.hall") { it + ("temperature" to JsonPrimitive(30)) }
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

  @Test
  fun designTransportSkipsWhatThePlayerDoesNotSupport() {
    // PAUSE and PLAY only: no previous or next track.
    val noSkip =
      mediaSnapshot.with("media_player.living") {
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

  @Test
  fun otherCardsKeepTheirOwnTapHandling() {
    val tile = CardConfig("tile", buildJsonObject { put("entity", "climate.hall") })
    val playback = CardDesignTemplates.playback(tile, ByteArray(0))
    assertNull(
      libraryControlTap(tile, playback, setTemperature("climate.s0", 20.5), climateSnapshot),
    )
  }

  private companion object {
    val thermostat = card("thermostat", "climate.hall")
    val humidifier = card("humidifier", "humidifier.bedroom")
    val media = card("media-control", "media_player.living")

    val climateSnapshot =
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
    val humidifierSnapshot =
      snapshot(
        "humidifier.bedroom",
        "on",
        "friendly_name" to JsonPrimitive("Bedroom"),
        "humidity" to JsonPrimitive(45),
        "current_humidity" to JsonPrimitive(40),
        "min_humidity" to JsonPrimitive(30),
        "max_humidity" to JsonPrimitive(80),
      )
    val mediaSnapshot =
      snapshot(
        "media_player.living",
        "playing",
        "friendly_name" to JsonPrimitive("Living room"),
        "media_title" to JsonPrimitive("Song"),
        "volume_level" to JsonPrimitive(0.5),
        // PAUSE, VOLUME_SET, PREVIOUS, NEXT, PLAY.
        "supported_features" to JsonPrimitive(1 or 4 or 16 or 32 or 16384),
      )

    fun card(type: String, entity: String) =
      CardConfig(
        type,
        buildJsonObject {
          put("type", type)
          put("entity", entity)
        },
      )

    fun snapshot(id: String, state: String, vararg attributes: Pair<String, JsonElement>) =
      HaSnapshot(states = mapOf(id to EntityState(id, state, JsonObject(mapOf(*attributes)))))

    fun HaSnapshot.with(
      id: String,
      change: (Map<String, JsonElement>) -> Map<String, JsonElement>,
    ) =
      copy(
        states =
          states +
            (id to
              states.getValue(id).let { it.copy(attributes = JsonObject(change(it.attributes))) }),
      )

    fun HaSnapshot.withState(id: String, state: String) =
      copy(states = states + (id to states.getValue(id).copy(state = state)))

    fun setTemperature(slot: String, value: Double) =
      encodeHaAction(
        HaAction.CallService(
          "climate",
          "set_temperature",
          slot,
          JsonObject(mapOf("temperature" to JsonPrimitive(value))),
        ),
      )

    /** The service call [payload] runs, as the host's dispatch reads it ([cardActionCall]). */
    fun call(payload: String): String {
      val call = requireNotNull(cardActionCall(payload))
      return "${call.domain}.${call.service} ${call.entityId} ${call.serviceData}"
    }
  }
}
