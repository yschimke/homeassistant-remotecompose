package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.AgentEdits
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay

/**
 * The link an agent gives a person to a draft: `https://ha.coo.ee/drafts/<session>#<home>`, from
 * the integration's `edit_sessions.draft_link`. The Android app claims it; anywhere else its page
 * (design-server's `DraftLinks`) goes on to `/terrazzo?draft=<session>` in the home after the `#`.
 */
object DraftLink {
  private val LINK = Regex("(?i:https://ha\\.coo\\.ee)/drafts/([A-Za-z0-9_-]{1,64})/?(?:[?#].*)?")

  /** The edit session [link] opens, or null when it is not one of these links. */
  fun sessionId(link: String?): String? = link?.let(LINK::matchEntire)?.groupValues?.get(1)
}

/**
 * Finds a linked draft in the person's home and hands it to [onFound], waiting out a home that
 * isn't connected yet ([edits] null, or not answering): a link often starts the app. A session Home
 * Assistant doesn't have (or not for this person) is said, with the way back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenDraftLink(
  edits: AgentEdits?,
  sessionId: String,
  onFound: (AgentEditSession) -> Unit,
  onBack: () -> Unit,
) {
  val found by rememberUpdatedState(onFound)
  var problem by remember(edits, sessionId) { mutableStateOf<String?>(null) }
  LaunchedEffect(edits, sessionId) {
    while (edits != null) {
      try {
        found(edits.get(sessionId))
        return@LaunchedEffect
      } catch (e: CancellationException) {
        throw e
      } catch (e: HaCommandException) {
        problem =
          "This draft isn't in the home you're signed in to: it may have expired. (${e.reason})"
        return@LaunchedEffect
      } catch (_: Throwable) {
        // As the session's own watch: a failed fetch is an Error on Wasm.
        problem = "Waiting for Home Assistant…"
      }
      delay(2_000)
    }
  }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Draft") },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
        },
      )
    },
  ) { padding ->
    Text(
      problem ?: if (edits == null) "Waiting for Home Assistant…" else "Opening the draft…",
      Modifier.padding(padding).padding(24.dp),
    )
  }
}
