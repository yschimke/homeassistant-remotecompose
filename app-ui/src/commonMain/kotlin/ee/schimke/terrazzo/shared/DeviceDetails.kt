package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.View
import ee.schimke.ha.model.displayName
import ee.schimke.ha.model.temperatureUnitFor
import ee.schimke.ha.rc.entityChoices
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.icons.HaIconMap
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.serialization.json.*

/**
 * A device's details over the dashboard, as Home Assistant's own dialog shows them: its state, the
 * controls its kind has, the last day, and its attributes folded away. The dashboard stays where it
 * was behind it. [onService] and [onAction] run through the dashboard's own dispatch.
 */
@Composable
internal fun DeviceDetailsDialog(
  entityId: String,
  snapshot: HaSnapshot,
  client: HaClient,
  cardStyle: String,
  dark: Boolean,
  onService: (String, String, JsonObject) -> Unit,
  onAction: (String) -> Unit,
  onOpenInHomeAssistant: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      shadowElevation = 12.dp,
      modifier = Modifier.width(480.dp),
    ) {
      Column {
        Column(
          Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(24.dp),
          verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
          val entity = snapshot.states[entityId]
          DeviceHeading(entityId, entity, snapshot, onDismiss)
          if (entity == null) Text("Home Assistant has no device with this name any more.")
          else {
            DeviceState(entity, snapshot, onService)
            DeviceControls(entity, snapshot, onService, onAction)
            DeviceChoices(entity, onService)
            DeviceHistory(entity, snapshot, client, cardStyle, dark)
            DeviceAttributes(entity)
          }
        }
        HorizontalDivider()
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(onClick = onOpenInHomeAssistant) { Text("Open in Home Assistant") }
        }
      }
    }
  }
}

