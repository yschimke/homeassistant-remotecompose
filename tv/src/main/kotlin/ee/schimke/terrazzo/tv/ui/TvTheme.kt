package ee.schimke.terrazzo.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.darkColorScheme
import ee.schimke.ha.rc.components.terrazzoColorScheme
import ee.schimke.ha.rc.components.terrazzoTypographyFor
import ee.schimke.terrazzo.tv.data.TvDesign

/** The design the TV is drawn in, which its cards take their style from. */
val LocalTvDesign = staticCompositionLocalOf { TvDesign.Kiosk }

/** Room kept clear at a TV's edges, which some sets crop. */
val TV_EDGE_X = 40.dp
val TV_EDGE_Y = 24.dp

/**
 * [design]'s dark colours and type for both toolkits on screen: TV Material, whose components show
 * a remote's focus, and Material 3, which the parts shared with the phone are built from.
 */
@Composable
fun TvTheme(design: TvDesign, content: @Composable () -> Unit) {
  val colors = terrazzoColorScheme(design.palette, darkTheme = true)
  val type = terrazzoTypographyFor(design.palette)
  MaterialTheme(colorScheme = colors, typography = type) {
    androidx.tv.material3.MaterialTheme(
      colorScheme =
        darkColorScheme(
          primary = colors.primary,
          onPrimary = colors.onPrimary,
          primaryContainer = colors.primaryContainer,
          onPrimaryContainer = colors.onPrimaryContainer,
          secondary = colors.secondary,
          onSecondary = colors.onSecondary,
          secondaryContainer = colors.secondaryContainer,
          onSecondaryContainer = colors.onSecondaryContainer,
          tertiary = colors.tertiary,
          onTertiary = colors.onTertiary,
          background = colors.background,
          onBackground = colors.onBackground,
          surface = colors.surface,
          onSurface = colors.onSurface,
          surfaceVariant = colors.surfaceContainerHigh,
          onSurfaceVariant = colors.onSurfaceVariant,
          inverseSurface = colors.inverseSurface,
          inverseOnSurface = colors.inverseOnSurface,
          error = colors.error,
          onError = colors.onError,
          border = colors.outline,
          borderVariant = colors.outlineVariant,
          scrim = colors.scrim,
        ),
      typography =
        androidx.tv.material3.Typography(
          headlineMedium = type.headlineMedium,
          titleLarge = type.titleLarge,
          titleMedium = type.titleMedium,
          titleSmall = type.titleSmall,
          bodyLarge = type.bodyLarge,
          bodyMedium = type.bodyMedium,
          bodySmall = type.bodySmall,
          labelLarge = type.labelLarge,
          labelMedium = type.labelMedium,
        ),
    ) {
      CompositionLocalProvider(LocalTvDesign provides design, content = content)
    }
  }
}

/** The ring around whatever the remote is on. */
@Composable
fun focusRing(): Border =
  Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), inset = 0.dp)
