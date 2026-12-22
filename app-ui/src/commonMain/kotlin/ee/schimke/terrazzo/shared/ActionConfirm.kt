package ee.schimke.terrazzo.shared

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.withConfirmation
import ee.schimke.ha.rc.parseActionConfirmation
import kotlinx.serialization.json.JsonObject

/** A tap's `confirmation:`, asked before it runs: [onAnswer] gets the yes or no. */
@Composable
fun ActionConfirmDialog(confirmation: ActionConfirmation, onAnswer: (Boolean) -> Unit) {
  AlertDialog(
    onDismissRequest = { onAnswer(false) },
    text = { Text(confirmation.question) },
    confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text("Yes") } },
    dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Cancel") } },
  )
}

/**
 * The writes of one [card] on the page, each asked about first when the dashboard says so: the
 * action's own `confirmation:` (a row's), else the card's `tap_action`'s, as the Lovelace card asks
 * for every control of its design. One without either goes straight to the host.
 *
 * A write that was asked about reaches [onAction] with its confirmation still in the payload, which
 * tells a host with questions of its own ([ChatCards]) that this one has been answered.
 */
@Stable
internal class ConfirmedWrites(
  card: CardConfig,
  private val onAction: (String) -> Unit,
  private val onToggle: (String) -> Unit,
  private val onService: (String, String, JsonObject) -> Unit,
) {
  private val confirmation = parseActionConfirmation(card.raw["tap_action"] as? JsonObject)

  private var asked by mutableStateOf<Pair<ActionConfirmation, String>?>(null)

  fun action(payload: String) {
    val action = chatCardAction(payload)
    val own = action?.confirmation
    when {
      own != null -> asked = own to payload
      confirmation == null -> onAction(payload)
      action != null -> ask(action)
      else -> asked = confirmation to payload
    }
  }

  fun toggle(entityId: String) {
    if (confirmation == null) onToggle(entityId) else ask(HaAction.Toggle(entityId))
  }

  fun service(domain: String, service: String, data: JsonObject) {
    if (confirmation == null) onService(domain, service, data)
    else ask(HaAction.CallService(domain, service, serviceData = data))
  }

  private fun ask(action: HaAction) {
    asked = confirmation?.let { it to cardActionPayload(action.withConfirmation(it)) }
  }

  /** The question a write waits on, while one does. */
  @Composable
  fun Prompt() {
    val (confirmation, payload) = asked ?: return
    ActionConfirmDialog(confirmation) { yes ->
      asked = null
      if (yes) onAction(payload)
    }
  }
}
