package ee.schimke.terrazzo.tv.signin

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.terrazzo.discovery.HaDiscovery
import ee.schimke.terrazzo.discovery.HaInstance
import ee.schimke.terrazzo.tv.home.TvHome
import ee.schimke.terrazzo.tv.ui.TvButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the pairing page is: being started, at an address, or out of reach. */
private sealed interface Page {
  data object Starting : Page

  data class At(val origin: String) : Page

  data object NoNetwork : Page
}

/**
 * Signed out: a QR code for the page a phone signs the TV in on ([Pairing]), served while this is
 * on screen, and the demo home for someone without a Home Assistant to hand.
 */
@Composable
fun SignInScreen(home: TvHome, expired: Boolean) {
  val context = LocalContext.current
  val found = remember { mutableStateListOf<HaInstance>() }
  val pairing = remember(home) { home.pairing { found.toList() } }
  var page by remember { mutableStateOf<Page>(Page.Starting) }

  // Android 16 and later ask before an app may use the home network, in either direction.
  var allowed by remember {
    mutableStateOf(
      Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA ||
        ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) ==
          PackageManager.PERMISSION_GRANTED,
    )
  }
  val ask =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      // Android 16 takes no answer for a permission it doesn't enforce yet: go on either way.
      allowed = true
    }
  LaunchedEffect(Unit) { if (!allowed) ask.launch(ACCESS_LOCAL_NETWORK) }

  DisposableEffect(pairing, allowed) {
    if (!allowed) return@DisposableEffect onDispose {}
    val server = PairingServer(pairing)
    val serving =
      home.scope.launch {
        while (true) {
          val origin =
            try {
              server.start()
            } catch (e: CancellationException) {
              throw e
            } catch (_: Exception) {
              null
            }
          page = origin?.let(Page::At) ?: Page.NoNetwork
          if (origin != null) break
          delay(NETWORK_RETRY_MS)
        }
      }
    onDispose {
      serving.cancel()
      // From the app's scope, so the phone still gets its last page.
      home.scope.launch { server.stop() }
    }
  }
  LaunchedEffect(allowed) {
    if (!allowed) return@LaunchedEffect
    HaDiscovery(context).scan().collect { instance ->
      if (found.none { it.baseUrl == instance.baseUrl }) found += instance
    }
  }

  val code by pairing.code.collectAsStateWithLifecycle()
  val stage by pairing.stage.collectAsStateWithLifecycle()
  SignInContent(
    origin = (page as? Page.At)?.origin,
    code = code,
    stage = stage,
    expired = expired,
    noNetwork = page == Page.NoNetwork,
    found = found.firstOrNull()?.name,
    onDemo = home::showDemo,
  )
}

@Composable
internal fun SignInContent(
  origin: String?,
  code: String,
  stage: PairingStage,
  expired: Boolean,
  noNetwork: Boolean,
  found: String?,
  onDemo: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val type = MaterialTheme.typography
  val demo = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { demo.requestFocus() } }
  Row(
    Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp),
    horizontalArrangement = Arrangement.spacedBy(56.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
      Text(
        if (expired) "Sign in again" else "Your home, on this TV",
        style = type.displaySmall,
        color = colors.onBackground,
      )
      Text(
        if (expired) "Home Assistant no longer accepts this TV's sign-in."
        else "See your dashboards and ask your home's agent, from the sofa.",
        style = type.titleMedium,
        color = colors.onSurfaceVariant,
      )
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Step(1, "Scan the code with a phone on the same network.")
        Step(2, if (found == null) "Pick your Home Assistant." else "Pick $found.")
        Step(3, "Sign in there. The TV never sees your password.")
      }
      when (stage) {
        PairingStage.Choosing -> Progress("Continue on your phone.")
        is PairingStage.SigningIn -> Progress("Sign in to ${stage.home} on your phone.")
        PairingStage.Done -> Progress("Opening your home.")
        PairingStage.Waiting -> {}
      }
      TvButton(
        "Try the demo",
        onDemo,
        Modifier.focusRequester(demo),
        icon = "mdi:play-circle-outline",
      )
    }
    Column(
      Modifier.padding(end = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      when {
        origin != null -> {
          QrCode("$origin/?code=$code", "QR code for $origin", Modifier.size(280.dp))
          Text("Or open ${origin.removePrefix("http://")}", style = type.titleMedium)
          Text(
            "and enter ${code.take(3)} ${code.drop(3)}",
            style = type.titleMedium,
            color = colors.primary,
          )
        }
        noNetwork ->
          Text(
            "Connect this TV to your home network.\nThe code appears here once it is.",
            style = type.titleMedium,
          )
        else -> Box(Modifier.size(280.dp), Alignment.Center) { CircularProgressIndicator() }
      }
    }
  }
}

@Composable
private fun Step(number: Int, text: String) {
  Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Text(
      "$number",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.primary,
    )
    Text(text, style = MaterialTheme.typography.titleMedium)
  }
}

@Composable
private fun Progress(text: String) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    Text(text, style = MaterialTheme.typography.titleMedium)
  }
}

private const val NETWORK_RETRY_MS = 3_000L

// A literal: the constant is newer than the oldest Android this app runs on.
private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
