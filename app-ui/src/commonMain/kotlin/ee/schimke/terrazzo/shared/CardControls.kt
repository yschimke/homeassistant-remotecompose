package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ee.schimke.ha.design.CardEntityActions
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.temperatureUnitFor
import ee.schimke.ha.rc.components.HaAction
import kotlin.math.round
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The card types whose controls the web and desktop host draws itself, as well as playing their
 * design: a thermostat's set point and HVAC mode, a humidifier's target humidity, a media player's
 * transport and volume. Their designs' own steppers and transport buttons resolve through
 * `CardTemplatePlayback.resolveTap` ([LibraryCard]); what a design has no part for (HVAC mode,
 * volume) and the built-in card's controls come from [cardControls].
 */
internal val CONTROL_CARD_TYPES: Set<String> =
  setOf(CardTypes.THERMOSTAT, CardTypes.HUMIDIFIER, CardTypes.MEDIA_CONTROL)

/** One host control on a card: a button that runs [action], or shows [selected] in a group. */
internal data class CardControl(
  /** What the control does, for a screen reader and for tests: "Raise target temperature". */
  val description: String,
  /** What the button shows. */
  val label: String,
  /** What it runs, or null when it can't run now (at a limit, unsupported). */
  val action: HaAction.CallService?,
  /** A mode chip that is the entity's current mode. */
  val selected: Boolean = false,
)

/** A card's host controls, in rows, with the reading they adjust. */
internal data class CardControls(
  /** The value the steppers move ("Target 21 °C"), or null. */
  val reading: String? = null,
  /** The set point / transport row: present in the built-in card, which has no design. */
  val primary: List<CardControl> = emptyList(),
  /** What no design draws: HVAC mode chips, volume. */
  val secondary: List<CardControl> = emptyList(),
) {
  val isEmpty: Boolean
    get() = primary.isEmpty() && secondary.isEmpty()
}

/**
 * [card]'s host controls for [snapshot], or null for a card without any. Every action names the
 * card's own entity and carries service data computed here from its live state, never from a
 * document.
 */
internal fun cardControls(card: CardConfig, snapshot: HaSnapshot): CardControls? {
  if (card.type !in CONTROL_CARD_TYPES) return null
  val entityId = (card.raw["entity"] as? JsonPrimitive)?.contentOrNull ?: return null
  val entity = snapshot.states[entityId] ?: return null
  if (entity.state in setOf("unavailable", "unknown")) return null
  return when (card.type) {
    CardTypes.THERMOSTAT -> climateControls(entity, snapshot)
    CardTypes.HUMIDIFIER -> humidifierControls(entity)
    CardTypes.MEDIA_CONTROL -> mediaControls(entity)
    else -> null
  }?.takeUnless { it.isEmpty }
}

