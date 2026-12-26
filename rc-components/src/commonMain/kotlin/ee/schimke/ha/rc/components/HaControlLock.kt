@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import ee.schimke.composeai.rccreation.compose.action.RemoteAction
import ee.schimke.composeai.rccreation.compose.action.valueChangeAction
import ee.schimke.composeai.rccreation.compose.capture.toRemoteImageVector
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteCornerRadius
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteSize
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.border
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.onTouchDown
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.modifier.visibility
import ee.schimke.composeai.rccreation.compose.state.MutableRemoteInt
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteInt
import ee.schimke.composeai.rccreation.compose.state.RemotePaint
import ee.schimke.composeai.rccreation.compose.state.RemotePaintingStyle
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.RemoteStrokeCap
import ee.schimke.composeai.rccreation.compose.state.max
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.toRemoteDp
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.compose.text.RemoteTextAlign
import ee.schimke.composeai.rccreation.foundation.icon.RemoteBasicIcon

/**
 * How a card's controls (its buttons, toggles, steppers and sliders) take a touch on the surface it
 * is drawn for. The host picks one per capture with [ProvideHaControlLockMode]:
 *
 * - [Off]: controls act on a touch. The app's dashboard, which has its own read-only lock (the top
 *   bar's chip), and the watch's full-screen card, which is opened deliberately.
 * - [Locked]: controls start locked, drawn muted with a lock on the card. A touch on one shows the
 *   "Slide to unlock" strip instead of acting; sliding its knob across unlocks every control on the
 *   card until it is drawn again. A card with a slider on a launcher widget, brushed by every swipe
 *   across the home screen, or in the watch's card list.
 * - [ReadOnly]: sliders only show their value, without a touch expression; a host that can't run a
 *   drag (a Wear widget, whose every tap opens the app instead). Taps are left as they are.
 *
 * The lock is inside the document: it needs no host round trip, so it works the same in every
 * player. It is a guard against brushes, not a permission: the host still checks every action
 * ([HighRiskActions] and the read-only mode keep their own rules).
 */
enum class HaControlLockMode {
  Off,
  Locked,
  ReadOnly,
}

/** The capture's control lock mode: see [HaControlLockMode]. */
val LocalHaControlLockMode = staticCompositionLocalOf { HaControlLockMode.Off }

/** Capture [content] with [mode] for its controls. */
@Composable
fun ProvideHaControlLockMode(mode: HaControlLockMode, content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalHaControlLockMode provides mode, content = content)
}

/**
 * One card's lock, from [RemoteHaControlLockFrame].
 *
 * [unlocked] is 1 once the strip's knob has been slid across, else 0: a control multiplies its drag
 * by it and picks its colours, visibilities and payload with it. [touched] tells the frame a locked
 * control was touched, so it shows the strip.
 */
class HaControlLock
internal constructor(val unlocked: RemoteFloat, private val hint: MutableRemoteInt?) {
  /** A visibility that shows while locked: a control's lock glyph. */
  val lockedVisibility: RemoteInt = if (hint == null) Visible else isUnlocked.select(Gone, Visible)

  /** A visibility that shows once unlocked. */
  val unlockedVisibility: RemoteInt = if (hint == null) Gone else isUnlocked.select(Visible, Gone)

  /** The unlock strip's visibility: after a locked touch, until unlocked. */
  internal val stripVisibility: RemoteInt = hint?.let { isUnlocked.select(Gone, it) } ?: Gone

  /**
   * Whether a control on the card follows this lock: set by each one as it composes, read by the
   * frame after the card, so a card with nothing to act on carries no badge.
   */
  internal var hasControls: Boolean = false

  /** Whether [unlocked] can change: false for a read-only capture, which never unlocks. */
  val canUnlock: Boolean
    get() = hint != null

  /** The action that shows the unlock strip; null when there is nothing to unlock. */
  val touched: RemoteAction?
    get() = hint?.let {
      hasControls = true
      valueChangeAction(it, 1.ri)
    }

  /** [unlocked] as a condition. */
  val isUnlocked: ee.schimke.composeai.rccreation.compose.state.RemoteBoolean
    get() = unlocked.isGreaterThanOrEqualTo(0.5f.rf)

  /**
   * [ifUnlocked] while unlocked, else [ifLocked]: a colour that follows the lock. A read-only
   * capture isn't locked, only not draggable: it keeps [ifUnlocked].
   */
  fun color(ifUnlocked: RemoteColor, ifLocked: RemoteColor): RemoteColor =
    if (!canUnlock) ifUnlocked else isUnlocked.select(ifUnlocked, ifLocked)

  /** [ifUnlocked] while unlocked, else [ifLocked]: an action's payload that follows the lock. */
  internal fun select(ifUnlocked: RemoteString, ifLocked: RemoteString): RemoteString =
    if (!canUnlock) ifLocked else isUnlocked.select(ifUnlocked, ifLocked)
}

