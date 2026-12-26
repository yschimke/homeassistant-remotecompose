package ee.schimke.terrazzo.discovery

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.ReportDrawn
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ee.schimke.terrazzo.core.auth.HaAuthService
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import java.net.URI

/**
 * First-run screen: discover Home Assistant instances on the LAN over mDNS, with a manual URL entry
 * as a fallback.
 *
 * Behaviour:
 * * On entry, requests the `ACCESS_LOCAL_NETWORK` runtime permission (Android 16+ only —
 *   pre-Baklava devices inherit network access from the install-time permissions). The mDNS scanner
 *   starts as soon as the permission resolves (or immediately on older devices).
 * * Discovered instances appear as cards above the URL field. Tapping a card runs the same
 *   `onInstancePicked` callback the manual flow would call, so login proceeds against the resolved
 *   `base_url` (HA's zeroconf TXT) or the resolved `host:port` if that record is absent.
 * * The address field stays available for users on networks where mDNS doesn't propagate (some
 *   enterprise APs, mesh setups with multicast disabled). It takes an address as people write one
 *   ([homeAddress]).
 *
 * The mDNS scan is cold: scrolling away from the screen / login completing cancels the discovery
 * via the underlying `NsdManager.stopServiceDiscovery` call in [HaDiscovery.scan].
 *
 * [reauthBaseUrl] is an instance this install already knows but holds no token for (a restore from
 * backup or a device transfer): the URL field starts with it, and a line above says why, so signing
 * in again is one tap.
 */
@Composable
fun DiscoveryScreen(
  onInstancePicked: (baseUrl: String) -> Unit,
  onDemoSelected: () -> Unit = {},
  onLiveDemo: (username: String, password: String) -> Unit = { _, _ -> },
  liveDemoSigningIn: Boolean = false,
  reauthBaseUrl: String? = null,
  /**
   * The address is being looked at before the browser opens
   * ([HomeCheck][ee.schimke.terrazzo.core.auth.HomeCheck]).
   */
  connecting: Boolean = false,
  /** Why the last attempt didn't get anywhere, shown under the address. */
  problem: String? = null,
) {
  var host by rememberSaveable(reauthBaseUrl) { mutableStateOf(reauthBaseUrl.orEmpty()) }
  // What was typed since the last attempt, which its problem isn't about.
  var edited by remember(problem, connecting) { mutableStateOf(false) }
  val context = LocalContext.current
  // Signed out, this screen is all a launch shows: fully drawn (`timeToFullDisplayMs`).
  ReportDrawn()

  // ACCESS_LOCAL_NETWORK is a runtime permission on Android 16+. Surface
  // the system dialog before any LAN traffic — both the mDNS scan and
  // the post-OAuth API calls need it. The pending base URL crosses the
  // dialog so the launcher's result handler can forward it to login.
  var pendingBaseUrl by remember { mutableStateOf<String?>(null) }
  var localNetworkGranted by remember {
    mutableStateOf(!needsLocalNetworkRuntime() || hasLocalNetwork(context))
  }
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) localNetworkGranted = true
      pendingBaseUrl?.let { onInstancePicked(it) }
      pendingBaseUrl = null
    }

  // Ask for the permission on first composition rather than waiting
  // for Connect / mDNS-tap — the scan can't start without it on
  // Android 16+ and we want results before the user reaches the URL
  // field.
  LaunchedEffect(Unit) {
    if (needsLocalNetworkRuntime() && !hasLocalNetwork(context)) {
      permissionLauncher.launch(ACCESS_LOCAL_NETWORK)
    }
  }

  val instances = rememberDiscoveredInstances(enabled = localNetworkGranted)

  DiscoveryForm(
    instances = instances,
    host = host,
    onHostChange = {
      if (it != host) edited = true
      host = it
    },
    onConnect = {
      val trimmed = homeAddress(host)
      if (needsLocalNetworkPermission(context, trimmed)) {
        pendingBaseUrl = trimmed
        permissionLauncher.launch(ACCESS_LOCAL_NETWORK)
      } else {
        onInstancePicked(trimmed)
      }
    },
    onInstancePicked = onInstancePicked,
    onDemoSelected = onDemoSelected,
    onLiveDemo = onLiveDemo,
    liveDemoSigningIn = liveDemoSigningIn,
    reauthBaseUrl = reauthBaseUrl,
    connecting = connecting,
    problem = problem.takeUnless { edited },
  )
}

