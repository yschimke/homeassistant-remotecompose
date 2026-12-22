package ee.schimke.terrazzo.dashboard

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * An agent's link to a dashboard draft ([DraftLink]) that opened the app, until the dashboard
 * screen has shown it. The link names only an edit session, looked up in the home this app is
 * signed in to with the person's own account: it can neither change nor apply anything.
 */
internal object DraftLinkRequests {
  private val pending = MutableStateFlow<String?>(null)

  /** The session waiting to be opened, if any. */
  val requests: StateFlow<String?> = pending.asStateFlow()

  /** Takes [intent]'s link if it is one of these; true when it was. */
  fun offer(intent: Intent?): Boolean {
    if (intent?.action != Intent.ACTION_VIEW) return false
    pending.value = DraftLink.sessionId(intent.dataString) ?: return false
    return true
  }

  /** The person was shown [sessionId], or left it, unless a newer link already replaced it. */
  fun consume(sessionId: String) {
    pending.compareAndSet(sessionId, null)
  }
}
