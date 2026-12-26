package ee.schimke.terrazzo.shared

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlinx.coroutines.delay

/**
 * The agent at work, where its reply will be: moving dots, and [status] when it says what it is
 * doing. Otherwise the words change as the wait since [since] grows, since a hard request may take
 * minutes and a still "Thinking…" looks stuck.
 */
@Composable
internal fun ChatWorking(status: String? = null, since: TimeMark? = null) {
  val waited = rememberSecondsWaited(since)
  Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Dots()
    Text(
      status ?: workingText(waited),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
  }
}

/** What to say after [waited] seconds; [short] where it stands alone, in a voice chat. */
internal fun workingText(waited: Int, short: Boolean = false): String =
  when {
    waited < 8 -> "Thinking…"
    waited < 30 || short -> "Still working on it…"
    else -> "Still working on it. You can close the chat; the reply will be here."
  }

/** Whole seconds since [since], or since this was first shown. */
@Composable
internal fun rememberSecondsWaited(since: TimeMark? = null): Int {
  var seconds by
    remember(since) { mutableIntStateOf(since?.elapsedNow()?.inWholeSeconds?.toInt() ?: 0) }
  LaunchedEffect(since) {
    while (true) {
      delay(1.seconds)
      seconds++
    }
  }
  return seconds
}

@Composable
private fun Dots() {
  val transition = rememberInfiniteTransition(label = "working")
  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    repeat(3) { i ->
      val lit =
        transition.animateFloat(
          0.25f,
          1f,
          infiniteRepeatable(tween(500), RepeatMode.Reverse, StartOffset(i * 160)),
          label = "dot $i",
        )
      Box(
        Modifier.size(7.dp)
          .graphicsLayer { alpha = lit.value }
          .background(MaterialTheme.colorScheme.primary, CircleShape),
      )
    }
  }
}