private fun climateControls(entity: EntityState, snapshot: HaSnapshot): CardControls? {
  if (entity.entityId.substringBefore('.') != "climate") return null
  val target = entity.number("temperature")
  val unit = snapshot.temperatureUnitFor(entity)
  // The phone's entity actions: one `target_temp_step` within `min_temp`..`max_temp`.
  fun step(action: String): HaAction.CallService? =
    CardEntityActions.resolve(entity.entityId, action, snapshot)
      ?.takeIf { call ->
        (call.data["temperature"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() != target
      }
      ?.let { HaAction.CallService(it.domain, it.service, it.entityId, it.data) }
  val steppers =
    if (target == null) emptyList()
    else
      listOf(
        CardControl("Lower target temperature", "−", step("temperature_down")),
        CardControl("Raise target temperature", "+", step("temperature_up")),
      )
  val modes =
    (entity.attributes["hvac_modes"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
      .orEmpty()
  val modeChips =
    if (modes.size < 2) emptyList()
    else
      modes.map { mode ->
        val label = hvacModeLabel(mode)
        CardControl(
          "HVAC mode $label",
          label,
          HaAction.CallService(
            "climate",
            "set_hvac_mode",
            entity.entityId,
            JsonObject(mapOf("hvac_mode" to JsonPrimitive(mode))),
          ),
          selected = entity.state == mode,
        )
      }
  return CardControls(
    reading = target?.let { "Target ${numberText(it)} $unit" },
    primary = steppers,
    secondary = modeChips,
  )
}

private fun humidifierControls(entity: EntityState): CardControls? {
  if (entity.entityId.substringBefore('.') != "humidifier") return null
  val target = entity.number("humidity") ?: return null
  val min = entity.number("min_humidity") ?: 0.0
  val max = (entity.number("max_humidity") ?: 100.0).coerceAtLeast(min)
  fun set(value: Double): HaAction.CallService? {
    val next = value.coerceIn(min, max)
    if (next == target) return null
    return HaAction.CallService(
      "humidifier",
      "set_humidity",
      entity.entityId,
      JsonObject(mapOf("humidity" to JsonPrimitive(round(next).toLong()))),
    )
  }
  return CardControls(
    reading = "Target ${numberText(target)} %",
    primary =
      listOf(
        CardControl("Lower target humidity", "−", set(target - HUMIDITY_STEP)),
        CardControl("Raise target humidity", "+", set(target + HUMIDITY_STEP)),
      ),
  )
}

private fun mediaControls(entity: EntityState): CardControls? {
  if (entity.entityId.substringBefore('.') != "media_player") return null
  if (entity.state == "off") return null
  val features = entity.number("supported_features")?.toLong()
  fun supports(bit: Long) = features == null || (features and bit) != 0L
  fun call(service: String, data: JsonObject = JsonObject(emptyMap())) =
    HaAction.CallService("media_player", service, entity.entityId, data)
  val playing = entity.state == "playing"
  val transport =
    listOf(
      CardControl(
        "Previous track",
        "⏮",
        call("media_previous_track").takeIf { supports(MEDIA_PREVIOUS) },
      ),
      if (playing) CardControl("Pause", "⏸", call("media_pause").takeIf { supports(MEDIA_PAUSE) })
      else CardControl("Play", "▶", call("media_play").takeIf { supports(MEDIA_PLAY) }),
      CardControl("Next track", "⏭", call("media_next_track").takeIf { supports(MEDIA_NEXT) }),
    )
  val volume = entity.number("volume_level")
  val volumeControls =
    if (volume == null || !supports(MEDIA_VOLUME_SET)) emptyList()
    else {
      fun set(value: Double): HaAction.CallService? {
        val next = round(value.coerceIn(0.0, 1.0) * 100) / 100
        if (next == volume) return null
        return call("volume_set", JsonObject(mapOf("volume_level" to JsonPrimitive(next))))
      }
      listOf(
        CardControl("Volume down", "🔉", set(volume - VOLUME_STEP)),
        CardControl("Volume up", "🔊", set(volume + VOLUME_STEP)),
      )
    }
  return CardControls(
    reading =
      volume
        ?.takeIf { volumeControls.isNotEmpty() }
        ?.let { "Volume ${round(it * 100).toLong()} %" },
    primary = transport,
    secondary = volumeControls,
  )
}

/**
 * [card]'s host controls, run through [onAction] (an [HaAction] payload, the host's own dispatch:
 * on the dashboard, `dispatchDashboardPayload`; in the chat, `ChatCards.tap` and its checks). Null
 * [onAction] (a preview, a read-only chat card) shows them disabled. [designed] is true under a
 * playing design, which draws the steppers and transport itself: then only what it lacks shows.
 */
@Composable
internal fun CardHostControls(
  card: CardConfig,
  snapshot: HaSnapshot,
  onAction: ((String) -> Unit)?,
  designed: Boolean,
  modifier: Modifier = Modifier,
) {
  val controls = cardControls(card, snapshot) ?: return
  val primary = if (designed) emptyList() else controls.primary
  if (primary.isEmpty() && controls.secondary.isEmpty()) return
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (primary.isNotEmpty())
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        val steppers = card.type != CardTypes.MEDIA_CONTROL
        primary.forEachIndexed { index, control ->
          ControlButton(control, onAction)
          if (steppers && index == 0)
            controls.reading?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        }
      }
    if (controls.secondary.isNotEmpty()) {
      if (card.type == CardTypes.THERMOSTAT)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          controls.secondary.forEach { control ->
            FilterChip(
              selected = control.selected,
              onClick = { control.action?.let { onAction?.invoke(cardActionPayload(it)) } },
              enabled = onAction != null && control.action != null && !control.selected,
              label = { Text(control.label) },
              modifier = Modifier.semantics { contentDescription = control.description },
            )
          }
        }
      else
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          controls.secondary.forEachIndexed { index, control ->
            ControlButton(control, onAction)
            if (index == 0)
              controls.reading?.let {
                Text(
                  it,
                  style = MaterialTheme.typography.bodyMedium,
                  modifier = Modifier.padding(horizontal = 4.dp),
                )
              }
          }
        }
    }
  }
}

@Composable
private fun ControlButton(control: CardControl, onAction: ((String) -> Unit)?) {
  OutlinedButton(
    onClick = { control.action?.let { onAction?.invoke(cardActionPayload(it)) } },
    enabled = onAction != null && control.action != null,
    modifier = Modifier.semantics { contentDescription = control.description },
  ) {
    Text(control.label)
  }
}

private fun hvacModeLabel(mode: String): String =
  when (mode) {
    "heat_cool" -> "Heat/Cool"
    "fan_only" -> "Fan"
    else -> mode.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
  }

private fun numberText(value: Double): String =
  if (value == round(value)) value.toLong().toString() else value.toString()

private fun EntityState.number(name: String): Double? =
  (attributes[name] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }

/** The humidifier design's own stepper moves its target 5 % at a time (`humidifierDial`). */
private const val HUMIDITY_STEP = 5.0

private const val VOLUME_STEP = 0.05

// MediaPlayerEntityFeature bits.
private const val MEDIA_PAUSE = 1L
private const val MEDIA_VOLUME_SET = 4L
private const val MEDIA_PREVIOUS = 16L
private const val MEDIA_NEXT = 32L
private const val MEDIA_PLAY = 16384L
