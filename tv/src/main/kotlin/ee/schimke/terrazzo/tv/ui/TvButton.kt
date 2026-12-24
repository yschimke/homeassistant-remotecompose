package ee.schimke.terrazzo.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import ee.schimke.ha.rc.icons.HaIconMap

/** One of Home Assistant's own icons ([name], `mdi:…`). */
@Composable
fun MdiIcon(name: String, modifier: Modifier = Modifier) {
  HaIconMap.mdi(name)?.let { Icon(it, contentDescription = null, modifier = modifier) }
}

/** Material 3 text and icons inside a TV Material component, in the colour it gives its content. */
@Composable
fun OnTvSurface(content: @Composable () -> Unit) {
  CompositionLocalProvider(
    LocalContentColor provides androidx.tv.material3.LocalContentColor.current,
    content = content,
  )
}

/**
 * Ignores the release of an OK press that began somewhere else. Pressing OK can move the focus here
 * before the button comes up, and TV Material would take that release as a click.
 */
@Composable
private fun Modifier.ownPresses(): Modifier {
  val down = remember { booleanArrayOf(false) }
  return onPreviewKeyEvent { event ->
    if (event.key !in OK_KEYS) return@onPreviewKeyEvent false
    val began = down[0]
    down[0] = event.type == KeyEventType.KeyDown
    event.type == KeyEventType.KeyUp && !began
  }
}

private val OK_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/** A button for a remote: filled in the primary colour while it is focused. */
@Composable
fun TvButton(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: String? = null,
  enabled: Boolean = true,
  selected: Boolean = false,
  /** What it does, where [label] is empty and only the icon shows. */
  description: String? = null,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
    onClick = onClick,
    modifier =
      modifier
        .ownPresses()
        .then(
          if (description == null) Modifier
          else Modifier.semantics { contentDescription = description },
        ),
    enabled = enabled,
    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
    colors =
      ClickableSurfaceDefaults.colors(
        containerColor = if (selected) colors.primaryContainer else colors.surfaceContainerHighest,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        focusedContainerColor = colors.primary,
        focusedContentColor = colors.onPrimary,
        pressedContainerColor = colors.primary,
        pressedContentColor = colors.onPrimary,
        disabledContainerColor = colors.surfaceContainer,
        disabledContentColor = colors.onSurface.copy(alpha = 0.4f),
      ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
  ) {
    OnTvSurface {
      Row(
        Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        icon?.let { MdiIcon(it, Modifier.size(20.dp)) }
        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}
