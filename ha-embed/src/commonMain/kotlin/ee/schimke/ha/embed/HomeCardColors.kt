package ee.schimke.ha.embed

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.rc.components.HaTheme
import ee.schimke.ha.rc.components.namedRoleColors

/**
 * The colours cards take from the app they are in, in the style [AppTemplate.DEFAULT_STYLE]; other
 * styles have their own. What a colour says of an entity (a light that is on) stays Home
 * Assistant's.
 */
@Immutable
data class HomeCardColors(
  val background: Color,
  val card: Color,
  val text: Color,
  val secondaryText: Color,
  val link: Color,
  val divider: Color,
) {
  val isDark: Boolean
    get() = background.luminance() < 0.5f

  internal fun bindings(): Map<String, RcNamedValue> =
    (if (isDark) HaTheme.Dark else HaTheme.Light)
      .copy(
        cardBackground = card,
        dashboardBackground = background,
        sectionBackground = background,
        primaryText = text,
        secondaryText = secondaryText,
        linkText = link,
        divider = divider,
      )
      .namedRoleColors()
      .mapValues { RcNamedValue.Color(it.value.toArgb()) }

  companion object {
    /** The app's own Material theme. */
    @Composable
    fun fromTheme(): HomeCardColors =
      with(MaterialTheme.colorScheme) {
        HomeCardColors(
          background = background,
          card = surfaceContainer,
          text = onSurface,
          secondaryText = onSurfaceVariant,
          link = primary,
          divider = outlineVariant,
        )
      }
  }
}