@Composable
private fun DeviceHeading(
  entityId: String,
  entity: EntityState?,
  snapshot: HaSnapshot,
  onDismiss: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (entity != null)
      Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
      ) {
        Icon(
          HaIconMap.resolveForState(null, entity),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(8.dp).size(24.dp),
        )
      }
    Column(Modifier.weight(1f)) {
      Text(entity?.displayName ?: entityId, style = MaterialTheme.typography.titleLarge)
      snapshot.areaName(entityId)?.let {
        Text(
          it,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
  }
}

@Composable
private fun DeviceState(
  entity: EntityState,
  snapshot: HaSnapshot,
  onService: (String, String, JsonObject) -> Unit,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(headline(entity, snapshot), style = MaterialTheme.typography.displaySmall)
      entity.lastChanged?.let {
        Text(
          "Changed ${sinceText(it, Clock.System.now())}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    val domain = entity.domain
    if (domain in SWITCHED_DOMAINS)
      Switch(
        checked = entity.state == "on",
        enabled = entity.state in setOf("on", "off"),
        onCheckedChange = { on ->
          onService(domain, if (on) "turn_on" else "turn_off", target(entity))
        },
        modifier = Modifier.semantics { contentDescription = entity.displayName },
      )
    else if (domain in EDITED_DOMAINS) EntityEditor(entity, enabled = true, onService)
  }
}

/** The controls this kind of device has beyond on and off; nothing for one that only reports. */
@Composable
private fun DeviceControls(
  entity: EntityState,
  snapshot: HaSnapshot,
  onService: (String, String, JsonObject) -> Unit,
  onAction: (String) -> Unit,
) {
  when (entity.domain) {
    "light" -> if (entity.isDimmable) BrightnessSlider(entity, onService)
    "cover" ->
      CommandRow(
        coverOpenCloseCommands(
            controlCard(entity, CardTypes.TILE) {
              putJsonArray("features") { addJsonObject { put("type", "cover-open-close") } }
            },
            entity,
          )
          .map { Triple(it.label, it.service, it.enabled) },
        entity,
        onService,
      )
    "lock" -> {
      val usable = entity.state !in UNUSABLE_STATES
      CommandRow(
        listOf(
          Triple("Lock", "lock", usable && entity.state != "locked"),
          Triple("Unlock", "unlock", usable && entity.state != "unlocked"),
        ),
        entity,
        onService,
      )
    }
    "climate" ->
      CardHostControls(controlCard(entity, CardTypes.THERMOSTAT), snapshot, onAction, false)
    "humidifier" ->
      CardHostControls(controlCard(entity, CardTypes.HUMIDIFIER), snapshot, onAction, false)
    "media_player" ->
      CardHostControls(controlCard(entity, CardTypes.MEDIA_CONTROL), snapshot, onAction, false)
    else ->
      cardServiceAction(controlCard(entity, CardTypes.TILE))?.let { action ->
        Button(
          enabled = entity.state != "unavailable",
          onClick = { onService(action.domain, action.service, action.data) },
        ) {
          Text(
            when (entity.domain) {
              "scene" -> "Activate"
              "script" -> "Run"
              else -> "Press"
            },
          )
        }
      }
  }
}

/** What the device is set to from a list of its own: a preset, a source, a fan speed. */
@Composable
private fun DeviceChoices(
  entity: EntityState,
  onService: (String, String, JsonObject) -> Unit,
) {
  // A select's one list is beside its state ([EntityEditor]).
  if (entity.domain in EDITED_DOMAINS) return
  entityChoices(entity).forEach { choice ->
    var expanded by remember(entity.entityId, choice.feature) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(choice.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      Box {
        OutlinedButton(
          enabled = entity.state != "unavailable",
          onClick = { expanded = true },
        ) {
          Text(choice.selected?.let(choice::textOf) ?: "Choose")
          Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded, { expanded = false }) {
          choice.options.forEach { option ->
            DropdownMenuItem(
              text = { Text(choice.textOf(option)) },
              onClick = {
                expanded = false
                val call = choice.choose(option)
                onService(
                  call.domain,
                  call.service,
                  JsonObject(target(entity) + call.serviceData),
                )
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CommandRow(
  commands: List<Triple<String, String, Boolean>>,
  entity: EntityState,
  onService: (String, String, JsonObject) -> Unit,
) {
  if (commands.isEmpty()) return
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    commands.forEach { (label, service, enabled) ->
      OutlinedButton(
        enabled = enabled,
        onClick = { onService(entity.domain, service, target(entity)) },
      ) {
        Text(label)
      }
    }
  }
}

@Composable
private fun BrightnessSlider(
  entity: EntityState,
  onService: (String, String, JsonObject) -> Unit,
) {
  val live = if (entity.state == "on") entity.brightnessPercent ?: 0 else 0
  // Where the person holds it, until Home Assistant reports the light there.
  var held by remember(entity.entityId, live) { mutableStateOf<Float?>(null) }
  val shown = held ?: live.toFloat()
  Column {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text("Brightness", style = MaterialTheme.typography.labelLarge)
      Text(
        "${shown.roundToInt()} %",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Slider(
      value = shown,
      onValueChange = { held = it },
      onValueChangeFinished = {
        held?.let { value ->
          onService(
            "light",
            "turn_on",
            buildJsonObject {
              put("entity_id", entity.entityId)
              put("brightness_pct", value.roundToInt())
            },
          )
        }
      },
      valueRange = 0f..100f,
      enabled = entity.state in setOf("on", "off"),
      modifier = Modifier.semantics { contentDescription = "Brightness" },
    )
  }
}

/** A reading's last day, drawn by the history card every dashboard uses; else [RecentChanges]. */
@Composable
private fun DeviceHistory(
  entity: EntityState,
  snapshot: HaSnapshot,
  client: HaClient,
  cardStyle: String,
  dark: Boolean,
) {
  if (entity.domain in NO_HISTORY_DOMAINS) return
  val card = remember(entity.entityId) { historyCard(entity.entityId) }
  val dashboard = remember(card) { Dashboard(views = listOf(View(cards = listOf(card)))) }
  val data = rememberDashboardData(client, dashboard) { snapshot.states }
  if (data == null) LinearProgressIndicator(Modifier.fillMaxWidth())
  else {
    // Ends at the state on screen, so what is done here shows without waiting for a refresh.
    val live = remember(snapshot, data) { withDashboardData(snapshot, data) }
    val points = live.history[entity.entityId].orEmpty()
    if (points.count { it.state.toDoubleOrNull() != null } < 2) {
      RecentChanges(entity, snapshot, points)
      return
    }
    val drawn = remember(card, live) { withCardHistoryWindow(card, live) }
    DashboardCardTheme(cardStyle, dark) {
      ConvertedCard(card, drawn, cardStyle, dark, onMoreInfo = null, onAction = null) {}
    }
  }
}

/** What a device that has states rather than readings did in the last day, latest first. */
@Composable
private fun RecentChanges(
  entity: EntityState,
  snapshot: HaSnapshot,
  points: List<HistoryPoint>,
) {
  val changes = remember(points) { recentChanges(points) }
  if (changes.size < 2) return
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text("Last 24 hours", style = MaterialTheme.typography.titleSmall)
    changes.forEach { change ->
      Row(Modifier.fillMaxWidth()) {
        Text(
          formatState(entity.copy(state = change.state), snapshot),
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.weight(1f),
        )
        Text(
          sinceText(change.ts, Clock.System.now()),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** The latest [limit] changes of state in [points], latest first; attribute updates are none. */
internal fun recentChanges(points: List<HistoryPoint>, limit: Int = 6): List<HistoryPoint> =
  points
    .sortedBy { it.ts }
    .fold(emptyList<HistoryPoint>()) { kept, point ->
      if (kept.lastOrNull()?.state == point.state) kept else kept + point
    }
    .takeLast(limit)
    .reversed()

@Composable
private fun DeviceAttributes(entity: EntityState) {
  var open by remember(entity.entityId) { mutableStateOf(false) }
  Column {
    TextButton(onClick = { open = !open }, modifier = Modifier.offset(x = (-12).dp)) {
      Text(if (open) "Hide attributes" else "Show attributes")
    }
    if (open)
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AttributeRow("Entity", entity.entityId)
        entity.attributes
          .filterKeys { it !in HIDDEN_ATTRIBUTES }
          .forEach { (name, value) ->
            AttributeRow(
              name.replace('_', ' ').replaceFirstChar { it.uppercaseChar() },
              attributeText(value),
            )
          }
      }
  }
}

@Composable
private fun AttributeRow(name: String, value: String) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(
      name,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(2f),
    )
    Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(3f))
  }
}

/** The state, and for a thermostat the temperature it measures: "Heat · 20.6 °C". */
private fun headline(entity: EntityState, snapshot: HaSnapshot): String {
  val state = formatState(entity, snapshot)
  if (entity.domain != "climate") return state
  val measured =
    (entity.attributes["current_temperature"] as? JsonPrimitive)?.contentOrNull ?: return state
  return "$state · $measured ${snapshot.temperatureUnitFor(entity)}"
}

internal fun attributeText(value: JsonElement): String =
  when (value) {
    JsonNull -> "None"
    is JsonPrimitive -> value.content
    is JsonArray -> value.joinToString(", ", transform = ::attributeText)
    is JsonObject -> value.toString()
  }

/** "just now", "5 min ago", "3 h ago" or "2 days ago". */
internal fun sinceText(then: Instant, now: Instant): String {
  val past = (now - then).coerceAtLeast(Duration.ZERO)
  return when {
    past.inWholeMinutes < 1 -> "just now"
    past.inWholeHours < 1 -> "${past.inWholeMinutes} min ago"
    past.inWholeDays < 1 -> "${past.inWholeHours} h ago"
    past.inWholeDays == 1L -> "yesterday"
    else -> "${past.inWholeDays} days ago"
  }
}

private fun historyCard(entityId: String): CardConfig =
  CardConfig(
    CardTypes.HISTORY_GRAPH,
    buildJsonObject {
      put("type", CardTypes.HISTORY_GRAPH)
      put("title", "History")
      put("hours_to_show", 24)
      putJsonArray("entities") { add(entityId) }
    },
  )

/** The card whose own controls [entity]'s details offer. */
private fun controlCard(
  entity: EntityState,
  type: String,
  more: JsonObjectBuilder.() -> Unit = {},
): CardConfig =
  CardConfig(
    type,
    buildJsonObject {
      put("type", type)
      put("entity", entity.entityId)
      more()
    },
  )

private fun target(entity: EntityState): JsonObject = buildJsonObject {
  put("entity_id", entity.entityId)
}

private val EntityState.domain: String
  get() = entityId.substringBefore('.')

private val EntityState.isDimmable: Boolean
  get() =
    (attributes["supported_color_modes"] as? JsonArray)?.any {
      (it as? JsonPrimitive)?.contentOrNull !in setOf("onoff", "unknown")
    } ?: ("brightness" in attributes)

private val EntityState.brightnessPercent: Int?
  get() =
    (attributes["brightness"] as? JsonPrimitive)?.doubleOrNull?.let {
      (it / 255 * 100).roundToInt()
    }

private val UNUSABLE_STATES = setOf("unavailable", "unknown")
private val SWITCHED_DOMAINS =
  setOf("light", "switch", "input_boolean", "fan", "automation", "siren")
private val NO_HISTORY_DOMAINS =
  setOf("scene", "button", "input_button", "camera", "image", "event")
private val HIDDEN_ATTRIBUTES =
  setOf("friendly_name", "icon", "entity_picture", "supported_features", "attribution")
