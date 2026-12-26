package ee.schimke.terrazzo.shared

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Talking, in place of the message box: whose turn it is, the words as they are heard, and one big
 * button that moves with the voice. It interrupts a reply being read; beside it are typing instead
 * and stopping. The thread stays above it, so the reply and its cards are there to see.
 */
@Composable
internal fun VoicePanel(voice: VoiceConversation, onTalk: () -> Unit, onType: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Surface(
    color = colors.surfaceContainerHigh,
    shape = MaterialTheme.shapes.extraLarge,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        when (voice.phase) {
          VoicePhase.Listening ->
            if (voice.transcribing) "Working out what you said…" else "Listening…"
          VoicePhase.Thinking -> workingText(rememberSecondsWaited(), short = true)
          VoicePhase.Speaking -> "Tap to interrupt"
          VoicePhase.Off -> ""
        },
        style = MaterialTheme.typography.labelLarge,
        color = colors.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
      )
      if (voice.heard.isNotBlank() && voice.phase != VoicePhase.Speaking)
        Text(
          voice.heard,
          style = MaterialTheme.typography.titleLarge,
          textAlign = TextAlign.Center,
          maxLines = 3,
          // The newest words are the ones being checked.
          overflow = TextOverflow.StartEllipsis,
          modifier = Modifier.padding(horizontal = 12.dp),
        )
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onType) {
          Icon(Icons.Filled.Keyboard, contentDescription = "Type instead")
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { VoiceButton(voice, onTalk) }
        IconButton(onClick = voice::stop) {
          Icon(Icons.Filled.Close, contentDescription = "Stop talking")
        }
      }
    }
  }
}

/**
 * The disc that listens: it swells with the voice, turns while thinking and beats while speaking.
 */
@Composable
private fun VoiceButton(voice: VoiceConversation, onTalk: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val phase = voice.phase
  val level by animateFloatAsState(voice.level, spring(stiffness = 600f), label = "voice level")
  val speaking = phase == VoicePhase.Speaking
  Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
    when {
      phase == VoicePhase.Thinking || voice.transcribing -> Turning(colors.primary)
      speaking -> Beating(colors.tertiary)
      else ->
        Canvas(Modifier.fillMaxSize()) {
          val disc = DISC.toPx() / 2
          val room = size.minDimension / 2 - disc
          // Always a little halo, so a microphone that hears nothing still looks open.
          drawCircle(colors.primary.copy(alpha = 0.12f), disc + room * (0.35f + 0.65f * level))
          drawCircle(colors.primary.copy(alpha = 0.22f), disc + room * (0.12f + 0.5f * level))
        }
    }
    Surface(
      onClick = onTalk,
      enabled = speaking,
      shape = CircleShape,
      color = if (speaking) colors.tertiary else colors.primary,
      contentColor = if (speaking) colors.onTertiary else colors.onPrimary,
      modifier = Modifier.size(DISC),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          if (speaking) Icons.Filled.GraphicEq else Icons.Filled.Mic,
          contentDescription = if (speaking) "Interrupt and talk" else null,
          modifier = Modifier.size(28.dp),
        )
      }
    }
  }
}

@Composable
private fun Turning(color: Color) {
  val turn by
    rememberInfiniteTransition(label = "thinking")
      .animateFloat(
        0f,
        360f,
        infiniteRepeatable(tween(1_400, easing = LinearEasing)),
        label = "turn",
      )
  Canvas(Modifier.fillMaxSize()) {
    val width = 3.dp.toPx()
    val across = DISC.toPx() + 16.dp.toPx()
    val at = androidx.compose.ui.geometry.Offset(center.x - across / 2, center.y - across / 2)
    drawCircle(color.copy(alpha = 0.16f), across / 2, style = Stroke(width))
    drawArc(
      color,
      startAngle = turn,
      sweepAngle = 90f,
      useCenter = false,
      topLeft = at,
      size = Size(across, across),
      style = Stroke(width, cap = StrokeCap.Round),
    )
  }
}

@Composable
private fun Beating(color: Color) {
  val beat by
    rememberInfiniteTransition(label = "speaking")
      .animateFloat(
        0.15f,
        0.75f,
        infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "beat",
      )
  Canvas(Modifier.fillMaxSize()) {
    val disc = DISC.toPx() / 2
    drawCircle(color.copy(alpha = 0.18f), disc + (size.minDimension / 2 - disc) * beat)
  }
}

private val DISC = 64.dp
