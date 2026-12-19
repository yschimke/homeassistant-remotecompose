@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import ee.schimke.composeai.rccreation.compose.action.valueChangeAction
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteCornerRadius
import ee.schimke.composeai.rccreation.compose.layout.RemoteDrawScope
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteSize
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.contentDescription
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.onTouchDown
import ee.schimke.composeai.rccreation.compose.modifier.onTouchUp
import ee.schimke.composeai.rccreation.compose.modifier.semantics
import ee.schimke.composeai.rccreation.compose.state.MutableRemoteInt
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemotePaint
import ee.schimke.composeai.rccreation.compose.state.RemotePaintingStyle
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.lerp
import ee.schimke.composeai.rccreation.compose.state.max
import ee.schimke.composeai.rccreation.compose.state.min
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.selectIfGt
import ee.schimke.rc.m3.RcM3SliderColors
import ee.schimke.rc.m3.RcPress
import ee.schimke.rc.m3.drawM3Slider
import ee.schimke.rc.m3.rcAmbient
import ee.schimke.rc.m3.rememberRcPress

/**
 * What a [RemoteHaSlider] shows and sends.
 *
 * [action] is the release's [HaAction.SetValue] as drawn: its `ticks` is where the slider rests now
 * ([HaAction.SetValue.from]). [label] names the value for a screen reader ("Brightness", or empty
 * where the card already names it); the value is shown as `min + ticks × step` with [decimals]
 * places and [unit] ("62 %"). An [available] false slider (its entity is offline) draws muted and
 * doesn't drag.
 */
data class HaSliderSpec(
  val action: HaAction.SetValue,
  val label: String,
  val unit: String = "",
  val decimals: Int = 0,
  val available: Boolean = true,
)

/**
 * HA's `ha-control-slider`: a rounded track filled from its start to the value in the tile's
 * [accent], with the value in a bubble riding the fill's edge.
 *
 * Dragging moves the fill and the value with the finger, all inside the document; releasing sends
 * the new value once ([HaAction.SetValue]). The drag is relative, so touching the slider never
 * moves it: only sliding does, and a tap sends the unchanged value, which no host runs.
 *
 * Under a [locked][HaControlLock] card the fill is muted grey (the card's badge shows the lock), a
 * drag doesn't move it, and a touch shows the card's unlock strip. Read-only (a Wear widget, or a
 * player with no drag: [touchControlsSupported]) it draws the value alone, in its usual colours.
 *
 * The value is the one the card was drawn with: a slider card re-encodes when its entity changes (a
 * tile's features are baked, see `TileContent.bakes`), so a release that lands is drawn from the
 * new state rather than animated from the old.
 */
