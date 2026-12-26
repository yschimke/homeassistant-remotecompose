package ee.schimke.terrazzo.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Whether the system prefers dark. Compose can't tell on Linux, so there the desktop portal is
 * asked, again each time the window gains focus since that is when a change would be noticed.
 */
@Composable
fun rememberSystemInDarkTheme(): Boolean {
  val compose = isSystemInDarkTheme()
  if (!System.getProperty("os.name").startsWith("Linux")) return compose
  var portal by remember { mutableStateOf<Boolean?>(null) }
  val focused = LocalWindowInfo.current.isWindowFocused
  LaunchedEffect(focused) {
    withContext(Dispatchers.IO) { readPortalColorScheme() }?.let { portal = it }
  }
  return portal ?: compose
}

/** The portal's reply is `(<<uint32 1>>,)`: 1 prefers dark, 2 light and 0 has no preference. */
internal fun prefersDark(reply: String): Boolean? =
  Regex("""uint32 (\d)""").find(reply)?.groupValues?.get(1)?.let { it == "1" }

private fun readPortalColorScheme(): Boolean? =
  try {
    val process =
      ProcessBuilder(
          "gdbus",
          "call",
          "--session",
          "--timeout=2",
          "--dest=org.freedesktop.portal.Desktop",
          "--object-path=/org/freedesktop/portal/desktop",
          "--method=org.freedesktop.portal.Settings.Read",
          "org.freedesktop.appearance",
          "color-scheme",
        )
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    if (process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0)
      prefersDark(process.inputStream.bufferedReader().readText())
    else {
      process.destroyForcibly()
      null
    }
  } catch (_: java.io.IOException) {
    null
  }
