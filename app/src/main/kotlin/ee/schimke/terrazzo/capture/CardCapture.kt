package ee.schimke.terrazzo.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.LocalHaImageStack
import ee.schimke.terrazzo.core.capture.CaptureEvent
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import ee.schimke.terrazzo.core.capture.CardLook
import ee.schimke.terrazzo.core.capture.SessionRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What a dashboard card's slot reports to the running session capture. */
internal class CardCapture(val modifier: Modifier, val onDocument: ((ByteArray) -> Unit)?) {
  companion object {
    val None = CardCapture(Modifier, null)
  }
}

/**
 * [card]'s slot in the running capture: its documents, the states it draws, where it is touched and
 * the pictures it already shows. [CardCapture.None] while no capture runs, which costs one state
 * read. Starting one recomposes every slot on screen, so each reports what it is showing then.
 */
@Composable
internal fun rememberCardCapture(
  card: CardConfig,
  snapshot: HaSnapshot,
  source: String,
  bindings: Boolean,
  style: String,
  dark: Boolean,
  cardStyle: String,
  designId: String?,
  designVariant: String?,
  fallback: String?,
  designs: () -> List<SessionRecorder.Design>,
): CardCapture {
  val active by SessionCaptures.active.collectAsStateWithLifecycle()
  val recorder = active ?: return CardCapture.None
  val slot = remember(card) { SessionCaptures.slot(CaptureSurfaces.DASHBOARD, card) }
  val entities = remember(card, snapshot) { SessionCaptures.entities(card, snapshot) }
  val density = LocalDensity.current
  val configuration = LocalConfiguration.current
  var size by remember(slot) { mutableStateOf(IntSize.Zero) }

  val images = LocalHaImageStack.current
  val pictures = remember(card, snapshot) { SessionCaptures.pictureUrls(card, snapshot) }
  LaunchedEffect(recorder, pictures) {
    // Loaded before the capture began, so nothing will load them again: ask, mostly from memory.
    pictures.filter(recorder::wantsImage).forEach { images?.resolve(it) }
  }

  val touches =
    if (remember(card) { SessionCaptures.touchesAreSecret(card) }) Modifier
    else
      Modifier.pointerInput(recorder, slot) {
        awaitPointerEventScope {
          while (true) {
            // Seen before the player takes them, and left for it.
            for (change in awaitPointerEvent(PointerEventPass.Initial).changes) {
              val phase =
                when {
                  change.changedToDownIgnoreConsumed() -> CaptureEvent.Touch.DOWN
                  change.changedToUpIgnoreConsumed() -> CaptureEvent.Touch.UP
                  else -> continue
                }
              recorder.touch(
                slot,
                phase,
                change.position.x.toDp().value,
                change.position.y.toDp().value,
              )
            }
          }
        }
      }
  val onDocument: ((ByteArray) -> Unit)? =
    if (size == IntSize.Zero) null
    else
      { bytes ->
        val held = designs()
        recorder.card(
          slot = slot,
          surface = CaptureSurfaces.DASHBOARD,
          card = card,
          entities = entities,
          snapshot = snapshot,
          document = bytes,
          source = source,
          look =
            CardLook(
              widthDp = with(density) { size.width.toDp().value.toInt() },
              heightDp = with(density) { size.height.toDp().value.toInt() },
              densityDpi = configuration.densityDpi,
              fontScale = density.fontScale,
              dark = dark,
              style = style,
              cardStyle = cardStyle,
            ),
          bindings = bindings,
          designId = designId,
          designVariant = designVariant,
          designs = held,
          shared = SessionCaptures.sharedEntities(held.map { it.bytes } + bytes),
          fallback = fallback,
        )
      }
  return CardCapture(touches.onSizeChanged { size = it }, onDocument)
}

/** Over the app while a capture runs, whoever started it: says so, and stops it. */
@Composable
fun SessionCaptureMark() {
  val active by SessionCaptures.active.collectAsStateWithLifecycle()
  if (active == null) return
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  Box(
    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
    contentAlignment = Alignment.BottomStart,
  ) {
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.errorContainer,
      contentColor = MaterialTheme.colorScheme.onErrorContainer,
      shadowElevation = 4.dp,
    ) {
      Row(
        Modifier.padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
        Text("Recording session", style = MaterialTheme.typography.labelLarge)
        TextButton(
          onClick = {
            scope.launch(Dispatchers.IO) { runCatching { SessionCaptures.stop(context) } }
          },
        ) {
          Text("Stop")
        }
      }
    }
  }
}
