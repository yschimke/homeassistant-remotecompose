package ee.schimke.terrazzo.devices

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ee.schimke.ha.embed.FileHomeStorage
import ee.schimke.ha.embed.HomeApp
import ee.schimke.ha.embed.HomeCards
import ee.schimke.ha.embed.HomeController
import ee.schimke.ha.embed.HomePlan
import ee.schimke.ha.embed.HomePlatform
import ee.schimke.ha.embed.InMemorySecretStore
import ee.schimke.ha.embed.ProvideHome
import ee.schimke.ha.embed.SignInBrowser
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.WidgetOpenApp
import ee.schimke.ha.rc.liveViewCameras
import ee.schimke.ha.samples.SampleTheme
import ee.schimke.terrazzo.BuildConfig
import ee.schimke.terrazzo.LocalHaImageStack
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.core.prefs.DarkModePref
import ee.schimke.terrazzo.core.prefs.ThemeChoice
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.keepConnected
import ee.schimke.terrazzo.dashboard.CONTROLS_LOCKED
import ee.schimke.terrazzo.dashboard.CONTROLS_LOCKED_TAP_AGAIN
import ee.schimke.terrazzo.dashboard.UNLOCK
import ee.schimke.terrazzo.di.AppGraph
import ee.schimke.terrazzo.injectedTestSession
import ee.schimke.terrazzo.terrazzoGraph
import ee.schimke.terrazzo.ui.LocalIsDarkTheme
import ee.schimke.terrazzo.ui.TerrazzoTheme
import ee.schimke.terrazzo.ui.updateSystemBars
import ee.schimke.terrazzo.video.PlayIntoPictures
import ee.schimke.terrazzo.video.ProvideLiveVideos
import ee.schimke.terrazzo.widget.WidgetOpenRequests
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * A device app's window ([DeviceApps]). One class for each, since a task of its own and a place in
 * the recent apps are an activity's to have.
 */
abstract class DeviceAppActivity(private val appId: String) : ComponentActivity() {
  private val app by lazy { DeviceApps.all.first { it.id == appId } }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val graph = terrazzoGraph()
    val model by
      viewModels<DeviceAppModel> { viewModelFactory { initializer { DeviceAppModel(app, graph) } } }
    // Debug builds only, as MainActivity's: a session from an injected token.
    if (BuildConfig.TEST_HOOKS && savedInstanceState == null)
      injectedTestSession(graph, intent)?.let(model::use)
    setContent {
      // What a camera's live video needs (ProvideLiveVideos).
      CompositionLocalProvider(
        LocalTerrazzoGraph provides graph,
        LocalHaImageStack provides graph.haImageStack,
      ) {
        val theme by
          graph.preferencesStore.themeChoice.collectAsStateWithLifecycle(ThemeChoice.Default)
        val dark by graph.preferencesStore.darkMode.collectAsStateWithLifecycle(DarkModePref.Follow)
        TerrazzoTheme(theme, dark) {
          val isDark = LocalIsDarkTheme.current
          SideEffect { updateSystemBars(isDark) }
          SampleTheme(app.sample, isDark) { DeviceAppScreen(app, model) }
        }
      }
    }
  }
}

class WledActivity : DeviceAppActivity("wled")

class PrintWatchActivity : DeviceAppActivity("print-watch")

class FrontDoorActivity : DeviceAppActivity("front-door")

class NowPlayingActivity : DeviceAppActivity("now-playing")

class BatteryCheckActivity : DeviceAppActivity("battery-check")

