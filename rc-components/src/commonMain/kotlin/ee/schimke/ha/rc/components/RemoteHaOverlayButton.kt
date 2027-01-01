@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import ee.schimke.composeai.rccreation.compose.action.RemoteAction
import ee.schimke.composeai.rccreation.compose.capture.toRemoteImageVector
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.modifier.visibility
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteDp
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.RemoteTextUnit
import ee.schimke.composeai.rccreation.compose.state.min as rMin
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.foundation.icon.RemoteBasicIcon

/**
 * A control drawn **over a picture**: a glyph and, where the button is big enough, its label, with
 * no fill of its own. The photo shows through; each glyph and label carries its own contrast, a
 * dark halo (the same shape drawn four times, a hair out each way, under the light one), so it
 * reads over a bright sky and a dark doorway alike. The whole [widthDp] × [heightDp] box is the tap
 * target: a caller sizes it to at least 48 dp where its cell allows.
 *
 * [widthDp] and [heightDp] may be live (a size a card works out from its cell), so the glyph and
 * whether the label shows follow them: the label shows from [LabelMinHeightDp] tall and
 * [LabelMinWidthDp] wide, and the glyph takes what is left, up to [MaxGlyphDp].
 *
 * Its tap is [action], unchanged: a design's entity action (`ha.entity_action`) stays one, so the
 * host resolves it against the card's own entity and asks first where that action is high risk
 * (HighRiskActions: a garage door on a launcher widget).
 */
@Composable
fun RemoteHaOverlayButton(
  label: String,
  icon: ImageVector,
  action: RemoteAction?,
  widthDp: RemoteFloat,
  heightDp: RemoteFloat,
  modifier: RemoteModifier = RemoteModifier,
) {
  val labelled =
    heightDp
      .isGreaterThanOrEqualTo(LabelMinHeightDp.rf)
      .and(widthDp.isGreaterThanOrEqualTo(LabelMinWidthDp.rf))
  val labelDp = labelled.select(textHeight(LabelLineDp), 0f.rf)
  val glyphDp = rMin(rMin(widthDp, heightDp - labelDp) * GlyphShare, MaxGlyphDp.rf)
  val clickable = action?.let { modifier.haClickable(it, label.rs) } ?: modifier
  RemoteBox(
    modifier = clickable.size(RemoteDp(widthDp), RemoteDp(heightDp)),
    contentAlignment = RemoteAlignment.Center,
  ) {
    RemoteColumn(
      verticalArrangement = RemoteArrangement.Center,
      horizontalAlignment = RemoteAlignment.CenterHorizontally,
    ) {
      Haloed { tint, start, top ->
        RemoteBasicIcon(
          icon.toRemoteImageVector(),
          null,
          RemoteModifier.padding(start = start, top = top)
            .size(RemoteDp(glyphDp), RemoteDp(glyphDp)),
          tint = tint,
        )
      }
      RemoteBox(
        modifier =
          // Shown or gone, not faded: a layer here would sit inside the card's own.
          RemoteModifier.height(RemoteDp(labelDp)).visibility(labelled.select(1.ri, 0.ri)),
        contentAlignment = RemoteAlignment.Center,
      ) {
        Haloed { tint, start, top ->
          RemoteText(
            text = label.rs,
            modifier = RemoteModifier.padding(start = start, top = top),
            color = tint,
            fontSize = HaType.Caption,
            maxLines = 1,
          )
        }
      }
    }
  }
}

/** [text] drawn **over a picture**, with no fill: light, with [RemoteHaOverlayButton]'s halo. */
@Composable
fun RemoteHaOverlayText(
  text: RemoteString,
  fontSize: RemoteTextUnit,
  modifier: RemoteModifier = RemoteModifier,
) {
  RemoteBox(modifier) {
    Haloed { tint, start, top ->
      RemoteText(
        text = text,
        modifier = RemoteModifier.padding(start = start, top = top),
        color = tint,
        fontSize = fontSize,
        maxLines = 1,
      )
    }
  }
}

/**
 * [content] four times in [OverlayHalo], each nudged [OverlayHaloDp] one way, then once in
 * [OverlayInk] in the middle: a dark rim round a light shape, legible over any picture without a
 * fill behind it.
 */
@Composable
private fun Haloed(
  content: @Composable (tint: RemoteColor, start: RemoteDp, top: RemoteDp) -> Unit,
) {
  RemoteBox(contentAlignment = RemoteAlignment.TopStart) {
    val zero = 0.rdp
    val step = (OverlayHaloDp * 2).rdp
    val one = OverlayHaloDp.rdp
    for ((x, y) in listOf(zero to one, step to one, one to zero, one to step)) {
      content(OverlayHalo.rc, x, y)
    }
    content(OverlayInk.rc, one, one)
  }
}

/**
 * The glyph an overlay button draws for [action] (an entity action's name), when the action says
 * which way it moves: up for `open_cover`, down for `close_cover`, a square for `stop_cover`. Two
 * buttons whose design gives both one icon (a door) then stay apart when their labels don't fit;
 * any other action keeps [fallback].
 */
fun overlayGlyphFor(action: String?, fallback: ImageVector): ImageVector =
  when (action) {
    "open_cover" -> Icons.Filled.KeyboardArrowUp
    "close_cover" -> Icons.Filled.KeyboardArrowDown
    "stop_cover" -> Icons.Filled.Stop
    else -> fallback
  }

/** The light glyph and label. */
private val OverlayInk = Color.White

/** The dark rim under them: black at 60 %. */
private val OverlayHalo = Color(0x99000000.toInt())

private const val OverlayHaloDp = 1f
private const val GlyphShare = 0.6f
private const val MaxGlyphDp = 40f

/** The shortest button that shows its label under its glyph, in dp. */
const val LabelMinHeightDp = 60f

/** The narrowest button that shows its label, in dp. */
const val LabelMinWidthDp = 52f

private const val LabelLineDp = 18f
