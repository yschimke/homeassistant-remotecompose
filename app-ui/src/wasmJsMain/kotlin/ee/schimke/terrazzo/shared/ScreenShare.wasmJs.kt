package ee.schimke.terrazzo.shared

import androidx.compose.runtime.Composable

/** Nothing on this platform protects a window from the app's own capture. */
@Composable internal actual fun platformScreenProtectedReason(): () -> String? = { null }