private val LocalHaControlLock = staticCompositionLocalOf<HaControlLock?> { null }

/**
 * The lock a control in this capture follows: null when controls act on a touch
 * ([HaControlLockMode.Off]); always locked for [HaControlLockMode.ReadOnly].
 */
@Composable
fun haControlLock(): HaControlLock? =
  when (LocalHaControlLockMode.current) {
    HaControlLockMode.Off -> null
    HaControlLockMode.ReadOnly -> ReadOnlyLock
    HaControlLockMode.Locked -> LocalHaControlLock.current
  }

private val ReadOnlyLock by lazy { HaControlLock(0f.rf, hint = null) }

/**
 * A card drawn for [HaControlLockMode.Locked]: [content] with its controls locked, a lock badge in
 * the top corner (open once unlocked), and, after a locked control is touched, the "Slide to
 * unlock" strip across the bottom.
 *
 * The badge and the strip are drawn after [content], as its siblings: call this in a box that fills
 * the card (a widget's surface), so they overlay it without wrapping it in a layout of their own.
 * In any other mode this is [content] alone. A card none of whose parts acts on a touch (a sensor)
 * gets no badge or strip: each control marks the lock as it composes ([HaControlLock.touched]),
 * before the frame draws them.
 */
@Composable
@RemoteComposable
fun RemoteHaControlLockFrame(content: @Composable @RemoteComposable () -> Unit) {
  if (LocalHaControlLockMode.current != HaControlLockMode.Locked) {
    content()
    return
  }
  val knobSlot = ReservedId("unlock-knob")
  val knob = reservedFloat(knobSlot)
  // Unlocked from the moment the knob reaches the end: it is released there or eases there.
  val unlocked = knob.isGreaterThanOrEqualTo(UnlockAt.rf).select(1f.rf, 0f.rf)
  val hint = remember { MutableRemoteInt(0) }
  val lock = HaControlLock(unlocked, hint)
  CompositionLocalProvider(LocalHaControlLock provides lock) { content() }
  if (lock.hasControls) {
    LockBadge(lock)
    UnlockStrip(knobSlot, knob, lock, hint)
  }
}

/** Where along its track the knob unlocks: the end, less a hair for the easing's last frame. */
private const val UnlockAt = 0.97f

/** The badge's size and its inset from the card's corner. */
private const val BadgeDp = 22
private const val BadgeInsetDp = 6

/** How far the lock badge reaches in from the card's top end corner, each way. */
const val HaLockBadgeReachDp: Int = BadgeInsetDp + BadgeDp

/** The strip's height: a finger's width, and Android's 48 dp touch target. */
private const val StripDp = MinTouchTargetDp

/** The badge in the card's top corner: a lock while locked, an open lock in the accent after. */
@Composable
@RemoteComposable
private fun LockBadge(lock: HaControlLock) {
  val theme = haTheme()
  val lockedVisible = lock.lockedVisibility
  val openVisible = lock.unlockedVisibility
  RemoteBox(
    modifier = RemoteModifier.fillMaxSize().padding(BadgeInsetDp.rdp),
    contentAlignment = RemoteAlignment.TopEnd,
  ) {
    RemoteBox(
      modifier =
        RemoteModifier.size(BadgeDp.rdp)
          .clip(haControlShape(BadgeDp / 2, round = true))
          .background(theme.cardBackground)
          .border(1.rdp, theme.divider, haControlShape(BadgeDp / 2, round = true)),
      contentAlignment = RemoteAlignment.Center,
    ) {
      RemoteBasicIcon(
        imageVector = Icons.Filled.Lock.toRemoteImageVector(),
        contentDescription = "Controls locked".rs,
        modifier = RemoteModifier.size(13.rdp).visibility(lockedVisible),
        tint = theme.secondaryText,
      )
      RemoteBasicIcon(
        imageVector = Icons.Filled.LockOpen.toRemoteImageVector(),
        contentDescription = "Controls unlocked".rs,
        modifier = RemoteModifier.size(13.rdp).visibility(openVisible),
        tint = haInk(theme.linkText),
      )
    }
  }
}

