package ee.schimke.ha.embed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Where an app is with its home. */
sealed interface HomeStatus {
  data object Starting : HomeStatus

  /** No home yet. [problem] says why the last try failed, for the person. */
  data class SignedOut(val problem: String? = null) : HomeStatus

  /** [home] is there to show, whether or not it can be reached now. */
  data class SignedIn(val home: Home, val isPreview: Boolean = false) : HomeStatus
}

/**
 * Runs an app's side of a home: signs in, keeps the connection and the template current, and says
 * which cards to show. [rememberHomeController] makes one for a screen and runs it while the screen
 * is up; an app with its own structure makes one and calls [run].
 */
class HomeController(
  val app: HomeApp,
  val platform: HomePlatform,
  private val http: HttpClient = webClient(),
  private val connect: (HomeSignIn) -> Home = { LiveHome(app, it) },
) {
  val signIn: HomeSignIn = HomeSignIn(app.identity, platform.browser, platform.secrets, http)
  internal val designs = HomeDesigns(app.designServer, http, platform.storage, app.log)
  private val source =
    TemplateSource(app.id, app.template, app.templateUrl, http, platform.storage, app.log)

  private val currentStatus = MutableStateFlow<HomeStatus>(HomeStatus.Starting)
  val status: StateFlow<HomeStatus> = currentStatus.asStateFlow()

  private val currentTemplate = MutableStateFlow(AppTemplate.parse(app.template, app.id))
  val template: StateFlow<AppTemplate> = currentTemplate.asStateFlow()

  // One for a sign-in, so coming back to the app shows the home as it was while it reconnects.
  private var live: Pair<String, Home>? = null

  /** Works until cancelled: while an app is on screen, and not after. */
  suspend fun run(): Unit = coroutineScope {
    launch {
      while (true) {
        source.templates().collect { currentTemplate.value = it }
        delay(TEMPLATE_AGE)
      }
    }
    var problem: String? = null
    if (signIn.account.value == null) {
      try {
        signIn.restore()
      } catch (e: SignInException) {
        problem = e.message
      }
    }
    signIn.account.collectLatest { account ->
      if ((currentStatus.value as? HomeStatus.SignedIn)?.isPreview == true && account == null) {
        return@collectLatest
      }
      if (account == null) {
        live = null
        // What went wrong with the last try is still worth saying.
        val before = currentStatus.value as? HomeStatus.SignedOut
        currentStatus.value = before ?: HomeStatus.SignedOut(problem)
        return@collectLatest
      }
      val server = account.server.value
      val home = live?.takeIf { it.first == server }?.second ?: connect(signIn)
      live = server to home
      currentStatus.value = HomeStatus.SignedIn(home)
      home.run()
    }
  }

  /** Signs in to the home at [address], as a person typed it. */
  suspend fun signIn(address: String) {
    val home = HomeAddress.parse(address)
    if (home == null) {
      currentStatus.value =
        HomeStatus.SignedOut(
          if (address.trim().startsWith("http://"))
            "Outside your own network, Home Assistant's address has to start with https://"
          else "That isn't an address. Try homeassistant.local",
        )
      return
    }
    currentStatus.value = HomeStatus.SignedOut()
    try {
      signIn.signIn(home)
    } catch (e: SignInException) {
      currentStatus.value = HomeStatus.SignedOut(e.message)
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      app.log("sign-in failed: ${e.message}")
      currentStatus.value = HomeStatus.SignedOut("Can't reach Home Assistant at $home.")
    }
  }

  /** Shows [home], a made-up one, until [signOut]. */
  fun preview(home: PreviewHome) {
    currentStatus.value = HomeStatus.SignedIn(home, isPreview = true)
  }

  suspend fun signOut() {
    signIn.signOut()
    currentStatus.value = HomeStatus.SignedOut()
  }

  /**
   * The cards to show for [home]: those of its own dashboard for this app if a person made one,
   * else the template's.
   */
  fun plans(home: Home): Flow<HomePlan> =
    combine(home.state, template) { state, template ->
        state.terrazzo?.cards?.let { customPlan(it, template, state) }
          ?: planHome(template, state.snapshot, state.deviceNames)
      }
      .distinctUntilChanged()

  private companion object {
    val TEMPLATE_AGE = 1.hours

    fun webClient() = HttpClient {
      // A template or a design is asked for by address; one that has moved is a new address.
      followRedirects = false
      install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 10_000
      }
    }
  }
}

/** [app]'s controller, running while this is on screen and the app is in front. */
@Composable
fun rememberHomeController(
  app: HomeApp,
  platform: HomePlatform = rememberHomePlatform(app),
): HomeController {
  val controller = remember(app, platform) { HomeController(app, platform) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(controller, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { controller.run() }
  }
  return controller
}
