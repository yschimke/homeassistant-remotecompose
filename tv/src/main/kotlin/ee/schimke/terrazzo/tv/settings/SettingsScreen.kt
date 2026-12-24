package ee.schimke.terrazzo.tv.settings

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.shared.ReportFeedbackButton
import ee.schimke.terrazzo.tv.data.TvPrefs
import ee.schimke.terrazzo.tv.home.TvHome
import ee.schimke.terrazzo.tv.ui.Confirm
import ee.schimke.terrazzo.tv.ui.LocalTvDesign
import ee.schimke.terrazzo.tv.ui.TvButton
import ee.schimke.terrazzo.tv.ui.TvDesignPicker
import ee.schimke.terrazzo.tv.ui.TvKioskPreview
import kotlinx.coroutines.launch

/** The look of the cards, beside a sample that changes with it, and the home the TV is in. */
@Composable
internal fun SettingsScreen(
  home: TvHome,
  session: HaSession,
  prefs: TvPrefs,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val design = LocalTvDesign.current
  val demo = session is DemoHaSession
  var leaving by remember { mutableStateOf(false) }
  if (leaving)
    Confirm("Sign this TV out?", "Sign out", onNo = { leaving = false }, onYes = { home.signOut() })
  Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
    Column(
      Modifier.width(300.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      TvDesignPicker(design, onSelect = { scope.launch { prefs.setDesign(it) } })
      Text(
        "Home",
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
      )
      Text(
        if (demo) "The demo home" else session.baseUrl,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      TvButton(
        if (demo) "Leave the demo" else "Sign out",
        { if (demo) home.signOut() else leaving = true },
        icon = "mdi:logout",
      )
      ReportFeedbackButton(
        version =
          context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "Unknown",
        platform = "Android TV",
      )
    }
    TvKioskPreview(
      style = design.palette,
      demoMode = true,
      // A picture of the design: the remote has nothing to do on it.
      modifier =
        Modifier.weight(1f).focusProperties { onEnter = { cancelFocusChange() } }.focusGroup(),
      cardStyle = design.cardStyle,
    )
  }
}
