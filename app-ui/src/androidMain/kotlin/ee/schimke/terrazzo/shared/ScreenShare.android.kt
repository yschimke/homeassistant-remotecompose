package ee.schimke.terrazzo.shared

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * A window with `FLAG_SECURE` is never shared: Android keeps it out of screenshots and recordings,
 * and the app's own capture honours that too (docs/architecture/screen-share.md).
 */
@Composable
internal actual fun platformScreenProtectedReason(): () -> String? {
  val activity = LocalContext.current.findActivity()
  return {
    val flags = activity?.window?.attributes?.flags ?: 0
    if (flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
      "This screen is protected and can't be shared."
    else null
  }
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }
