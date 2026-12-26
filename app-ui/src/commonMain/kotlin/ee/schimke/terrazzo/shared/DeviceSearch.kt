package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.icons.HaIconMap
import kotlinx.serialization.json.contentOrNull

/** What Home Assistant calls [this], or its id when it has no name. */
internal val EntityState.displayName: String
  get() =
    attributes["friendly_name"]?.primitiveOrNull?.contentOrNull?.takeIf { it.isNotBlank() }
      ?: entityId

/** The room Home Assistant places [entityId] in, or null. */
internal fun HaSnapshot.areaName(entityId: String): String? =
  devices[entityId]?.areaId?.let { areas[it]?.name }

/**
 * The devices whose name, room or id holds every word of [query], those whose name starts with it
 * first, then by name. A blank query finds nothing: a home has thousands.
 */
internal fun findDevices(snapshot: HaSnapshot, query: String, limit: Int = 50): List<EntityState> {
  val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
  if (words.isEmpty()) return emptyList()
  val phrase = words.joinToString(" ")
  return snapshot.states.values
    .filter { entity ->
      val text =
        "${entity.displayName} ${snapshot.areaName(entity.entityId).orEmpty()} ${entity.entityId}"
          .lowercase()
      words.all { it in text }
    }
    .sortedWith(
      compareBy(
        { !it.displayName.lowercase().startsWith(phrase) },
        { it.displayName.lowercase() },
        { it.entityId },
      ),
    )
    .take(limit)
}

/** The header's way in to [DeviceSearchDialog], with its shortcut. */
@Composable
internal fun FindDeviceButton(onClick: () -> Unit) {
  OutlinedButton(
    onClick = onClick,
    shape = MaterialTheme.shapes.small,
    colors =
      ButtonDefaults.outlinedButtonColors(
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
      ),
    contentPadding = PaddingValues(horizontal = 12.dp),
  ) {
    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text("Find a device")
    LocalDesktopStyle.current?.let {
      Spacer(Modifier.width(16.dp))
      Text(it.shortcuts.find, style = MaterialTheme.typography.labelMedium)
    }
  }
}

/** Type a name or a room, then Enter, a click, or the arrow keys, to open a device's details. */
@Composable
internal fun DeviceSearchDialog(
  snapshot: HaSnapshot,
  onOpen: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var query by remember { mutableStateOf("") }
  var highlighted by remember { mutableIntStateOf(0) }
  val found = remember(snapshot, query) { findDevices(snapshot, query) }
  val shown = highlighted.coerceIn(0, (found.size - 1).coerceAtLeast(0))
  val focus = remember { FocusRequester() }
  val listState = rememberLazyListState()
  LaunchedEffect(Unit) { focus.requestFocus() }
  LaunchedEffect(shown) { if (found.isNotEmpty()) listState.scrollToItem(shown) }
  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      shadowElevation = 12.dp,
      modifier = Modifier.width(520.dp),
    ) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
          query,
          {
            query = it
            highlighted = 0
          },
          placeholder = { Text("Find a device by name or room") },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          singleLine = true,
          modifier =
            Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
              if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
              when (event.key) {
                Key.DirectionDown ->
                  true.also { highlighted = (shown + 1).coerceAtMost(found.size - 1) }
                Key.DirectionUp -> true.also { highlighted = (shown - 1).coerceAtLeast(0) }
                Key.Enter,
                Key.NumPadEnter -> true.also { found.getOrNull(shown)?.let { onOpen(it.entityId) } }
                Key.Escape -> true.also { onDismiss() }
                else -> false
              }
            },
        )
        if (found.isEmpty() && query.isNotBlank())
          Text("No device matches.", Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        else if (found.isNotEmpty())
          LazyColumn(Modifier.heightIn(max = 400.dp), state = listState) {
            items(found, key = { it.entityId }) { entity ->
              DeviceRow(entity, snapshot, entity == found[shown]) { onOpen(entity.entityId) }
            }
          }
      }
    }
  }
}

@Composable
private fun DeviceRow(
  entity: EntityState,
  snapshot: HaSnapshot,
  highlighted: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    onClick = onClick,
    shape = MaterialTheme.shapes.small,
    color = if (highlighted) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    modifier = Modifier.fillMaxWidth().semantics { selected = highlighted },
  ) {
    Row(
      Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        HaIconMap.resolveForState(null, entity),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
      Column(Modifier.weight(1f)) {
        Text(
          entity.displayName,
          style = MaterialTheme.typography.bodyLarge,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        snapshot.areaName(entity.entityId)?.let {
          Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Text(
        formatState(entity, snapshot),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}
