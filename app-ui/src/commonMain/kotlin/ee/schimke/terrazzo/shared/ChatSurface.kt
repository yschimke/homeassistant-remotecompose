package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.a2ui.A2uiComponent
import ee.schimke.ha.client.a2ui.A2uiEvent
import ee.schimke.ha.client.a2ui.A2uiSurface
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Draws one Home Assistant card in a chat: the host's own card renderer, given the Lovelace [card]
 * config and the entities it shows ([slots]). The host draws it as a dashboard draws that card (its
 * design, live states) and runs its taps as the signed-in person.
 */
typealias ChatCardRenderer =
  @Composable (card: JsonObject, slots: List<String>, modifier: Modifier) -> Unit

/** Nesting deeper than this is the agent's mistake (or a cycle): it stops drawing. */
private const val MAX_DEPTH = 12

/**
 * An A2UI [surface] the agent sent under its reply: A2UI's basic layout and text components (
 * `Column`, `Row`, `Card`, `Text`, `Button`, `Divider`) and Terrazzo's `HaCard`, drawn by [haCard].
 * A component this app doesn't know is skipped; a `Button` sends its event to [onEvent].
 */
@Composable
fun ChatSurface(
  surface: A2uiSurface,
  haCard: ChatCardRenderer,
  onEvent: (A2uiEvent) -> Unit,
  modifier: Modifier = Modifier,
) {
  val root = surface.root ?: return
  Column(modifier.fillMaxWidth()) { Component(surface, root, haCard, onEvent, depth = 0) }
}

@Composable
private fun Component(
  surface: A2uiSurface,
  component: A2uiComponent,
  haCard: ChatCardRenderer,
  onEvent: (A2uiEvent) -> Unit,
  depth: Int,
  modifier: Modifier = Modifier,
) {
  if (depth > MAX_DEPTH) return
  val properties = component.properties
  val children =
    @Composable { child: A2uiComponent, childModifier: Modifier ->
      Component(surface, child, haCard, onEvent, depth + 1, childModifier)
    }
  when (component.type) {
    "Column",
    "List" ->
      Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        surface.children(component).forEach { children(it, Modifier) }
      }
    "Row" ->
      Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        surface.children(component).forEach { children(it, Modifier.weight(1f)) }
      }
    "Card" ->
      OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          surface.children(component).forEach { children(it, Modifier) }
        }
      }
    "Text" -> {
      val text = surface.text(properties["text"]) ?: return
      Text(text, modifier, style = textStyle(surface.text(properties["variant"])))
    }
    "Divider" -> HorizontalDivider(modifier)
    "Button" -> {
      val event = surface.eventOf(component)
      val label =
        surface.text(properties["label"])
          ?: surface.children(component).firstNotNullOfOrNull {
            surface.text(it.properties["text"])
          }
          ?: event?.name
          ?: return
      Button(
        onClick = { event?.let { onEvent(it.copy(label = label)) } },
        enabled = event != null,
        modifier = modifier,
      ) {
        Text(label)
      }
    }
    "HaCard" -> {
      val card = properties["card"] as? JsonObject ?: return
      val slots =
        (properties["slots"] as? JsonArray)
          ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
          .orEmpty()
      haCard(card, slots, modifier.fillMaxWidth())
    }
    else -> Unit
  }
}

@Composable
private fun textStyle(variant: String?): TextStyle {
  val type = MaterialTheme.typography
  return when (variant) {
    "h1",
    "h2",
    "h3" -> type.headlineSmall
    "h4",
    "h5" -> type.titleMedium
    "caption" -> type.labelMedium
    else -> type.bodyMedium
  }
}

/**
 * The card a host without a card renderer draws: what it shows, in words. Hosts that draw
 * dashboards pass their own [ChatCardRenderer] instead.
 */
@Composable
fun PlainChatCard(card: JsonObject, slots: List<String>, modifier: Modifier) {
  val type = (card["type"] as? JsonPrimitive)?.content ?: "card"
  Card(modifier.semantics { contentDescription = "$type card for ${slots.joinToString()}" }) {
    Text(
      slots.joinToString().ifEmpty { type },
      Modifier.padding(12.dp),
      style = MaterialTheme.typography.bodyMedium,
    )
  }
}
