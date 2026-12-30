package ee.schimke.terrazzo.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.terrazzo.LocalTerrazzoGraph

/** Says why one of [cameras] shows stills instead of its live video. Nothing while all is well. */
@Composable
internal fun LiveVideoProblem(cameras: Set<String>, modifier: Modifier = Modifier) {
  val videos = LocalLiveVideos.current ?: return
  val problems by videos.problems.collectAsStateWithLifecycle()
  val problem = cameras.firstNotNullOfOrNull(problems::get) ?: return
  val guard = LocalTerrazzoGraph.current.videoCrashGuard
  LiveVideoProblemNote(problem, onTryAgain = guard::allow, modifier)
}

@Composable
internal fun LiveVideoProblemNote(
  problem: VideoStatus,
  onTryAgain: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val crashed = problem == VideoStatus.Crashed
  val reason = (problem as? VideoStatus.Failed)?.reason
  Row(
    modifier
      .padding(8.dp)
      .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
      .padding(start = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      when {
        crashed -> "Live video crashed the app, so it's off"
        reason != null -> "Live video isn't playing: $reason"
        else -> "Live video isn't playing"
      },
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
      style = MaterialTheme.typography.labelMedium,
      color = Color.White,
      modifier = Modifier.weight(1f, fill = false).padding(end = 12.dp).padding(vertical = 6.dp),
    )
    if (crashed) {
      Text(
        "Try again",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier =
          Modifier.clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onTryAgain)
            .defaultMinSize(minHeight = 48.dp)
            .wrapContentHeight(Alignment.CenterVertically)
            .padding(horizontal = 12.dp),
      )
    }
  }
}
