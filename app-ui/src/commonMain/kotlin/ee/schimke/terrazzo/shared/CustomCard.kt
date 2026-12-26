package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ee.schimke.composeai.rcplayer.runtime.RcHostActionValue
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.ha.client.customcards.CustomCardDesign
import ee.schimke.ha.client.customcards.CustomCardView
import ee.schimke.ha.client.customcards.CustomCardWriting
import ee.schimke.ha.client.customcards.CustomCards
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.SystemHaClock
import ee.schimke.ha.rc.components.HA_ACTION_NAME
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.decodeHaAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * [card], a custom card no converter draws: the design of it the person approved ([draw]), or
 * [plain], what it always showed, with the offer to look at a design when this home has made one
 * (docs/architecture/card-adapters.md).
 *
 * Nothing changes on the dashboard until they have seen the design ([sample], whose taps do
 * nothing) and said to use it. Without [offers] (a draft, a card in the chat) an approved design is
 * drawn and none is offered.
 */
@Composable
fun CustomCard(
  card: CardConfig,
  dark: Boolean,
  cards: CustomCards,
  offers: Boolean,
  modifier: Modifier = Modifier,
  /** Offers the way back from an approved design under it. */
  customizing: Boolean = false,
  draw: @Composable (CustomCardDesign) -> Unit,
  sample: @Composable (CustomCardDesign) -> Unit,
  plain: @Composable () -> Unit,
) {
  remember(cards, card, dark) { cards.restore(card, dark) }
  LaunchedEffect(cards, card, dark) { cards.follow(card, dark) }
  val state by cards.state.collectAsState()
  val view = remember(state, card, dark) { cards.view(state, card, dark) }
  val offered =
    when (view) {
      CustomCardView.Plain -> null
      is CustomCardView.Offered -> view.design
      is CustomCardView.Approved -> view.newer
    }
  val writing = state.writing[card.type]
  var previewing by remember(card) { mutableStateOf<CustomCardDesign?>(null) }
  var asking by remember(card) { mutableStateOf(false) }
  Column(modifier) {
    if (view is CustomCardView.Approved) draw(view.design) else plain()
    if (offers)
      when {
        writing is CustomCardWriting.Working ->
          CustomCardNote(
            listOfNotNull("Working out how to draw this card", writing.step).joinToString(". "),
          )
        offered != null ->
          CustomCardNote(
            if (view is CustomCardView.Approved) "There's a new design for this card"
            else "Terrazzo can draw this card",
            "Preview",
          ) {
            previewing = offered
          }
        view is CustomCardView.Plain && writing is CustomCardWriting.Failed ->
          CustomCardNote(
            writing.reason ?: "Home Assistant couldn't start on this card.",
            "Try again",
          ) {
            asking = true
          }
        view is CustomCardView.Plain && writing != null ->
          CustomCardNote("Terrazzo can't draw this card yet", "Ask your AI") { asking = true }
      }
    if (customizing && view is CustomCardView.Approved) CustomCardWithdraw { cards.withdraw(card) }
  }
  val scope = rememberCoroutineScope()
  if (asking)
    CustomCardAsk(
      onAsk = {
        asking = false
        scope.launch { cards.write(card) }
      },
      onDismiss = { asking = false },
    )
  previewing?.let { design ->
    CustomCardPreview(
      design,
      onUse = {
        cards.approve(card, dark, design)
        previewing = null
      },
      onDismiss = { previewing = null },
      onAgain =
        writing?.let {
          {
            previewing = null
            asking = true
          }
        },
    ) {
      sample(design)
    }
  }
}

/** A line under the card about how it is drawn, with an [action] to take. */
@Composable
private fun CustomCardNote(text: String, action: String? = null, onAction: () -> Unit = {}) {
  FlowRow(
    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    itemVerticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text,
      if (action == null) Modifier.padding(vertical = 14.dp) else Modifier,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (action != null) TextButton(onClick = onAction) { Text(action) }
  }
}

/** What asking the home's AI for a design means, before it is asked. */
@Composable
private fun CustomCardAsk(onAsk: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Ask your AI to draw this card?") },
    text = {
      Text(
        "The AI set up in Home Assistant reads this card's code and finds out what kind of data " +
          "it uses. It isn't told your devices' names or values. It takes a few minutes and " +
          "uses your AI provider's credit.\n\n" +
          "Your dashboard stays as it is until you have seen the design and chosen to use it.",
        Modifier.verticalScroll(rememberScrollState()),
      )
    },
    confirmButton = { Button(onClick = onAsk) { Text("Ask your AI") } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
  )
}

