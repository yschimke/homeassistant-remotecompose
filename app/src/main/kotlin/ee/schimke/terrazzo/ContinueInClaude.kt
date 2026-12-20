package ee.schimke.terrazzo

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import ee.schimke.terrazzo.shared.ClaudeHandOff

/**
 * Opens the Claude app on a new Claude Code session with [prompt] filled in (`claude://code/new`),
 * or claude.ai in the browser when no app on the phone handles the link. `q` only fills in the
 * message: the person reads it and sends it. The manifest's `<queries>` lets the resolve check see
 * the Claude app on Android 11 and later.
 */
internal fun openInClaude(context: Context, prompt: String) {
  val app = Intent(Intent.ACTION_VIEW, Uri.parse(ClaudeHandOff.url(prompt)))
  val web = Intent(Intent.ACTION_VIEW, Uri.parse(ClaudeHandOff.url(prompt, ClaudeHandOff.WEB_URL)))
  val chosen = if (app.resolveActivity(context.packageManager) != null) app else web
  if (context !is android.app.Activity) chosen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  try {
    context.startActivity(chosen)
  } catch (_: ActivityNotFoundException) {
    // No browser either: nothing to open.
  }
}
