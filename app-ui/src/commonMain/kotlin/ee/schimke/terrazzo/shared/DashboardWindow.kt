package ee.schimke.terrazzo.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import ee.schimke.ha.model.HaSnapshot

/**
 * The width in dp of the window the app is embedded in, where that isn't its own: Home Assistant's
 * page, around the Terrazzo panel. Null (or a null answer) uses the app's own window.
 */
val LocalHostWindowWidth = staticCompositionLocalOf<(() -> Float?)?> { null }

/**
 * This snapshot for a dashboard drawn in this window: its cards' `screen` conditions are checked
 * against the whole window's width, as Home Assistant's media queries are, not the room the
 * dashboard has in it.
 */
@Composable
fun HaSnapshot.inThisWindow(): HaSnapshot {
  val host = LocalHostWindowWidth.current
  val own = LocalWindowInfo.current.containerSize.width
  val density = LocalDensity.current.density
  // Keyed on the app's own width too: a resized page resizes the app in it.
  val width = remember(host, own, density) { host?.invoke() ?: (own / density).takeIf { it > 0 } }
  return remember(this, width) { copy(windowWidthDp = width) }
}
