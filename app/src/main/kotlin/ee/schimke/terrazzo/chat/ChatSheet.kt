package ee.schimke.terrazzo.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** How the sheet is resized from inside it. */
@Stable internal class ChatSheetScope(val resize: (full: Boolean) -> Unit, val close: () -> Unit)

/**
 * A half-height window from the bottom of the screen, over whatever was there. Its handle drags it
 * to full height or away. Unlike a modal bottom sheet it is as tall as what shows, so the message
 * field at its foot is always on screen, also over the keyboard.
 */
@Composable
internal fun ChatSheet(onClosed: () -> Unit, content: @Composable ChatSheetScope.() -> Unit) {
  val scope = rememberCoroutineScope()
  // The part of the window the sheet covers, 0 while away.
  val shown = remember { Animatable(0f) }
  // Half of a phone on its side has no room for a reply above the message box.
  val short =
    with(LocalDensity.current) {
      LocalWindowInfo.current.containerSize.height.toDp() < SHORT_WINDOW
    }
  var expanded by rememberSaveable { mutableStateOf(short) }
  var closing by remember { mutableStateOf(false) }
  fun settle(full: Boolean) {
    expanded = full
    scope.launch { shown.animateTo(if (full) FULL else HALF) }
  }
  fun close() {
    if (closing) return
    closing = true
    scope.launch {
      shown.animateTo(0f)
      onClosed()
    }
  }
  LaunchedEffect(Unit) { shown.animateTo(if (expanded) FULL else HALF) }
  BackHandler { close() }
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val windowHeight = maxHeight
    val window = constraints.maxHeight.toFloat().coerceAtLeast(1f)
    val scrim = (shown.value / HALF).coerceIn(0f, 1f) * SCRIM_ALPHA
    Box(
      Modifier.fillMaxSize()
        .background(Color.Black.copy(alpha = scrim))
        .clickable(remember { MutableInteractionSource() }, indication = null) { close() }
        .clearAndSetSemantics {},
    )
    // The keyboard takes its room from below, so the sheet keeps its height above it while it fits.
    Box(
      Modifier.fillMaxSize().statusBarsPadding().imePadding(),
      contentAlignment = Alignment.BottomCenter,
    ) {
      Surface(
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().height(windowHeight * shown.value),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
      ) {
        Column {
          Box(
            Modifier.fillMaxWidth()
              .height(32.dp)
              .draggable(
                rememberDraggableState { dy ->
                  scope.launch { shown.snapTo((shown.value - dy / window).coerceIn(0f, FULL)) }
                },
                Orientation.Vertical,
                onDragStopped = { velocity ->
                  when {
                    velocity > FLING && !expanded || shown.value < HALF * 0.6f -> close()
                    velocity < -FLING -> settle(true)
                    velocity > FLING -> settle(false)
                    else -> settle(shown.value > (HALF + FULL) / 2)
                  }
                },
              )
              .clickable(role = Role.Button) { settle(!expanded) }
              .semantics {
                contentDescription =
                  if (expanded) "Make the chat smaller" else "Make the chat taller"
              },
            contentAlignment = Alignment.Center,
          ) {
            Box(
              Modifier.size(width = 32.dp, height = 4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
            )
          }
          Box(Modifier.weight(1f).navigationBarsPadding()) {
            remember { ChatSheetScope(resize = ::settle, close = ::close) }.content()
          }
        }
      }
    }
  }
}

private val SHORT_WINDOW = 480.dp
private const val HALF = 0.55f
private const val FULL = 1f
private const val SCRIM_ALPHA = 0.32f

/** Pixels a second: a flick rather than a slow drag. */
private const val FLING = 1200f