@Composable
private fun CustomCardWithdraw(onWithdraw: suspend () -> Unit) {
  val scope = rememberCoroutineScope()
  var failed by remember { mutableStateOf(false) }
  TextButton(
    onClick = {
      scope.launch {
        failed = false
        try {
          onWithdraw()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          failed = true
        }
      }
    },
  ) {
    Text(if (failed) "Couldn't stop using this design. Try again" else "Stop using this design")
  }
}

@Composable
private fun CustomCardPreview(
  design: CustomCardDesign,
  onUse: suspend () -> Unit,
  onDismiss: () -> Unit,
  onAgain: (() -> Unit)?,
  sample: @Composable () -> Unit,
) {
  Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(
      Modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth(),
      shape = MaterialTheme.shapes.extraLarge,
    ) {
      CustomCardPreviewContent(design, onUse, onDismiss, onAgain, sample)
    }
  }
}

/** The preview's content, apart from its dialog so that a picture of it can be drawn. */
@Composable
fun CustomCardPreviewContent(
  design: CustomCardDesign,
  onUse: suspend () -> Unit,
  onDismiss: () -> Unit,
  /** Has the home's AI draw it anew; null for a design that isn't the AI's. */
  onAgain: (() -> Unit)? = null,
  sample: @Composable () -> Unit,
) {
  val scope = rememberCoroutineScope()
  var saving by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  Column(
    Modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        "Use this design?",
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineSmall,
      )
      Text(
        (if (onAgain == null) "Your Home Assistant made it from the card's own data. "
        else
          "Your AI worked it out from the card's code, so check it against the real card before " +
            "you rely on it. ") +
          "It shows live values here, but taps do nothing until you use it.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth()) { sample() }
    leftOutText(design.leftOut)?.let {
      Text(
        it,
        Modifier.padding(horizontal = 24.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (failed)
      Text(
        "Home Assistant couldn't save your choice. Check the connection and try again.",
        Modifier.padding(horizontal = 24.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
      )
    FlowRow(
      Modifier.fillMaxWidth().padding(horizontal = 24.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
      if (onAgain != null) TextButton(onClick = onAgain) { Text("Draw it again") }
      TextButton(onClick = onDismiss) { Text("Not now") }
      Button(
        enabled = !saving,
        onClick = {
          scope.launch {
            saving = true
            failed = false
            try {
              onUse()
            } catch (e: CancellationException) {
              throw e
            } catch (_: Exception) {
              failed = true
            } finally {
              saving = false
            }
          }
        },
      ) {
        Text("Use this design")
      }
    }
  }
}

/** What an adapter left out, as a sentence: "Not drawn: 2 cameras, 1 link." Null for nothing. */
internal fun leftOutText(leftOut: Map<String, Int>): String? =
  leftOut
    .filterValues { it > 0 }
    .takeIf { it.isNotEmpty() }
    ?.entries
    ?.joinToString(prefix = "Not drawn: ", postfix = ".") { (what, count) -> "$what ($count)" }

/**
 * [design] drawn from [snapshot]. It is played as a design server's is: its document picks which of
 * the card's own taps runs, and never what one does. Without [onAction] no tap runs.
 */
@Composable
internal fun CustomCardDrawing(
  design: CustomCardDesign,
  snapshot: HaSnapshot,
  onMoreInfo: (String) -> Unit,
  onAction: ((String) -> Unit)?,
  /** What to draw when this app's player can't draw the document. */
  fallback: @Composable () -> Unit = {},
) {
  val playback =
    remember(design) {
      runCatching { design.document() }
        .getOrNull()
        ?.takeIf(::canPlayWithCmp)
        ?.let { CardDesignTemplates.playback(design.playback, it) }
    }
  if (playback == null) {
    fallback()
    return
  }
  val values =
    remember(playback, snapshot) {
      playback.bindings(snapshot, SystemHaClock).toNamedValues()
    }
  RemoteComposeCard(
    playback.bytes,
    Modifier.fillMaxWidth(),
    values,
    animateLayoutChanges = false,
  ) { event ->
    if (
      onAction != null && event is RcPlayerEvent.HostNamedAction && event.name == HA_ACTION_NAME
    ) {
      val payload = (event.value as? RcHostActionValue.TextValue)?.value
      when (val action = decodeHaAction(payload)?.let { playback.resolveTap(it, snapshot) }) {
        null,
        HaAction.None -> Unit
        is HaAction.MoreInfo -> onMoreInfo(action.entityId)
        else -> onAction(cardActionPayload(action))
      }
    }
  }
}
