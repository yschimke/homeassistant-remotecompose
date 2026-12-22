@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteValue
import ee.schimke.composeai.rccreation.compose.state.rc

/**
 * Whether the colours a card takes from Home Assistant's theme are written as **named** colours, so
 * a host can fill them from the active theme. Set for a design of the Home Assistant card style
 * ([ProvideCardStyle]); every other style keeps its own colours as constants.
 *
 * A host that fills none draws the same pixels: each name carries the style's own colour.
 */
val LocalHostThemeColors = staticCompositionLocalOf { false }

/** Colours a host fills from the active Home Assistant theme: see [LocalHostThemeColors]. */
object HaHostColors {
  /** `<entityId>.active_color`: the entity's state colour while it is on. */
  const val ACTIVE = "active_color"

  /** `<entityId>.inactive_color`: the entity's state colour while it is off. */
  const val INACTIVE = "inactive_color"

  /** What precedes a theme variable's name (without its `--`) in a named colour. */
  const val VARIABLE_PREFIX = "HaTheme."

  /** [entityId]'s [field] ([ACTIVE] or [INACTIVE]), [default] until a host fills it. */
  @Composable
  @ReadOnlyComposable
  fun state(entityId: String?, field: String, default: Color): RemoteColor =
    if (entityId == null || !LocalHostThemeColors.current) default.rc
    else named("$entityId.$field", default)

  /** The theme variable `--[variable]`, [default] until a host fills it. */
  @Composable
  @ReadOnlyComposable
  fun variable(variable: String, default: Color): RemoteColor =
    if (LocalHostThemeColors.current) named("$VARIABLE_PREFIX$variable", default) else default.rc

  private fun named(name: String, default: Color): RemoteColor =
    RemoteColor.createNamedRemoteColor(name, default.toArgb(), RemoteValue.Domain.User)
}
