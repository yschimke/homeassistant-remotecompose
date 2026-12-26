package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlinx.serialization.json.*

/** The domains whose value an [EntityEditor] changes. */
internal val EDITED_DOMAINS = setOf("select", "input_select", "text", "input_text")

/** A row for each of [ids], naming it, with the [EntityEditor] that changes it. */
@Composable
internal fun EntityEditors(
  ids: List<String>,
  snapshot: HaSnapshot,
  enabled: Boolean,
  onService: (String, String, JsonObject) -> Unit,
) {
  ids.forEach { id ->
    val entity = snapshot.states[id] ?: return@forEach
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        (entity.attributes["friendly_name"] as? JsonPrimitive)?.contentOrNull ?: id,
        Modifier.weight(1f),
        style = MaterialTheme.typography.bodyMedium,
      )
      EntityEditor(entity, enabled, onService)
    }
  }
}

@Composable
internal fun EntityEditor(
  entity: EntityState,
  enabled: Boolean,
  onService: (String, String, JsonObject) -> Unit,
) {
  val domain = entity.entityId.substringBefore('.')
  val available = enabled && entity.state !in setOf("unknown", "unavailable")
  if (domain in setOf("select", "input_select")) {
    val options =
      (entity.attributes["options"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
    var expanded by remember(entity.entityId) { mutableStateOf(false) }
    Box {
      TextButton(enabled = available && options.isNotEmpty(), onClick = { expanded = true }) {
        Text("Choose")
      }
      DropdownMenu(expanded, { expanded = false }) {
        options.forEach { option ->
          DropdownMenuItem(
            text = { Text(option) },
            onClick = {
              expanded = false
              onService(
                domain,
                "select_option",
                buildJsonObject {
                  put("entity_id", entity.entityId)
                  put("option", option)
                },
              )
            },
          )
        }
      }
    }
  } else {
    var editing by remember(entity.entityId) { mutableStateOf(false) }
    var draft by remember(entity.entityId) { mutableStateOf(entity.state) }
    LaunchedEffect(entity.state, editing) { if (!editing) draft = entity.state }
    TextButton(enabled = available, onClick = { editing = true }) { Text("Edit") }
    if (editing)
      AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Edit message") },
        text = {
          OutlinedTextField(
            draft,
            { draft = it },
            label = { Text("Value") },
            modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp),
          )
        },
        confirmButton = {
          TextButton(
            onClick = {
              onService(
                domain,
                "set_value",
                buildJsonObject {
                  put("entity_id", entity.entityId)
                  put("value", draft)
                },
              )
              editing = false
            },
          ) {
            Text("Save")
          }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
      )
  }
}