/**
 * HA-style slide-to-unlock: a pill across the bottom of the card with a round knob at its start and
 * "Slide to unlock" in its track. Dragging the knob moves it (a relative drag: the knob follows the
 * finger wherever the strip was touched); released past halfway it eases to the end and unlocks,
 * short of that it eases back. Shown once a locked control is touched, gone once unlocked.
 */
@Composable
@RemoteComposable
private fun UnlockStrip(
  knobSlot: ReservedId,
  knob: RemoteFloat,
  lock: HaControlLock,
  hint: MutableRemoteInt,
) {
  val theme = haTheme()
  val accent = haInk(theme.linkText)
  val shown = lock.stripVisibility
  RemoteBox(
    modifier = RemoteModifier.fillMaxSize().padding(HaSpace.M.rdp),
    contentAlignment = RemoteAlignment.BottomCenter,
  ) {
    RemoteBox(
      modifier =
        // Gone at once when it unlocks: one fading out would take the first touch meant for a
        // control
        // under it, such as a tile's slider at the bottom of a widget.
        RemoteModifier.immediateSwap()
          .fillMaxWidth()
          // Hidden, it is also 0 dp tall: a gone component keeps taking the touches in its
          // bounds, which would hold back the card's own controls under it.
          .height(
            (lock.isUnlocked.select(0f.rf, hint.toRemoteFloat()) * StripDp.toFloat()).toRemoteDp(),
          )
          .visibility(shown)
          .clip(haControlShape(StripDp / 2, round = true))
          .background(theme.cardBackground)
          .border(1.rdp, theme.divider, haControlShape(StripDp / 2, round = true)),
      contentAlignment = RemoteAlignment.Center,
    ) {
      RemoteText(
        text = "Slide to unlock".rs,
        color = theme.secondaryText,
        fontSize = HaType.Label,
        fontWeight = RemoteFontWeight.Medium,
        style = haTextStyle(),
        textAlign = RemoteTextAlign.Center,
        maxLines = 1,
        modifier = RemoteModifier.padding(start = StripDp.rdp),
      )
      // Last, so it is on top and takes the touch: the text has no touch handler, but the canvas
      // must be the component that takes the touch-down for its drag to run.
      RemoteCanvas(
        modifier =
          RemoteModifier.fillMaxSize()
            // A touch-down handler makes the strip the component that takes the touch.
            .onTouchDown(valueChangeAction(hint, 1.ri)),
      ) {
        // Sized from the strip's height, so the knob scales with the capture density.
        val inset = height * 0.09f.rf
        val d = height - inset * 2f.rf
        val travel = max(width - d - inset * 2f.rf, 1f)
        defineTouch(
          knobSlot,
          initial = 0f,
          min = 0f,
          max = 1f,
          unitsPerPx = 1f.rf / travel,
          gate = null,
          stopAtEnds = true,
        )
        val x = inset + knob * travel
        // The trail the knob has covered, in a wash of the accent.
        drawRoundRect(
          RemotePaint { style = RemotePaintingStyle.Fill }
            .apply { color = accent.copy(alpha = 0.22f.rf) },
          RemoteOffset(inset, inset),
          RemoteSize(x + d - inset, d),
          RemoteCornerRadius(d / 2f.rf, d / 2f.rf),
        )
        val r = d / 2f.rf
        val cx = x + r
        val cy = inset + r
        drawCircle(
          RemotePaint { style = RemotePaintingStyle.Fill }.apply { color = accent },
          r,
          RemoteOffset(cx, cy),
        )
        // A chevron in the knob: the way to slide.
        val chevron = RemotePaint {
          style = RemotePaintingStyle.Stroke
          strokeWidth = height * 0.06f.rf
          strokeCap = RemoteStrokeCap.Round
        }
          .apply { color = theme.cardBackground }
        val s = r * 0.32f.rf
        drawLine(
          chevron,
          RemoteOffset(cx - s * 0.5f.rf, cy - s),
          RemoteOffset(cx + s * 0.5f.rf, cy),
        )
        drawLine(
          chevron,
          RemoteOffset(cx + s * 0.5f.rf, cy),
          RemoteOffset(cx - s * 0.5f.rf, cy + s),
        )
      }
    }
  }
}

// RemoteCompose component visibility (`Component.Visibility`).
private val Visible = 1.ri
private val Gone = 0.ri