/** Stateless form so discovery and permission timing don't affect layout or keyboard tests. */
@Composable
internal fun DiscoveryForm(
  instances: List<HaInstance>,
  host: String,
  onHostChange: (String) -> Unit,
  onConnect: () -> Unit,
  onInstancePicked: (String) -> Unit,
  onDemoSelected: () -> Unit,
  onLiveDemo: (username: String, password: String) -> Unit = { _, _ -> },
  liveDemoSigningIn: Boolean = false,
  initiallyShowLiveDemo: Boolean = false,
  reauthBaseUrl: String? = null,
  connecting: Boolean = false,
  problem: String? = null,
) {
  val urlIntoView = remember { BringIntoViewRequester() }
  var urlFocused by remember { mutableStateOf(false) }
  var viewportHeight by remember { mutableIntStateOf(0) }
  // Focus may arrive before the IME shrinks this viewport. Relocate again after that
  // layout change, including suggestion-strip changes, rather than keeping the old bounds.
  LaunchedEffect(urlFocused, viewportHeight) {
    if (urlFocused && viewportHeight > 0) urlIntoView.bringIntoView()
  }
  Scaffold { innerPadding ->
    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(innerPadding)
          .consumeWindowInsets(innerPadding)
          .onSizeChanged { viewportHeight = it.height }
          .verticalScroll(rememberScrollState())
          .padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text("Connect to Home Assistant", style = MaterialTheme.typography.headlineMedium)

      if (reauthBaseUrl != null) {
        Text(
          "This device has your dashboards from ${displayHost(reauthBaseUrl)}, but not your " +
            "sign-in. Sign in again to continue.",
          style = MaterialTheme.typography.bodyLarge,
        )
      } else {
        Text(
          "Terrazzo shows your home's dashboards on this phone, its home screen and your watch.",
          style = MaterialTheme.typography.bodyLarge,
        )
      }

      if (instances.isNotEmpty()) {
        Text(
          "Found on your network. Tap to sign in:",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        instances.forEach { instance ->
          DiscoveredInstanceCard(
            instance = instance,
            onClick = { onInstancePicked(instance.baseUrl) },
          )
        }
        HorizontalDivider()
        Text(
          "Or type its address:",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        Row(
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
          Text(
            "Looking for it on your network. You can also type its address.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      OutlinedTextField(
        value = host,
        onValueChange = onHostChange,
        label = { Text("Home Assistant address") },
        placeholder = { Text("homeassistant.local:8123") },
        supportingText = {
          Text(
            problem ?: "What you open Home Assistant with in a browser.",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
          )
        },
        isError = problem != null,
        enabled = !connecting,
        keyboardOptions =
          KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Go,
          ),
        keyboardActions = KeyboardActions { if (host.isNotBlank()) onConnect() },
        modifier =
          Modifier.fillMaxWidth().bringIntoViewRequester(urlIntoView).onFocusChanged {
            urlFocused = it.isFocused
          },
        singleLine = true,
      )
      Button(
        onClick = onConnect,
        enabled = host.isNotBlank() && !connecting,
      ) {
        Text(if (connecting) "Connecting…" else "Connect")
      }
      Spacer(Modifier.height(24.dp))
      DemoOptions(onDemoSelected, onLiveDemo, liveDemoSigningIn, initiallyShowLiveDemo)
    }
  }
}

/**
 * The ways to look around without a Home Assistant of your own, kept below the sign-in: the offline
 * demo, sample data on the device, which needs nothing, and quietly under it the public demo Home
 * Assistant ([HaAuthService.DEMO_SERVER], read-only, its guest login filled in), signed in to with
 * a username and password ([HaAuthService.passwordLogin]).
 */
@Composable
private fun DemoOptions(
  onDemoSelected: () -> Unit,
  onLiveDemo: (username: String, password: String) -> Unit,
  signingIn: Boolean,
  initiallyShowLiveDemo: Boolean,
) {
  var showLiveDemo by rememberSaveable { mutableStateOf(initiallyShowLiveDemo) }
  var username by rememberSaveable { mutableStateOf(HaAuthService.DEMO_USERNAME) }
  var password by rememberSaveable { mutableStateOf(HaAuthService.DEMO_PASSWORD) }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("No Home Assistant yet?", style = MaterialTheme.typography.labelLarge, color = muted)
    OutlinedButton(onClick = onDemoSelected) { Text("Try the demo") }
    Text(
      "A made-up home on this phone. Nothing to set up.",
      style = MaterialTheme.typography.bodySmall,
      color = muted,
    )
    TextButton(onClick = { showLiveDemo = !showLiveDemo }) { Text("Use a shared demo server") }
    if (showLiveDemo) {
      Column(
        modifier = Modifier.padding(start = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          "A shared, read-only Home Assistant with simulated devices. Its guest account is " +
            "filled in.",
          style = MaterialTheme.typography.bodySmall,
          color = muted,
        )
        OutlinedTextField(
          value = username,
          onValueChange = { username = it },
          label = { Text("Username") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password") },
          singleLine = true,
          visualTransformation = PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
          onClick = { onLiveDemo(username.trim(), password) },
          enabled = !signingIn && username.isNotBlank() && password.isNotEmpty(),
        ) {
          Text(if (signingIn) "Signing in…" else "Sign in to the demo")
        }
      }
    }
  }
}

@Composable
private fun DiscoveredInstanceCard(instance: HaInstance, onClick: () -> Unit) {
  OutlinedCard(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(instance.name, style = MaterialTheme.typography.titleMedium)
      Text(
        instance.baseUrl,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      instance.version?.let {
        Text(
          "HA $it",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/**
 * Subscribes to [HaDiscovery.scan] while [enabled] is true and deduplicates by `baseUrl` (a single
 * HA may advertise multiple times — once per network interface, once per cluster member). Returns a
 * sorted list so the rendered order is stable across recompositions.
 */
@Composable
private fun rememberDiscoveredInstances(enabled: Boolean): List<HaInstance> {
  val context = LocalContext.current
  val discovery = remember(context) { HaDiscovery(context.applicationContext) }
  val byBaseUrl = remember { mutableStateMapOf<String, HaInstance>() }

  LaunchedEffect(enabled) {
    if (!enabled) return@LaunchedEffect
    discovery.scan().collect { instance -> byBaseUrl[instance.baseUrl] = instance }
  }
  return byBaseUrl.values.sortedBy { it.name.lowercase() }
}

private fun needsLocalNetworkRuntime(): Boolean =
  Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

private fun hasLocalNetwork(context: Context): Boolean =
  ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) ==
    PackageManager.PERMISSION_GRANTED

private fun needsLocalNetworkPermission(context: Context, baseUrl: String): Boolean {
  if (!needsLocalNetworkRuntime()) return false
  val host = runCatching { URI(baseUrl).host }.getOrNull() ?: return false
  if (!LanConnectionPolicy.isLanHost(host)) return false
  return !hasLocalNetwork(context)
}

// String literal so we can reference it on devices below API 36 without
// triggering the lint check on Manifest.permission.ACCESS_LOCAL_NETWORK.
private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/** [baseUrl] as a person reads it: the host and port, without the scheme. */
internal fun displayHost(baseUrl: String): String =
  runCatching { URI(baseUrl) }
    .getOrNull()
    ?.takeIf { it.host != null }
    ?.let { uri -> if (uri.port == -1) uri.host else "${uri.host}:${uri.port}" } ?: baseUrl

/**
 * The address [typed] means: what a person copies from a browser or remembers, made the base URL
 * the app signs in to. Without a scheme, a name or number on the home network is `http` on Home
 * Assistant's own port and anything else is `https`. A page's path copied along with it
 * (`/lovelace/0`) goes; any other path stays, for a Home Assistant served under one.
 */
internal fun homeAddress(typed: String): String {
  val text = typed.trim().substringBefore('#').substringBefore('?')
  if (text.isEmpty()) return ""
  val scheme = text.substringBefore("://", "").lowercase()
  val rest = if (scheme.isEmpty()) text else text.substringAfter("://")
  val authority = rest.substringBefore('/')
  val path = rest.removePrefix(authority).trimEnd('/')
  val page = path.removePrefix("/").substringBefore('/').substringBefore('-')
  val kept = if (page in HOME_ASSISTANT_PAGES) "" else path
  if (scheme.isNotEmpty()) return "$scheme://$authority$kept"
  val port = Regex(":\\d+$").find(authority)?.value
  val name = authority.removeSuffix(port.orEmpty()).removeSurrounding("[", "]")
  return if (!LanConnectionPolicy.isLanHost(name)) "https://$authority$kept"
  else "http://$authority${if (port == null) ":8123" else ""}$kept"
}

/** The first word of the paths Home Assistant's own pages live at. */
private val HOME_ASSISTANT_PAGES =
  setOf(
    "lovelace",
    "home",
    "dashboard",
    "config",
    "profile",
    "energy",
    "map",
    "logbook",
    "history",
    "auth",
    "terrazzo",
  )
