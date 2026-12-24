package ee.schimke.terrazzo.tv

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.terrazzo.tv.dashboard.LocalKeptHome
import ee.schimke.terrazzo.tv.data.TvDesign
import ee.schimke.terrazzo.tv.home.HomeScreen
import ee.schimke.terrazzo.tv.home.TvHome
import ee.schimke.terrazzo.tv.home.TvStage
import ee.schimke.terrazzo.tv.signin.SignInScreen
import ee.schimke.terrazzo.tv.ui.TvTheme

/**
 * Terrazzo on a TV: the home's dashboards to look at and its agent to ask, driven by a remote.
 * Dashboards are edited elsewhere. See docs/architecture/tv.md.
 */
class TvMainActivity : ComponentActivity() {
  private val app
    get() = application as TvApplication

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (savedInstanceState == null) useTestSession()
    setContent { TvApp(app.home, app.graph) }
  }

  override fun onStart() {
    super.onStart()
    app.home.start()
  }

  override fun onStop() {
    app.home.stop()
    super.onStop()
  }

  /** Debug builds: a session a test signed in, by the phone app's `terrazzo.test.*` extras. */
  private fun useTestSession() {
    if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
    val baseUrl = intent.getStringExtra("terrazzo.test.base_url") ?: return
    val token = intent.getStringExtra("terrazzo.test.access_token") ?: return
    app.home.use(app.graph.sessions.createLive(baseUrl, token))
  }
}

@Composable
private fun TvApp(home: TvHome, graph: TvGraph) {
  val design by graph.prefs.design.collectAsStateWithLifecycle(initialValue = TvDesign.Kiosk)
  TvTheme(design) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
      CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onBackground,
        LocalKeptHome provides graph.cache,
      ) {
        when (val stage = home.stage) {
          TvStage.Starting -> {}
          is TvStage.SignedOut -> SignInScreen(home, stage.expired)
          is TvStage.Home -> HomeScreen(home, stage.session, graph.prefs)
        }
      }
    }
  }
}
