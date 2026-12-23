package ee.schimke.ha.rc.components

import androidx.compose.runtime.Composable

/**
 * Android's `ProvideSystemHaTheme` for a launcher widget captured on a computer: there is no phone
 * to take colours from, so a document draws in the [fallbackTheme] a launcher without them uses.
 */
@Composable
@Suppress("UNUSED_PARAMETER") // The same call as Android's, which writes the system's own colours.
fun ProvideSystemHaTheme(
  supportsColorTheme: Boolean,
  fallbackTheme: HaTheme,
  content: @Composable () -> Unit,
) = ProvideHaTheme(fallbackTheme, content)
