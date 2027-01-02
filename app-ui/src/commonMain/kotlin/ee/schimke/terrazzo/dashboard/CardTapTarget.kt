package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDetails
import ee.schimke.ha.rc.CardTap
import ee.schimke.ha.rc.cardTap
import ee.schimke.ha.rc.components.HaAction

/** How a card's host takes the taps its drawing doesn't ([rememberCardTap]). */
class CardTapTarget
internal constructor(
  /** Goes on the box around the card's drawing. */
  val modifier: Modifier,
  private val interactions: MutableInteractionSource?,
) {
  /** Shows the press over the card, last in the box. */
  @Composable
  fun BoxScope.Ripple() {
    if (interactions != null)
      Box(Modifier.matchParentSize().clip(CardCorners).indication(interactions, ripple()))
  }

  companion object {
    val None = CardTapTarget(Modifier, null)
  }
}

/**
 * What a tap on [card] does where its drawing has nothing to press: its `tap_action` through
 * [onRun], else [onShow] with every entity it draws ([cardTap]). A control in the drawing takes its
 * own taps first, so this hears only the rest. Null for either makes those taps do nothing.
 */
@Composable
fun rememberCardTap(
  card: CardConfig,
  snapshot: HaSnapshot,
  onRun: ((HaAction) -> Unit)?,
  onShow: ((CardDetails) -> Unit)?,
): CardTapTarget {
  val run by rememberUpdatedState(onRun)
  val show by rememberUpdatedState(onShow)
  // Which entities there are can change with the states (a conditional card), so look each time.
  val tap by
    rememberUpdatedState(
      if (onRun == null && onShow == null) null
      else remember(card, snapshot) { cardTap(card, snapshot) },
    )
  val label =
    when (val now = tap) {
      null -> return CardTapTarget.None
      is CardTap.Run -> if (onRun == null) return CardTapTarget.None else now.action.label()
      is CardTap.Show -> if (onShow == null) return CardTapTarget.None else "Show history"
    }
  // Named for what it opens: the card's own text and buttons are read out as themselves.
  val name = (tap as? CardTap.Show)?.let { "${it.details.title}: show history" } ?: label
  val interactions = remember { MutableInteractionSource() }
  val onTap = remember {
    {
      when (val now = tap) {
        null -> Unit
        is CardTap.Run -> run?.invoke(now.action)
        is CardTap.Show -> show?.invoke(now.details)
      }
      Unit
    }
  }
  return remember(card.type, label, name) {
    if (card.type in DRAWS_OWN_BUTTON)
      // Its drawing is a button already: a second one around it would be read out twice.
      CardTapTarget(Modifier.pointerInput(Unit) { detectTapGestures { onTap() } }, null)
    else CardTapTarget(Modifier.cardTap(name, label, interactions, onTap), interactions)
  }
}

/**
 * `clickable` without its merging: that makes one button of everything inside, so a row's switch
 * would be read out twice, once as the card.
 */
private fun Modifier.cardTap(
  name: String,
  label: String,
  interactions: MutableInteractionSource,
  onTap: () -> Unit,
): Modifier = semantics {
  contentDescription = name
  onClick(label) {
    onTap()
    true
  }
}
  .onKeyEvent { event ->
    val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
    if (enter && event.type == KeyEventType.KeyUp) onTap()
    enter
  }
  .focusable(interactionSource = interactions)
  .pointerInput(Unit) {
    detectTapGestures(
      onPress = { at ->
        val press = PressInteraction.Press(at)
        interactions.emit(press)
        interactions.emit(
          if (tryAwaitRelease()) PressInteraction.Release(press)
          else PressInteraction.Cancel(press),
        )
      },
      onTap = { onTap() },
    )
  }

private fun HaAction.label(): String =
  when (this) {
    is HaAction.MoreInfo -> "Show details"
    is HaAction.Navigate,
    is HaAction.Url -> "Open"
    is HaAction.Toggle -> "Toggle"
    else -> "Run action"
  }

private val DRAWS_OWN_BUTTON =
  setOf(CardTypes.TILE, CardTypes.BUTTON, CardTypes.ENTITY, CardTypes.GAUGE)

private val CardCorners = RoundedCornerShape(12.dp)
