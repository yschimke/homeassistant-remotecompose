package ee.schimke.terrazzo.shared

import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ee.schimke.ha.design.CachedFontFace

/**
 * What only the desktop app knows: the font it ships, for its own screens ([fontFamily]) and for
 * cards that name no font of their own ([cardFaces]), whether the system is dark, and how its
 * [shortcuts] are written.
 */
class DesktopStyle(
  val fontFamily: FontFamily,
  val cardFaces: List<CachedFontFace>,
  val darkTheme: Boolean,
  val shortcuts: DesktopShortcuts,
)

/** The window's shortcuts as this system writes them: "Ctrl+K", or "⌘K" on macOS. */
class DesktopShortcuts(mac: Boolean) {
  private val prefix = if (mac) "⌘" else "Ctrl+"
  val find = "${prefix}K"
  val chat = "${prefix}J"
  val home = "${prefix}1"
  val edit = "${prefix}E"
  val settings = "$prefix,"
  val fullScreen = if (mac) "⌃⌘F" else "F11"
}

/** Null on every host but the desktop app, whose screens are sized for a window and a pointer. */
internal val LocalDesktopStyle = staticCompositionLocalOf<DesktopStyle?> { null }

/** The family a card's text falls back to when its document names none. */
internal const val DEFAULT_CARD_FAMILY = "default"

/** Tighter targets than a finger needs, for [style]'s pointer; other hosts keep Material's. */
@Composable
internal fun ProvideDesktopStyle(style: DesktopStyle?, content: @Composable () -> Unit) {
  if (style == null) content()
  else
    CompositionLocalProvider(
      LocalDesktopStyle provides style,
      LocalMinimumInteractiveComponentSize provides 36.dp,
      content = content,
    )
}

/** Smaller type than a phone's, without its letter spacing: a window is read from closer to. */
internal fun desktopTypography(family: FontFamily): Typography {
  fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(
      fontFamily = family,
      fontWeight = weight,
      fontSize = size.sp,
      lineHeight = line.sp,
      letterSpacing = 0.sp,
    )
  return Typography(
    displayLarge = style(40, 48, FontWeight.SemiBold),
    displayMedium = style(34, 42, FontWeight.SemiBold),
    displaySmall = style(28, 36, FontWeight.SemiBold),
    headlineLarge = style(26, 34, FontWeight.SemiBold),
    headlineMedium = style(22, 30, FontWeight.SemiBold),
    headlineSmall = style(20, 28, FontWeight.SemiBold),
    titleLarge = style(18, 25, FontWeight.SemiBold),
    titleMedium = style(15, 21, FontWeight.SemiBold),
    titleSmall = style(13, 18, FontWeight.SemiBold),
    bodyLarge = style(14, 20),
    bodyMedium = style(13, 19),
    bodySmall = style(12, 17),
    labelLarge = style(13, 18, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 15, FontWeight.Medium),
  )
}