@Composable
@RemoteComposable
fun RemoteHaSlider(
  spec: HaSliderSpec,
  accent: RemoteColor,
  heightDp: Int = TileFeatureHeightDp,
  subject: String = "",
  modifier: RemoteModifier = RemoteModifier,
) {
  val theme = haTheme()
  val action = spec.action
  val lock = haControlLock()
  val interactive =
    touchControlsSupported && spec.available && action.maxTicks > 0 && (lock?.canUnlock ?: true)
  val maxTicks = action.maxTicks.coerceAtLeast(1)
  val muted = theme.secondaryText.copy(alpha = theme.secondaryText.alpha * 0.45f.rf)
  val fill: RemoteColor =
    when {
      !spec.available -> muted
      lock != null -> lock.color(accent, muted)
      else -> accent
    }
  val spokenLabel = listOf(subject, spec.label).filter { it.isNotEmpty() }.joinToString(", ")
  // M3 Expressive draws its own slider: tracks either side of a handle that narrows while held.
  val expressive = haLayouts().slider == HaSliderStyle.SplitTrack
  val press = if (expressive && interactive) rememberRcPress(haMotion()) else RcPress.None

  val ticks: RemoteFloat
  val canvasModifier: RemoteModifier
  val define: (RemoteDrawScope.() -> Unit)?
  if (interactive) {
    val touchSlot = ReservedId("slider")
    val payloadSlot = ReservedId("slider-payload")
    ticks = reservedFloat(touchSlot)
    val (release, definePayload) =
      sliderRemoteAction(action, ticks.toPaddedRemoteString(1), payloadSlot)
    // A touch-down handler makes the canvas the component that takes the touch, so its release
    // runs; on a locked card it also shows the unlock strip.
    val down = lock?.touched ?: valueChangeAction(remember { MutableRemoteInt(0) }, 1.ri)
    // The press rides beside the drag's own touch handlers, as handlers of its own: this canvas
    // already takes touch down and up.
    canvasModifier =
      RemoteModifier.fillMaxSize().onTouchDown(down).onTouchUp(release).then(press.modifier)
    define = {
      defineTouch(
        touchSlot,
        initial = action.from.toFloat(),
        min = 0f,
        max = maxTicks.toFloat(),
        unitsPerPx = maxTicks.toFloat().rf / max(width, 1f),
        gate = lock?.unlocked,
        stopAtEnds = false,
      )
      definePayload()
    }
  } else {
    ticks = action.from.toFloat().rf
    canvasModifier = RemoteModifier.fillMaxSize()
    define = null
  }
  val fraction = ticks / maxTicks.toFloat().rf
  val shown: RemoteFloat = action.min.toFloat().rf + ticks * action.step.toFloat().rf
  val valueText: RemoteString =
    shown.toDecimalRemoteString(spec.decimals) + (if (spec.unit.isEmpty()) "" else " ${spec.unit}")

  val valueColor =
    when {
      !spec.available -> theme.secondaryText
      lock != null -> lock.color(theme.primaryText, theme.secondaryText)
      else -> theme.primaryText
    }
  if (expressive) {
    val ambient = rcAmbient()
    RemoteBox(
      modifier =
        modifier.fillMaxWidth().height(heightDp.rdp).semantics {
          contentDescription = spokenLabel.rs
        },
    ) {
      RemoteCanvas(modifier = canvasModifier) {
        define?.invoke(this)
        val layout =
          drawM3Slider(
            fraction,
            press.fraction,
            RcM3SliderColors(
              active = fill,
              // The same tint as HA's track, mixed onto the card so it is opaque: a track drawn
              // in pieces shows no overlap.
              inactive = lerp(theme.cardBackground, theme.secondaryText, 0.18f.rf),
            ),
            ambient,
          )
        // The value sits in the inactive track while it has room, then in the active one on a
        // pill in the card's colour, so it reads on any accent.
        val room = height * BubbleWidthPerHeight.rf
        val inInactive = selectIfGt(width - layout.inactiveStart, room, 1f.rf, 0f.rf)
        val pillHeight = layout.trackHeight * 0.8f.rf
        val pillWidth = room * 0.75f.rf
        // On a narrow slider neither track may have room: keep the value inside the slider.
        val x =
          min(
            max(
              layout.activeEnd / 2f.rf +
                ((layout.inactiveStart + width) / 2f.rf - layout.activeEnd / 2f.rf) * inInactive,
              pillWidth / 2f.rf,
            ),
            width - pillWidth / 2f.rf,
          )
        drawRoundRect(
          RemotePaint { style = RemotePaintingStyle.Fill }
            .apply {
              color =
                theme.cardBackground.copy(alpha = theme.cardBackground.alpha * (1f.rf - inInactive))
            },
          RemoteOffset(x - pillWidth / 2f.rf, layout.middle - pillHeight / 2f.rf),
          RemoteSize(pillWidth, pillHeight),
          RemoteCornerRadius(pillHeight / 2f.rf, pillHeight / 2f.rf),
        )
        drawAnchoredText(
          valueText,
          x,
          layout.middle,
          RemotePaint {
            style = RemotePaintingStyle.Fill
            textSize = HaType.Body.toPx()
          }
            .apply { color = valueColor },
        )
      }
    }
    return
  }

  RemoteBox(
    modifier =
      modifier
        .fillMaxWidth()
        .height(heightDp.rdp)
        .clip(haControlShape(SliderCornerDp))
        .background(sliderTrack(theme.secondaryText))
        .semantics { contentDescription = spokenLabel.rs },
  ) {
    RemoteCanvas(modifier = canvasModifier) {
      define?.invoke(this)
      val edge = width * fraction
      drawRect(
        RemotePaint { style = RemotePaintingStyle.Fill }.apply { color = fill },
        RemoteOffset(0f.rf, 0f.rf),
        RemoteSize(edge, height),
      )
      // The value rides the fill's edge in a bubble in the card's colour: under the finger while it
      // drags, and readable on any fill. Kept inside the track at either end.
      val inset = height * 0.12f.rf
      val bubbleHeight = height - inset * 2f.rf
      val bubbleWidth = height * BubbleWidthPerHeight.rf
      val half = bubbleWidth / 2f.rf
      val centre = min(max(edge, inset + half), width - inset - half)
      drawRoundRect(
        RemotePaint { style = RemotePaintingStyle.Fill }.apply { color = theme.cardBackground },
        RemoteOffset(centre - half, inset),
        RemoteSize(bubbleWidth, bubbleHeight),
        RemoteCornerRadius(bubbleHeight / 2f.rf, bubbleHeight / 2f.rf),
      )
      drawAnchoredText(
        valueText,
        centre,
        height / 2f.rf,
        RemotePaint {
          style = RemotePaintingStyle.Fill
          // The value reads as a row's state does: the type scale's body role.
          textSize = HaType.Body.toPx()
        }
          .apply { color = valueColor },
      )
    }
  }
}

/**
 * The value bubble's width, in track heights: room for `100 %` or `22.5 °C` at the text size the
 * bubble draws.
 */
private const val BubbleWidthPerHeight = 2.2f

/** HA's `--feature-border-radius` (12px), as the other tile features. */
private const val SliderCornerDp = 12

/** HA's control track: the disabled colour softened, as `featureTrack` in the tile features. */
private fun sliderTrack(secondary: RemoteColor): RemoteColor =
  secondary.copy(alpha = secondary.alpha * 0.18f.rf)
