package ee.schimke.ha.samples

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import ee.schimke.ha.embed.AppIdentity
import ee.schimke.ha.embed.Home
import ee.schimke.ha.embed.HomeApp
import ee.schimke.ha.embed.HomeCallException
import ee.schimke.ha.embed.HomeCards
import ee.schimke.ha.embed.HomeController
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.HomeStatus
import ee.schimke.ha.embed.HomeView
import ee.schimke.ha.embed.PreviewHome
import ee.schimke.ha.embed.rememberHomeController
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One of the five apps: what the library needs to know, and what is the app's own. */
class Sample(
  val app: HomeApp,
  /** The app's colour. */
  val accent: Color,
  /** What a person reads before they connect. */
  val introduction: String,
  /** A made-up home, to look around first. */
  val preview: () -> PreviewHome,
  /** The app's own part of the screen, above the cards. */
  val header: (@Composable (Home) -> Unit)? = null,
)

val samples: List<Sample> = listOf(Wled, PrintWatch, FrontDoor, NowPlaying, BatteryCheck)

fun sample(id: String): Sample =
  requireNotNull(samples.firstOrNull { it.app.id == id }) {
    "no sample \"$id\": ${samples.joinToString { it.app.id }}"
  }

/** The parts of a [HomeApp] these samples share. */
internal fun sampleApp(id: String, name: String, icon: String, scope: HomeScope): HomeApp =
  HomeApp(
    id = id,
    name = name,
    scope = scope,
    template = SampleFiles.template(id),
    // A scheme can't hold a dash everywhere, so an Android app's id doesn't either.
    identity =
      AppIdentity(
        "https://yschimke.github.io/homeassistant-remotecompose/apps/$id/",
        "ee.schimke.ha.samples.${id.replace("-", "")}://home-assistant",
      ),
    icon = icon,
    log = { println("$name: $it") },
  )

/** A whole sample app: a bar with its name and a menu, and its home. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SampleScreen(
  sample: Sample,
  dark: Boolean = isSystemInDarkTheme(),
  controller: HomeController = rememberHomeController(sample.app),
) {
  SampleTheme(sample, dark) {
    val messages = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun say(message: String) {
      scope.launch { messages.showSnackbar(message) }
    }
    val status by controller.status.collectAsState()
    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text(sample.app.name) },
          actions = {
            (status as? HomeStatus.SignedIn)?.let { HomeMenu(controller, it, ::say) }
          },
          colors =
            TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.background,
            ),
        )
      },
      snackbarHost = { SnackbarHost(messages) },
      containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
      HomeView(
        controller,
        Modifier.padding(padding),
        introduction = sample.introduction,
        preview = sample.preview,
        onProblem = ::say,
      ) { home ->
        HomeCards(controller, home, header = sample.header?.let { header -> { header(home) } })
      }
    }
  }
}

@Composable
private fun HomeMenu(
  controller: HomeController,
  status: HomeStatus.SignedIn,
  say: (String) -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val state by status.home.state.collectAsState()
  TextButton(onClick = { open = true }) { Text(if (status.isPreview) "Made-up home" else "Home") }
  DropdownMenu(open, onDismissRequest = { open = false }) {
    // Only a home with Terrazzo has a place to keep the app's own dashboard.
    if (state.terrazzo != null && state.terrazzo?.cards == null) {
      DropdownMenuItem(
        text = { Text("Customise in Home Assistant") },
        onClick = {
          open = false
          scope.launch {
            try {
              status.home.customise(controller.plans(status.home).first())
              say("Made the ${controller.app.name} dashboard. Edit it in Home Assistant.")
            } catch (e: HomeCallException) {
              say(e.message.orEmpty())
            }
          }
        },
      )
    }
    DropdownMenuItem(
      text = { Text(if (status.isPreview) "Connect my home" else "Sign out") },
      onClick = {
        open = false
        scope.launch { controller.signOut() }
      },
    )
  }
}

/** [sample]'s own colours, for a host with a screen of its own to put it in. */
@Composable
fun SampleTheme(sample: Sample, dark: Boolean, content: @Composable () -> Unit) =
  MaterialTheme(remember(sample, dark) { sampleColors(sample.accent, dark) }, content = content)

/** A Material scheme around one colour, in the app's own neutral greys tinted by it. */
private fun sampleColors(accent: Color, dark: Boolean) =
  if (dark) {
    fun grey(value: Long) = lerp(Color(value), accent, 0.05f)
    darkColorScheme(
      primary = lerp(accent, Color.White, 0.45f),
      onPrimary = Color(0xFF101114),
      secondaryContainer = lerp(Color(0xFF26282C), accent, 0.25f),
      onSecondaryContainer = Color(0xFFECEDEF),
      background = grey(0xFF101114),
      onBackground = Color(0xFFECEDEF),
      surface = grey(0xFF101114),
      onSurface = Color(0xFFECEDEF),
      onSurfaceVariant = Color(0xFFB6B9BF),
      surfaceContainer = grey(0xFF1D1F23),
      surfaceContainerHigh = grey(0xFF26282C),
      outlineVariant = grey(0xFF3A3D42),
    )
  } else {
    fun grey(value: Long) = lerp(Color(value), accent, 0.04f)
    lightColorScheme(
      primary = lerp(accent, Color.Black, 0.3f),
      onPrimary = Color.White,
      secondaryContainer = lerp(Color.White, accent, 0.2f),
      onSecondaryContainer = Color(0xFF1B1C1F),
      background = grey(0xFFF4F5F7),
      onBackground = Color(0xFF1B1C1F),
      surface = grey(0xFFF4F5F7),
      onSurface = Color(0xFF1B1C1F),
      onSurfaceVariant = Color(0xFF56595F),
      surfaceContainer = Color.White,
      surfaceContainerHigh = grey(0xFFE9EAED),
      outlineVariant = grey(0xFFDADCE0),
    )
  }