/** Holds a device app's connection through a rotation. It is open only while [run] runs. */
internal class DeviceAppModel(private val app: DeviceApp, private val graph: AppGraph) :
  ViewModel() {
  var home: DeviceHome? by mutableStateOf(null)
    private set

  /** Nobody is signed in to Terrazzo, or Home Assistant no longer takes the sign-in. */
  var signedOut by mutableStateOf(false)
    private set

  private var injected: HaSession? = null

  fun use(session: HaSession) {
    injected = session
  }

  /** Follows the home Terrazzo is signed in to now, while the app is on screen. */
  suspend fun run() {
    val server = injected?.baseUrl ?: withContext(Dispatchers.IO) { server() }
    if (home?.session?.baseUrl != server) replaceHome(server?.let(::homeAt))
    signedOut = server == null
    home?.run() ?: return
    // Only a refused sign-in ends it; signing in again starts afresh.
    replaceHome(null)
    signedOut = true
  }

  private suspend fun server(): String? = DeviceAppWidgets.signedIn(graph)

  private fun homeAt(server: String): DeviceHome {
    val session = injected ?: graph.sessionFactory.create(server, accessToken = null)
    return DeviceHome(
      app.sample.app.scope,
      session,
      keepConnected = { keepConnected(it, graph.lanConnectionPolicy) },
      fetchPicture = ::fetch,
      onConnected = { graph.haImageStack.setAuth(it.baseUrl, it.accessToken) },
      isLocked = {
        !(graph.sessionWriteMode.writeMode.value
          ?: graph.preferencesStore.permanentWriteMode.first())
      },
    )
  }

  /**
   * Through Terrazzo's own client, which finds the home at its public address when away. A camera
   * whose video is playing gives that video's latest picture instead, as on a dashboard.
   */
  private suspend fun fetch(url: String): ByteArray? =
    withContext(Dispatchers.IO) {
      graph.haImageStack.videoPictures.jpeg(url)?.let {
        return@withContext it
      }
      graph.haImageStack.httpClient.newCall(Request.Builder().url(url).build()).execute().use {
        if (it.isSuccessful) it.body.bytes() else null
      }
    }

  fun unlock() = graph.sessionWriteMode.set(true)

  private fun replaceHome(next: DeviceHome?) {
    home?.close(ProcessLifecycleOwner.get().lifecycleScope)
    home = next
  }

  override fun onCleared() = replaceHome(null)

  /** The parts of the sample this doesn't use: its own sign-in, and its own design server. */
  suspend fun controller(context: Context): HomeController {
    val sample = app.sample.app
    val designs = graph.preferencesStore.designServerUrl.first()
    return HomeController(
      HomeApp(
        id = sample.id,
        name = sample.name,
        scope = sample.scope,
        template = sample.template,
        identity = sample.identity,
        // Terrazzo's own, which a person can point elsewhere or turn off.
        designServer =
          designs.removeSuffix("/").removeSuffix("/designs/v1").takeIf {
            it.startsWith("https://")
          },
        log = { Log.i("DeviceApp", "${sample.name}: $it") },
      ),
      HomePlatform(
        browser = NoSignIn,
        secrets = InMemorySecretStore(),
        storage = FileHomeStorage(File(context.noBackupFilesDir, "device-apps/${sample.id}")),
      ),
    )
  }
}

private object NoSignIn : SignInBrowser {
  override suspend fun authorize(url: String, redirectUri: String): String? = null
}

/** The one page: the app's cards, and Terrazzo for the rest. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceAppScreen(app: DeviceApp, model: DeviceAppModel) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val messages = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(model, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.run() }
  }
  var controller by remember(model) { mutableStateOf<HomeController?>(null) }
  LaunchedEffect(model) { controller = model.controller(context.applicationContext) }
  val home = model.home
  DisposableEffect(home, messages) {
    home?.askUnlock = { tapAgain ->
      val answer =
        messages.showSnackbar(
          if (tapAgain) CONTROLS_LOCKED_TAP_AGAIN else CONTROLS_LOCKED,
          actionLabel = UNLOCK,
        )
      (answer == SnackbarResult.ActionPerformed).also { if (it) model.unlock() }
    }
    onDispose { home?.askUnlock = { false } }
  }
  fun terrazzo(action: HaAction = WidgetOpenApp) {
    WidgetOpenRequests.launchIntent(context, action)?.let(context::startActivity)
  }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(app.name) },
        actions = { TextButton(onClick = { terrazzo() }) { Text("Open Terrazzo") } },
        colors =
          TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
      )
    },
    snackbarHost = { SnackbarHost(messages) },
    containerColor = MaterialTheme.colorScheme.background,
  ) { padding ->
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
      val ready = controller
      when {
        model.signedOut -> SignInFirst(app) { terrazzo() }
        home == null || ready == null -> CircularProgressIndicator()
        else -> {
          ProvideLiveVideos(home.session) { PlayLiveCameras(ready, home) }
          ProvideHome(
            ready,
            home,
            onDetails = { terrazzo(HaAction.MoreInfo(it)) },
            onProblem = { scope.launch { messages.showSnackbar(it) } },
          ) {
            HomeCards(ready, home, header = app.sample.header?.let { header -> { header(home) } })
          }
        }
      }
    }
  }
}

/** Plays the video of each camera a card shows live, into the pictures the cards draw. */
@Composable
private fun PlayLiveCameras(controller: HomeController, home: DeviceHome) {
  val plans = remember(controller, home) { controller.plans(home) }
  val plan by plans.collectAsStateWithLifecycle(null)
  PlayIntoPictures(remember(plan) { plan?.liveCameras().orEmpty() })
}

internal fun HomePlan.liveCameras(): Set<String> =
  groups.flatMap { it.items }.flatMap { it.cards }.flatMapTo(mutableSetOf(), ::liveViewCameras)

@Composable
private fun SignInFirst(app: DeviceApp, onOpen: () -> Unit) {
  Column(
    Modifier.padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      "${app.name} uses Terrazzo's connection to your home. Sign in there first.",
      color = MaterialTheme.colorScheme.onSurface,
      style = MaterialTheme.typography.titleMedium,
      textAlign = TextAlign.Center,
    )
    Button(onClick = onOpen) { Text("Open Terrazzo") }
  }
}
