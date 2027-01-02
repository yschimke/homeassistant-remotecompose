@file:OptIn(
  androidx.compose.material3.ExperimentalMaterial3Api::class,
  androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package ee.schimke.terrazzo.shared

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.HaConfig
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.UnsupportedDashboardException
import ee.schimke.ha.client.cache.OfflineCacheStore
import ee.schimke.ha.client.customcards.CustomCardAnswer
import ee.schimke.ha.client.customcards.CustomCardDesign
import ee.schimke.ha.client.customcards.CustomCardHome
import ee.schimke.ha.client.customcards.CustomCards
import ee.schimke.ha.client.customcards.isCustomCardDesignId
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardEditSession
import ee.schimke.ha.client.dashboard.StarterDashboard
import ee.schimke.ha.client.dashboard.addStarterDashboard
import ee.schimke.ha.client.dashboard.starterSnapshot
import ee.schimke.ha.client.dashboard.toCardConfig
import ee.schimke.ha.client.design.studioCard
import ee.schimke.ha.client.detectTerrazzo
import ee.schimke.ha.client.listRenderableDashboards
import ee.schimke.ha.client.stateSnapshots
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.*
import ee.schimke.ha.rc.CardDetails
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.icons.mdi.MdiIcons
import ee.schimke.terrazzo.dashboard.AgentEditScreen
import ee.schimke.terrazzo.dashboard.CHAT_WITH_AGENT
import ee.schimke.terrazzo.dashboard.CardDetailsSaver
import ee.schimke.terrazzo.dashboard.DashboardAgentDraft
import ee.schimke.terrazzo.dashboard.DashboardDraftEditor
import ee.schimke.terrazzo.dashboard.DashboardListState
import ee.schimke.terrazzo.dashboard.DashboardPickerScreen
import ee.schimke.terrazzo.dashboard.DashboardSwitcher
import ee.schimke.terrazzo.dashboard.DraftInboxButton
import ee.schimke.terrazzo.dashboard.DraftInboxScreen
import ee.schimke.terrazzo.dashboard.EditorScope
import ee.schimke.terrazzo.dashboard.NewDashboardChooser
import ee.schimke.terrazzo.dashboard.NewDashboardSessions
import ee.schimke.terrazzo.dashboard.OpenDraftLink
import ee.schimke.terrazzo.dashboard.StarterDashboardList
import ee.schimke.terrazzo.dashboard.StarterDashboardPreview
import ee.schimke.terrazzo.dashboard.StarterDashboardsState
import ee.schimke.terrazzo.dashboard.preferredDashboardPath
import ee.schimke.terrazzo.dashboard.rememberDraftInbox
import ee.schimke.terrazzo.dashboard.rememberStarterDashboards
import io.github.timoptr.mdiicons.Mdi
import io.github.timoptr.mdiicons.generated.Fullscreen
import io.github.timoptr.mdiicons.generated.FullscreenExit
import io.ktor.http.encodeURLParameter
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private data object DashboardsDestination : NavKey

/** The ready-made dashboards ([StarterDashboardList]): the start of a home that has none. */
private data object StartersDestination : NavKey

/** One of them, looked at before it is added ([StarterDashboardPreview]). */
private data class StarterDestination(val kind: StarterDashboard.Kind) : NavKey

private data object SettingsDestination : NavKey

private data class WallPanelsDestination(val panelId: String? = null) : NavKey

private data class DashboardDestination(val path: String?) : NavKey

/** Asking an agent to change [path]'s dashboard, through the Terrazzo integration. */
private data class AgentEditDestination(val path: String?, val sessionId: String? = null) : NavKey

/** Every dashboard's waiting drafts, in one list ([DraftInboxScreen]). */
private data object DraftInboxDestination : NavKey

/** A draft an agent linked to, while it is looked up ([OpenDraftLink]). */
private data class DraftLinkDestination(val sessionId: String) : NavKey

/** Editing [path]'s dashboard: cards, sections and views ([EditorScope.Full]). */
private data class DashboardEditDestination(val path: String?) : NavKey

internal class AppConnection(
  val config: HaConfig,
  private val accessTokenProvider: (suspend () -> String)? = null,
  val hostedAction: ((String) -> Boolean)? = null,
  /** Where this connection's dashboards and last states are kept between runs; null keeps none. */
  val offline: OfflineCacheStore? = null,
) {
  val hosted = accessTokenProvider != null
  private var snapshotSavedAtMs = 0L

  /**
   * Keeps [snapshot] as the states an offline start draws. At most once a minute: live states
   * change many times a second, and only the latest matters to the next start.
   */
  suspend fun keepSnapshot(snapshot: HaSnapshot) {
    if (offline == null) return
    val now = Clock.System.now().toEpochMilliseconds()
    if (now - snapshotSavedAtMs < SNAPSHOT_SAVE_INTERVAL_MS) return
    snapshotSavedAtMs = now
    keep { it.putSnapshot(config.baseUrl, null, snapshot) }
  }

  /**
   * Writes to the offline cache off the UI thread. The cache is optional: one that can't be written
   * (a full disk, no permission) must never read as a lost connection, so its failures are dropped,
   * and the next write tries again.
   */
  suspend fun keep(write: (OfflineCacheStore) -> Unit) {
    val store = offline ?: return
    try {
      withContext(Dispatchers.Default) { write(store) }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {}
  }

  val pictures = EntityPictureClient(config, accessTokenProvider)
  val client = HaClient(config, accessTokenProvider = accessTokenProvider)

  /** The home's own designs of custom cards ([CustomCards]). */
  val customCards =
    CustomCards(
      object : CustomCardHome {
        override val connected = client.state.map { it == HaClient.ConnectionState.Ready }

        override suspend fun design(card: CardConfig, dark: Boolean, held: CustomCardDesign?) =
          if (offersCustomCards()) client.terrazzoCustomCard(card, dark, held)
          else CustomCardAnswer(null)

        override suspend fun write(card: CardConfig) = client.writeTerrazzoCustomCard(card)

        override suspend fun writing(cardType: String) = client.terrazzoCustomCardWriting(cardType)

        override suspend fun choose(fingerprint: String, designId: String?) =
          client.setTerrazzoDesignSelection(fingerprint, designId)
      },
      offline?.customCards(config.baseUrl),
    )

  /** An integration too old for `terrazzo/info`, or none, offers nothing. */
  private suspend fun offersCustomCards(): Boolean =
    try {
      client.terrazzoInfo().capabilities.customCards != null
    } catch (_: HaCommandException) {
      false
    }

  suspend fun accessToken(): String = accessTokenProvider?.invoke() ?: config.accessToken

  suspend fun close() {
    pictures.close()
    client.close()
  }

  private companion object {
    const val SNAPSHOT_SAVE_INTERVAL_MS = 60_000L
  }
}

/**
 * The shared dashboard application runs on Android, desktop and Wasm.
 *
 * @param startInDrafts opens on every dashboard's waiting drafts instead of a dashboard: the page
 *   of Home Assistant's **Drafts** sidebar item.
 * @param startOnWallPanel opens on the wall panel with this id, or on the first one if blank,
 *   instead of a dashboard: where a panel's device page in Home Assistant leads.
 * @param registerReturnHome hands the host a callback that goes back to the starting dashboard, its
 *   first view and the top of the page. The Home Assistant panel calls it on a wall panel left
 *   idle.
 * @param signInWithHomeAssistant starts the host's own Home Assistant sign-in (browser OAuth) for
 *   the entered server address. When null, only a long-lived access token is offered.
 * @param localHttp whether an `http://` address on the home network can be signed in to, as well as
 *   `https://`: not from a web page.
 * @param signInBusy disables connection controls while the host awaits browser sign-in.
 * @param signInError a host sign-in failure, shown even while advanced options are collapsed.
 * @param onCancelSignIn cancels the host's pending browser sign-in.
 * @param onSignOut lets the host forget a sign-in it remembers.
 * @param hostTheme the host page's theme (Home Assistant's, in the panel): light or dark, and the
 *   colors the `classic` card style draws the app in. Null follows the system's light or dark.
 * @param isFullScreen whether the host currently shows the app full screen.
 * @param onToggleFullScreen enters or leaves full screen; null hides the header's button.
 * @param reportsWebOrigin tells the Terrazzo integration, once a connection is ready, that this
 *   page on another site signed in, so HA can be asked to allow it to load images (CORS). Only a
 *   page outside Home Assistant sets it.
 * @param offlineCache keeps the dashboard list, each dashboard and the last states between runs, so
 *   a start with Home Assistant unreachable draws the last good dashboard instead of a spinner. The
 *   desktop app passes a file-backed `OfflineCacheStorage`; null keeps nothing.
 * @param designToken the person's device token for the card design server, when the host keeps one:
 *   a dashboard card that names one of their private `user:` designs (`design_id:`) is fetched with
 *   it ([loadUserDesign]). Null, or a blank token, draws such a card's fallback, and its notice
 *   says to sign in.
 * @param desktopStyle the desktop app's font and the system's light or dark; null on every other
 *   host, which keeps Material's type and touch-sized targets.
 * @param chatAudio the computer's microphone and speakers, for talking in the home chat; null
 *   leaves it typed.
 * @param cameraVideo plays cameras' WebRTC video, for cards with `camera_view: live`; null draws
 *   Home Assistant's still for them.
 */
@Composable
fun TerrazzoMultiplatformApp(
  hostedConfig: HaConfig? = null,
  hostedAccessToken: (suspend () -> String)? = null,
  initialDashboardPath: String? = null,
  initialDashboardPinned: Boolean = false,
  initialViewPath: String? = null,
  initialDraft: String? = null,
  startInDrafts: Boolean = false,
  startOnWallPanel: String? = null,
  onViewPathChanged: ((String) -> Unit)? = null,
  onOpenHostMenu: (() -> Unit)? = null,
  hostedAction: ((String) -> Boolean)? = null,
  registerReturnHome: ((() -> Unit) -> Unit)? = null,
  signInWithHomeAssistant: ((String) -> Unit)? = null,
  localHttp: Boolean = false,
  signInBusy: Boolean = false,
  signInError: String? = null,
  onCancelSignIn: (() -> Unit)? = null,
  onSignOut: (suspend () -> Unit)? = null,
  hostTheme: HostTheme? = null,
  isFullScreen: Boolean = false,
  onToggleFullScreen: (() -> Unit)? = null,
  settingsStorageLabel: String? = null,
  signInStorageLabel: String? = null,
  reportsWebOrigin: Boolean = false,
  desktopCommands: DesktopCommands? = null,
  offlineCache: OfflineCacheStore? = null,
  designToken: (suspend () -> String)? = null,
  desktopStyle: DesktopStyle? = null,
  chatAudio: ChatAudio? = null,
  cameraVideo: CameraVideoPlayer? = null,
) {
  val dark = hostTheme?.dark ?: desktopStyle?.darkTheme ?: isSystemInDarkTheme()
  // App-wide, so the chrome and every dashboard share one look. Chosen in Settings and kept across
  // launches, so a wall panel comes back in the style it was set to.
  val settings = remember { appSettings() }
  var cardStyle by remember {
    // Home Assistant's own look on the desktop, which every converter draws and which matches the
    // app's built-in cards; Classic's converted cards are Material's lilac beside them.
    mutableStateOf(
      storedCardStyle(settings, if (desktopStyle != null) "home-assistant" else "classic"),
    )
  }
  AppChromeTheme(cardStyle, dark, hostTheme, desktopStyle) {
    var connection by remember {
      mutableStateOf(
        hostedConfig?.let { AppConnection(it, hostedAccessToken, hostedAction, offlineCache) },
      )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var signOutFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val active = connection
    val cameraVideos =
      remember(active, cameraVideo) {
        if (active == null || cameraVideo == null) null
        else
          CameraVideos(
            scope,
            active.client.state.map { it == ee.schimke.ha.client.HaClient.ConnectionState.Ready },
          ) { entityId, onFrame ->
            cameraVideo.play(active.client.cameraWebRtc, entityId, onFrame)
          }
      }
    // Cards may name a font the design server serves (Rugged Digital's Digital-7); every card
    // player under the app resolves it here, and draws again when it arrives. This host keeps no
    // design server of its own, so it fetches the public one's on each start.
    LaunchedEffect(Unit) {
      val store = ee.schimke.ha.design.InMemoryFontStore()
      val fetched = runCatching {
        ee.schimke.ha.client.design.DesignFonts.refresh(
          ee.schimke.ha.client.design.DesignFonts.PUBLIC_SERVER,
          store,
        )
      }
      if (fetched.getOrDefault(false)) {
        ee.schimke.ha.rc.HaFontLibrary.install(
          ee.schimke.ha.client.design.DesignFonts.cached(store),
        )
      }
    }
    val fontFaces by ee.schimke.ha.rc.HaFontLibrary.faces.collectAsState()
    val googleFonts = rememberGoogleCardFonts()
    androidx.compose.runtime.CompositionLocalProvider(
      LocalCameraVideos provides cameraVideos,
      LocalRcTypefaceLoader provides
        remember(fontFaces, desktopStyle) {
          // A card that names no font takes the app's, so the two read as one page.
          val own = desktopStyle?.cardFaces.orEmpty()
          googleFonts.over(
            ee.schimke.ha.rc.HaFontLibrary.loader(
              if (own.isEmpty()) fontFaces else mapOf(DEFAULT_CARD_FAMILY to own) + fontFaces,
            ),
          )
        },
    ) {
      Surface(Modifier.fillMaxSize()) {
        if (active == null) {
          ConnectionScreen(
            busy = busy || signInBusy,
            error = if (signInBusy) null else error ?: signInError,
            signIn =
              signInWithHomeAssistant?.let { signIn ->
                { server ->
                  error = null
                  signIn(server)
                }
              },
            signingIn = signInBusy,
            cancelSignIn = onCancelSignIn,
            localHttp = localHttp,
          ) { url, token ->
            scope.launch {
              busy = true
              error = null
              val candidate =
                AppConnection(HaConfig(url.trimEnd('/'), token), offline = offlineCache)
              try {
                candidate.client.connect()
                connection = candidate
              } catch (e: CancellationException) {
                withContext(NonCancellable) { candidate.close() }
                throw e
              } catch (e: Exception) {
                withContext(NonCancellable) { candidate.close() }
                error = "Could not connect. Check the address, token, and network access."
              } finally {
                busy = false
              }
            }
          }
        } else {
          key(active) {
            LaunchedEffect(active) {
              try {
                kotlinx.coroutines.awaitCancellation()
              } finally {
                withContext(NonCancellable) { active.close() }
              }
            }
            if (reportsWebOrigin && active.hosted) {
              // On every connection, not just the first: the repair it raises doesn't survive an HA
              // restart, and a report can fail while the connection drops.
              LaunchedEffect(active) {
                active.client.state
                  .filter { it == HaClient.ConnectionState.Ready }
                  .collect {
                    // Without the integration, or on an older one, there is nothing to ask.
                    runCatching { active.client.reportTerrazzoWebOrigin() }
                      .onFailure { if (it is CancellationException) throw it }
                  }
              }
            }
            DashboardShell(
              active,
              initialDashboardPath,
              initialDashboardPinned = initialDashboardPinned,
              initialViewPath = initialViewPath,
              initialDraft = initialDraft,
              startInDrafts = startInDrafts,
              startOnWallPanel = startOnWallPanel,
              onViewPathChanged = onViewPathChanged,
              onOpenHostMenu = onOpenHostMenu,
              registerReturnHome = registerReturnHome,
              designToken = designToken,
              signInRemembered = active.hosted && onSignOut != null,
              onSignOut = {
                if (!signingOut) {
                  signingOut = true
                  scope.launch {
                    try {
                      onSignOut?.invoke()
                      CardAgentSessions.clear()
                      // The next person to sign in to this server must not see this user's
                      // cached dashboards and states.
                      offlineCache?.let { store ->
                        withContext(Dispatchers.Default) {
                          store.clearInstance(active.config.baseUrl)
                        }
                      }
                      connection = null
                    } catch (e: CancellationException) {
                      throw e
                    } catch (_: Exception) {
                      signOutFailed = true
                    } finally {
                      signingOut = false
                    }
                  }
                }
              },
              cardStyle = cardStyle,
              onCardStyle = {
                cardStyle = it
                settings?.set(CARD_STYLE_KEY, it)
              },
              dark = dark,
              isFullScreen = isFullScreen,
              onToggleFullScreen = onToggleFullScreen,
              settingsStorageLabel = settingsStorageLabel,
              signInStorageLabel = signInStorageLabel,
              chatAudio = chatAudio,
              desktopCommands = desktopCommands,
            )
          }
        }
      }
      if (signOutFailed) {
        AlertDialog(
          onDismissRequest = { signOutFailed = false },
          title = { Text("Could not sign out") },
          text = {
            Text("Your saved sign-in could not be removed. Check your connection and try again.")
          },
          confirmButton = { TextButton(onClick = { signOutFailed = false }) { Text("OK") } },
        )
      }
    }
  }
}

@Composable
internal fun ConnectionScreen(
  busy: Boolean,
  error: String?,
  signIn: ((String) -> Unit)?,
  signingIn: Boolean = false,
  cancelSignIn: (() -> Unit)? = null,
  /** Whether this app can reach `http://` on the home network ([validServerUrl]). */
  localHttp: Boolean = false,
  connect: (String, String) -> Unit,
) {
  val urlState = androidx.compose.foundation.text.input.rememberTextFieldState()
  // Credentials intentionally never enter saved state or browser localStorage.
  val tokenState = remember { androidx.compose.foundation.text.input.TextFieldState() }
  val url = serverAddress(urlState.text.toString(), localHttp)
  val token = tokenState.text.toString()
  var advanced by rememberSaveable { mutableStateOf(false) }
  Scaffold(topBar = { TopAppBar(title = { Text("Terrazzo") }) }) { padding ->
    Column(
      Modifier.padding(padding)
        .consumeWindowInsets(padding)
        .padding(24.dp)
        .widthIn(max = 560.dp)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text("Connect to Home Assistant", style = MaterialTheme.typography.headlineMedium)
      OutlinedTextField(
        state = urlState,
        label = { Text("Home Assistant address") },
        placeholder = {
          Text(if (localHttp) "http://homeassistant.local:8123" else "https://home.example.com")
        },
        // Said here, or an address that can't be used only leaves the button dead.
        supportingText = {
          Text(
            serverUrlProblem(url, localHttp)?.takeIf { url.substringAfter("://").isNotBlank() }
              ?: if (localHttp) "The address you open Home Assistant with in a browser."
              else "The https address you open Home Assistant with in a browser.",
          )
        },
        lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
      )
      if (signIn != null) {
        Button(
          onClick = { signIn(url.trimEnd('/')) },
          enabled = !busy && validServerUrl(url, localHttp),
        ) {
          Text(if (signingIn) "Waiting for browser…" else "Sign in with Home Assistant")
        }
        Text("Sign in securely in your browser.", style = MaterialTheme.typography.bodySmall)
        if (signingIn && cancelSignIn != null) {
          TextButton(onClick = cancelSignIn) { Text("Cancel sign-in") }
        }
        TextButton(onClick = { advanced = !advanced }, enabled = !busy) {
          Text(if (advanced) "Hide advanced options" else "Advanced options")
        }
      }
      error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
      if (signIn == null || advanced) {
        androidx.compose.material3.OutlinedSecureTextField(
          state = tokenState,
          label = { Text("Long-lived access token") },
          enabled = !busy,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          "Create a long-lived access token in your Home Assistant profile." +
            if (localHttp) "" else " Use an HTTPS server address.",
          style = MaterialTheme.typography.bodySmall,
        )
        Button(
          onClick = { connect(url, token.trim()) },
          enabled = !busy && validServerUrl(url, localHttp) && token.isNotBlank(),
        ) {
          Text(if (busy) "Connecting…" else "Connect")
        }
      }
      ReportFeedbackButton()
    }
  }
}

@Composable
private fun DashboardShell(
  connection: AppConnection,
  initialDashboardPath: String?,
  initialDashboardPinned: Boolean = false,
  initialViewPath: String? = null,
  initialDraft: String? = null,
  startInDrafts: Boolean = false,
  startOnWallPanel: String? = null,
  onViewPathChanged: ((String) -> Unit)? = null,
  onOpenHostMenu: (() -> Unit)? = null,
  registerReturnHome: ((() -> Unit) -> Unit)?,
  designToken: (suspend () -> String)? = null,
  signInRemembered: Boolean,
  onSignOut: () -> Unit,
  cardStyle: String,
  onCardStyle: (String) -> Unit,
  dark: Boolean,
  isFullScreen: Boolean,
  onToggleFullScreen: (() -> Unit)?,
  settingsStorageLabel: String?,
  signInStorageLabel: String?,
  desktopCommands: DesktopCommands?,
  chatAudio: ChatAudio? = null,
) {
  var list by remember {
    mutableStateOf(
      connection.offline?.dashboards(connection.config.baseUrl)?.let {
        DashboardListState.Ready(it)
      } ?: DashboardListState.Loading,
    )
  }
  // Bumped to read the list again: a dashboard the dashboard agent built was just created.
  var dashboardListGeneration by remember(connection) { mutableIntStateOf(0) }
  var home by remember { mutableStateOf<NavKey>(DashboardDestination(initialDashboardPath)) }
  // An agent's link to a draft opens on it, over the dashboard it goes back to. The host's drafts
  // page is the inbox alone, and its wall panels page the panels: its dashboards are Home
  // Assistant's own.
  val stack = remember {
    val start =
      when {
        startInDrafts -> DraftInboxDestination
        startOnWallPanel != null -> WallPanelsDestination(startOnWallPanel)
        else -> home
      }
    mutableStateListOf(start).apply {
      initialDraft?.let { add(DraftLinkDestination(it)) }
    }
  }
  var startupResolved by remember {
    mutableStateOf(initialDashboardPath != null || initialDashboardPinned)
  }
  LaunchedEffect(list) {
    val ready = list as? DashboardListState.Ready ?: return@LaunchedEffect
    if (!startupResolved) {
      // A new Home Assistant has no dashboard of its own saved: start on the ready-made ones. Not
      // settled yet, so that a dashboard made meanwhile in Home Assistant opens once it is listed.
      val none = ready.dashboards.isEmpty()
      val route =
        if (none) StartersDestination
        else DashboardDestination(preferredDashboardPath(ready.dashboards, null))
      if (stack.firstOrNull() == home && stack.first() != DraftInboxDestination) stack[0] = route
      home = route
      startupResolved = !none
    }
  }
  // Bumped to drop every screen's saved state (selected view, scroll) when returning home.
  var homeVisit by remember { mutableIntStateOf(0) }
  var states by
    remember(connection) {
      mutableStateOf(connection.offline?.snapshot(connection.config.baseUrl, null) ?: HaSnapshot())
    }
  val snapshot = states.inThisWindow()
  var connectionError by remember(connection) { mutableStateOf<String?>(null) }
  var designServer by remember { mutableStateOf("https://ha.coo.ee") }
  // Opt-in template usage: once a launch (and when the server setting settles on a new value),
  // send the finished days. The delay restarts on every keystroke in the server field.
  LaunchedEffect(designServer) {
    delay(10_000)
    AppCardUsage.upload(designServer)
  }
  // One subscription per connection, surviving navigation between dashboard views.
  LaunchedEffect(connection) {
    while (true) {
      connection.client.state.first { it != HaClient.ConnectionState.Ready }
      try {
        connection.client.connect()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        connectionError = "Connection lost. Retrying…"
        delay(2_000)
      }
    }
  }
  LaunchedEffect(connection) {
    connection.client.state.collectLatest { state ->
      if (state == HaClient.ConnectionState.Ready) {
        try {
          val events = connection.client.subscribeEvents("state_changed")
          stateSnapshots(events) { connection.client.snapshotWithDevices() }
            .collect {
              states = it
              connectionError = null
              connection.keepSnapshot(it)
            }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          connectionError = "Connection lost. Retrying…"
          connection.client.disconnect()
        }
      } else connectionError = "Connection lost. Retrying…"
    }
  }
  LaunchedEffect(connection, dashboardListGeneration) {
    connection.client.state.collectLatest { state ->
      if (state != HaClient.ConnectionState.Ready) return@collectLatest
      try {
        val dashboards = connection.client.listRenderableDashboards()
        list = DashboardListState.Ready(dashboards)
        connection.keep { it.putDashboards(connection.config.baseUrl, dashboards) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // A list already shown (from the offline cache, or an earlier read) stays.
        if (list !is DashboardListState.Ready) {
          list =
            DashboardListState.Error("Could not load dashboards. Will retry after reconnecting.")
        }
      }
    }
  }
  // The terrazzo/info handshake: whether the integration is here, and what it offers this user.
  var integration by remember(connection) { mutableStateOf<TerrazzoIntegration?>(null) }
  // Edit sessions need the Terrazzo integration, which serves the panel itself: when it offers
  // them to this user (`edit`), or is older than the handshake, which offered them to everyone.
  val editSessions = integration.let {
    (it is TerrazzoIntegration.Installed && it.info.capabilities.edit != null) ||
      it is TerrazzoIntegration.TooOld
  }
  // With a dashboard agent answering, Edit opens a chat with it; the manual editor stays in the
  // menu, and the design server relay is off (the agent answers every session).
  var dashboardAgent by remember(connection) { mutableStateOf(DashboardAgent.Off) }
  val uriHandler = LocalUriHandler.current
  var privateDesignServer by remember(connection) { mutableStateOf(false) }
  var dashboardRefreshGeneration by remember(connection) { mutableIntStateOf(0) }
  var setupCheck by remember(connection) { mutableIntStateOf(0) }
  var checking by remember(connection) { mutableStateOf(false) }
  var checkFailed by remember(connection) { mutableStateOf(false) }
  LaunchedEffect(connection, setupCheck) {
    connection.client.state.collectLatest { state ->
      if (state != HaClient.ConnectionState.Ready) {
        checking = false
        checkFailed = true
        return@collectLatest
      }
      checking = true
      checkFailed = false
      val found =
        try {
          connection.client.detectTerrazzo()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          checkFailed = true
          // Not known this time: keep what the last connection found.
          integration
        }
      integration = found
      // Each command is asked only when the integration offers it; an older one is tried.
      val offered = found.offers()
      dashboardAgent =
        if (offered?.agent == false) DashboardAgent.Off
        else
          try {
            connection.client.terrazzoDashboardAgent()
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            checkFailed = true
            dashboardAgent
          }
      checking = false
      privateDesignServer =
        offered?.designServer != false &&
          try {
            (connection.client.terrazzoDesignServer()["available"] as? JsonPrimitive)
              ?.booleanOrNull == true
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            false
          }
    }
  }
  fun select(route: NavKey) {
    stack.clear()
    stack.add(route)
  }
  // A view a card's link asked for, until its dashboard shows it.
  var linkedView by remember(connection) { mutableStateOf<DashboardLink?>(null) }
  fun openLink(payload: String): Boolean {
    val dashboards = (list as? DashboardListState.Ready)?.dashboards ?: return false
    val link = dashboardLink(payload, dashboards) ?: return false
    linkedView = link
    if (stack.lastOrNull() != DashboardDestination(link.dashboard))
      select(DashboardDestination(link.dashboard))
    return true
  }
  val currentDestination = stack.lastOrNull()
  // What the home calls itself, for the desktop's sidebar and Settings.
  var homeName by remember(connection) { mutableStateOf<String?>(null) }
  LaunchedEffect(connection) {
    connection.client.state.first { it == HaClient.ConnectionState.Ready }
    try {
      homeName = connection.client.fetchConfig().locationName
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // It is only a name: the sidebar says "Home".
    }
  }
  var findingDevice by remember(connection) { mutableStateOf(false) }
  var newDashboard by remember(connection) { mutableStateOf(false) }
  // The device the open dashboard shows details of: from its cards, or from the search.
  var detailsOf by remember(connection) { mutableStateOf<String?>(null) }
  // The home chat, one for the window: it stays beside whichever dashboard is open. With a
  // Terrazzo from before it in Home Assistant there is only the dashboard chat.
  val homeChat = rememberWindowHomeChat(connection.client)
  val homeChatAvailable = dashboardAgent.chatAvailable && dashboardAgent.homeChat
  // What the open dashboard shows, for the chats to tell the agent.
  val shownView = remember(connection) { ShownView() }
  fun editing() =
    stack.lastOrNull() is DashboardEditDestination || stack.lastOrNull() is AgentEditDestination
  val navigationEnabled = !editing()
  DisposableEffect(desktopCommands) { onDispose { desktopCommands?.clear() } }
  SideEffect {
    desktopCommands?.bind(
      home =
        if (navigationEnabled)
          ({
            if (!editing()) {
              select(home)
              homeVisit++
            }
          })
        else null,
      settings =
        if (navigationEnabled)
          ({
            if (!editing() && stack.lastOrNull() != SettingsDestination) select(SettingsDestination)
          })
        else null,
      edit =
        if (currentDestination is DashboardDestination)
          ({
            (stack.lastOrNull() as? DashboardDestination)?.let {
              stack.add(
                if (dashboardAgent.enabled) AgentEditDestination(it.path)
                else DashboardEditDestination(it.path),
              )
            }
          })
        else null,
      find = if (currentDestination is DashboardDestination) ({ findingDevice = true }) else null,
      chat = if (homeChatAvailable && navigationEnabled) homeChat::toggle else null,
    )
  }
  val currentOnViewPathChanged by rememberUpdatedState(onViewPathChanged)
  DisposableEffect(registerReturnHome) {
    registerReturnHome?.invoke {
      // A wall panel returns home after a while unused, but never out of an edit.
      if (stack.lastOrNull() !is DashboardEditDestination) {
        select(home)
        currentOnViewPathChanged?.invoke("")
        homeVisit++
      }
    }
    onDispose { registerReturnHome?.invoke {} }
  }
  val designs =
    remember(designServer, privateDesignServer, designToken) {
      DesignSources(designServer, privateDesignServer, designToken)
    }
  // Every dashboard's waiting drafts; read again on each move, such as back from applying one.
  val draftInbox =
    rememberDraftInbox(
      if (editSessions) connection.client.agentEdits else null,
      (list as? DashboardListState.Ready)?.dashboards.orEmpty(),
      refreshKey = currentDestination,
    )
  // Read once and shared by the list and the preview opened from it, only while one is shown.
  val starters =
    if (stack.any { it is StartersDestination || it is StarterDestination })
      rememberStarterDashboards(connection to (connectionError == null)) {
        connection.client.starterSnapshot()
      }
    else null
  // Settings and full screen sit in each screen's header; the dashboard title switches dashboards.
  val draftsAction =
    @Composable {
      DraftInboxButton(draftInbox) {
        if (stack.lastOrNull() != DraftInboxDestination) stack.add(DraftInboxDestination)
      }
    }
  val appActions =
    @Composable {
      HeaderActions(
        // The desktop's sidebar has Settings.
        onSettings =
          if (desktopCommands != null) null
          else ({ if (stack.lastOrNull() != SettingsDestination) stack.add(SettingsDestination) }),
        isFullScreen = isFullScreen,
        onToggleFullScreen = onToggleFullScreen,
      )
    }
  val headerActions: @Composable RowScope.() -> Unit = {
    draftsAction()
    appActions()
  }
  Row(Modifier.fillMaxSize()) {
    if (desktopCommands != null) {
      DesktopDashboardSidebar(
        list = list,
        currentPath = (currentDestination as? DashboardDestination)?.path,
        showingDashboard = currentDestination is DashboardDestination,
        showingSettings = currentDestination == SettingsDestination,
        enabled = navigationEnabled,
        onDashboard = { path ->
          if (!editing() && stack.lastOrNull() != DashboardDestination(path))
            select(DashboardDestination(path))
        },
        onSettings = {
          if (!editing() && stack.lastOrNull() != SettingsDestination) select(SettingsDestination)
        },
        homeName = homeName,
        connected = connectionError == null,
        onReadyMade = {
          if (!editing() && stack.lastOrNull() != StartersDestination)
            stack.add(StartersDestination)
        },
        onNewDashboard = if (dashboardAgent.enabled) ({ newDashboard = true }) else null,
      )
    }
    if (newDashboard)
      NewDashboardChooser(
        connection.client.agentEdits,
        dashboardAgent,
        onDismiss = { newDashboard = false },
        onOpen = {
          newDashboard = false
          stack.add(AgentEditDestination(it.urlPath, it.id))
        },
      )
    if (findingDevice && currentDestination is DashboardDestination)
      DeviceSearchDialog(
        snapshot,
        onOpen = {
          findingDevice = false
          detailsOf = it
        },
        onDismiss = { findingDevice = false },
      )
    // The agent's cards: drawn as the dashboard draws them, live.
    val chatCards = rememberChatCards(connection, snapshot)
    val chatCardRenderer = rememberChatCardRenderer(connection, chatCards, designs, cardStyle, dark)
    chatCards.Prompts()
    var homeChatDocked by rememberSaveable { mutableStateOf(true) }
    val onDashboard = currentDestination as? DashboardDestination
    val over = onDashboard?.let {
      ChatOver(it.path, ChatScreen.of(shownView.on(it.path), snapshot))
    }
    SideEffect { homeChat.over = { over } }
    // Acts on what the agent says would help it, for either chat.
    val adviceHost =
      AdviceHost(
        open = { uriHandler.openUri(connection.config.baseUrl.trimEnd('/') + it) },
        fix = {
          connection.client.terrazzoFixAgent(it)
          setupCheck++ // Reads the agent again.
        },
      )
    val chatShown = homeChatAvailable && navigationEnabled
    val voice = rememberWindowVoice(homeChat, connection.client, chatAudio, chatShown)
    DashboardWithChat(
      homeChat.state,
      homeChatDocked,
      Modifier.weight(1f).fillMaxHeight(),
      shown = chatShown,
      chat = { chatModifier, docked, canDock ->
        if (chatShown)
          HomeChatPane(
            dashboardAgent,
            homeChat,
            chatCardRenderer,
            chatModifier,
            docked,
            onDockedChange = if (canDock) ({ homeChatDocked = it }) else null,
            prompts =
              over?.screen?.entityIds?.let { ids ->
                quickPrompts(ids.mapNotNull { snapshot.states[it] }, unlocked = true)
              },
            connected = connectionError == null,
            voice = voice,
            advice = adviceHost,
            onOpenDraft = { stack.add(DraftLinkDestination(it)) },
            onOpenSettings = { uriHandler.openUri(connection.config.baseUrl.trimEnd('/') + it) },
          )
      },
      content = { screenModifier ->
        key(homeVisit) {
          val motionScheme = MaterialTheme.motionScheme
          NavDisplay(
            modifier = screenModifier,
            backStack = stack,
            onBack = { if (stack.size > 1) stack.removeLastOrNull() },
            transitionSpec = {
              androidx.compose.animation.fadeIn(motionScheme.fastEffectsSpec()) togetherWith
                androidx.compose.animation.fadeOut(motionScheme.fastEffectsSpec())
            },
            popTransitionSpec = {
              androidx.compose.animation.fadeIn(motionScheme.fastEffectsSpec()) togetherWith
                androidx.compose.animation.fadeOut(motionScheme.fastEffectsSpec())
            },
            predictivePopTransitionSpec = {
              androidx.compose.animation.fadeIn(motionScheme.fastEffectsSpec()) togetherWith
                androidx.compose.animation.fadeOut(motionScheme.fastEffectsSpec())
            },
            entryProvider =
              entryProvider {
                entry<DashboardsDestination> {
                  HiddenWhileLeaving {
                    Scaffold(
                      topBar = {
                        TopAppBar(
                          title = { Text("Dashboards") },
                          navigationIcon = {
                            onOpenHostMenu?.let { openMenu ->
                              IconButton(onClick = openMenu) {
                                Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                              }
                            }
                          },
                          actions = headerActions,
                        )
                      },
                    ) { padding ->
                      Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
                        DashboardPickerScreen(
                          list,
                          onDashboardPicked = { target -> stack.add(DashboardDestination(target)) },
                          header =
                            if (dashboardAgent.enabled)
                              ({
                                NewDashboardSessions(
                                  connection.client.agentEdits,
                                  dashboardAgent,
                                  onOpen = { stack.add(AgentEditDestination(it.urlPath, it.id)) },
                                  modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                                )
                              })
                            else null,
                        )
                      }
                    }
                  }
                }
                entry<StartersDestination> {
                  HiddenWhileLeaving {
                    val first = stack.firstOrNull() == StartersDestination
                    Scaffold(
                      topBar = {
                        TopAppBar(
                          title = { Text(if (first) "Terrazzo" else "Ready-made dashboards") },
                          navigationIcon = {
                            if (!first)
                              IconButton(onClick = { stack.removeLastOrNull() }) {
                                Icon(
                                  Icons.AutoMirrored.Filled.ArrowBack,
                                  contentDescription = "Back",
                                )
                              }
                            else
                              onOpenHostMenu?.let { openMenu ->
                                IconButton(onClick = openMenu) {
                                  Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                                }
                              }
                          },
                          actions = headerActions,
                        )
                      },
                    ) { padding ->
                      StarterDashboardList(
                        starters ?: StarterDashboardsState.Loading,
                        onOpen = { stack.add(StarterDestination(it)) },
                        firstRun = first,
                        contentPadding = padding,
                      )
                    }
                  }
                }
                entry<StarterDestination> { route ->
                  HiddenWhileLeaving {
                    val preview = rememberDraftPreview(connection, designs, cardStyle, dark)
                    val ready = starters as? StarterDashboardsState.Ready
                    val starter = ready?.starters?.find { it.kind == route.kind }
                    if (starter != null)
                      StarterDashboardPreview(
                        starter,
                        ready.snapshot,
                        add = { connection.client.addStarterDashboard(it) },
                        onAdded = { path ->
                          // The first one is home from now on.
                          if (home == StartersDestination) home = DashboardDestination(path)
                          startupResolved = true
                          dashboardListGeneration++
                          select(DashboardDestination(path))
                        },
                        onBack = { if (stack.size > 1) stack.removeLastOrNull() },
                      ) { dashboard, home, padding ->
                        DashboardContent(
                          dashboard,
                          path = null,
                          home,
                          Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                        ) { _, card ->
                          preview(card, home)
                        }
                      }
                  }
                }
                entry<SettingsDestination> {
                  HiddenWhileLeaving {
                    Scaffold(
                      topBar = {
                        TopAppBar(
                          title = { Text("Settings") },
                          navigationIcon = {
                            if (stack.size > 1)
                              IconButton(onClick = { stack.removeLastOrNull() }) {
                                Icon(
                                  Icons.AutoMirrored.Filled.ArrowBack,
                                  contentDescription = "Back",
                                )
                              }
                          },
                        )
                      },
                    ) { padding ->
                      SettingsPage(
                        homeName = homeName,
                        address = connection.config.baseUrl,
                        integration = integration,
                        signInNote =
                          signInStorageLabel
                            ?: if (signInRemembered)
                              "This browser remembers your Home Assistant sign-in until you sign out."
                            else "Access tokens are kept only for this session.",
                        onSignOut = onSignOut,
                        cardStyle = cardStyle,
                        onCardStyle = onCardStyle,
                        settingsStorageLabel = settingsStorageLabel,
                        designServer = designServer,
                        onDesignServer = { designServer = it },
                        modifier =
                          Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                        onWallPanels =
                          (integration as? TerrazzoIntegration.Installed)
                            ?.info
                            ?.capabilities
                            ?.wallPanels
                            ?.let { { stack.add(WallPanelsDestination()) } },
                      )
                    }
                  }
                }
                entry<WallPanelsDestination> { route ->
                  val opened = stack.firstOrNull() == route
                  HiddenWhileLeaving {
                    WallPanelsScreen(
                      connection.client.wallPanels,
                      onBack = if (opened) null else ({ stack.removeLastOrNull() }),
                      initialPanel = route.panelId,
                      onOpenHostMenu = onOpenHostMenu.takeIf { opened },
                    )
                  }
                }
                entry<DashboardDestination> { route ->
                  HiddenWhileLeaving {
                    var customizing by rememberSaveable(route.path) { mutableStateOf(false) }
                    var setupOpen by remember { mutableStateOf(false) }
                    // The dashboard chat: Home Assistant's agent, told which view is on screen.
                    val chat =
                      rememberDashboardChat(connection.client, route.path) {
                        text,
                        urlPath,
                        view,
                        entityIds,
                        conversationId,
                        sessionId ->
                        // Web and desktop draw Terrazzo's cards (ChatCards, their taps checked) and
                        // A2UI's basic components.
                        connection.client.terrazzoAssist(
                          text,
                          urlPath,
                          view,
                          entityIds,
                          conversationId,
                          sessionId,
                          listOf(
                            ee.schimke.ha.client.a2ui.A2uiSurface.HA_CATALOG_ID,
                            ee.schimke.ha.client.a2ui.A2uiSurface.BASIC_CATALOG_ID,
                          ),
                        )
                      }
                    // The two chats share the room beside the dashboard.
                    LaunchedEffect(homeChat.state.open) {
                      if (homeChat.state.open) chat.open = false
                    }
                    if (setupOpen) {
                      val capabilities =
                        (integration as? TerrazzoIntegration.Installed)?.info?.capabilities
                      val base = connection.config.baseUrl.trimEnd('/')
                      @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
                      DashboardAgentSetup(
                        agent = dashboardAgent,
                        mcpEnabled = capabilities?.mcp?.enabled,
                        admin = capabilities?.editApply != null,
                        endpoint = "$base/api/terrazzo/mcp",
                        onConfigure = {
                          uriHandler.openUri("$base/config/integrations/integration/terrazzo")
                        },
                        onProvider = {
                          val settings =
                            dashboardAgent.setupUrl(base)?.takeIf {
                              dashboardAgent.setup == "tools"
                            }
                          uriHandler.openUri(settings ?: "$base/config/integrations")
                        },
                        onCopy = { clipboard.setText(AnnotatedString(it)) },
                        onCheck = { setupCheck++ },
                        checking = checking,
                        failed = checkFailed,
                        onStart = {
                          setupOpen = false
                          stack.add(AgentEditDestination(route.path))
                        },
                        onDismiss = { setupOpen = false },
                      )
                    }
                    Scaffold(
                      topBar = {
                        TopAppBar(
                          navigationIcon = {
                            onOpenHostMenu?.let { openMenu ->
                              IconButton(onClick = openMenu) {
                                Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                              }
                            }
                          },
                          title = {
                            if (desktopCommands != null)
                              Text(
                                (list as? DashboardListState.Ready)
                                  ?.dashboards
                                  ?.firstOrNull { it.urlPath == route.path }
                                  ?.title ?: "Dashboard",
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                              )
                            else
                              DashboardSwitcher(
                                (list as? DashboardListState.Ready)?.dashboards.orEmpty(),
                                route.path,
                                onSwitch = { target -> select(DashboardDestination(target)) },
                                onNewDashboard =
                                  if (dashboardAgent.enabled) ({ newDashboard = true }) else null,
                                onReadyMade = { stack.add(StartersDestination) },
                              )
                          },
                          actions = {
                            // First: it appears once drafts are read, and would push the buttons
                            // before it from under a finger.
                            draftsAction()
                            // Icons only, so a phone-width header keeps room for the dashboard
                            // switcher.
                            // Leaving customize mode stays one tap away.
                            if (customizing)
                              TextButton(onClick = { customizing = false }) {
                                Text("Done customizing")
                              }
                            if (desktopCommands != null)
                              FindDeviceButton(onClick = { findingDevice = true })
                            if (homeChatAvailable) AskAgentButton(dashboardAgent, homeChat)
                            DashboardMoreMenu(
                              onEdit = { stack.add(DashboardEditDestination(route.path)) },
                              // An external MCP agent can submit drafts even without HA chat.
                              onAskAgent =
                                when {
                                  // The header's button is about the home; this chat is about
                                  // changing
                                  // this dashboard. One pane at a time.
                                  homeChatAvailable && !customizing -> ({
                                      homeChat.state.open = false
                                      chat.open = true
                                    })
                                  editSessions && !(dashboardAgent.chatAvailable && !customizing) ->
                                    ({
                                      stack.add(AgentEditDestination(route.path))
                                    })
                                  else -> null
                                },
                              askAgentLabel =
                                when {
                                  homeChatAvailable && !customizing ->
                                    "Edit with ${dashboardAgent.name?.takeIf { it.isNotBlank() } ?: "your agent"}"
                                  dashboardAgent.enabled -> CHAT_WITH_AGENT
                                  else -> "Agent sessions"
                                },
                              onCustomize = if (customizing) null else ({ customizing = true }),
                              onSetUpAgent = if (editSessions) ({ setupOpen = true }) else null,
                              setUpAgentLabel = "Set up dashboard editing",
                            )
                            appActions()
                          },
                        )
                      },
                    ) { padding ->
                      val dashboardModifier =
                        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                      var chatDraft by remember(route.path) { mutableStateOf<String?>(null) }
                      val showDashboard: @Composable (Modifier) -> Unit = { shown ->
                        LiveDashboard(
                          connection,
                          route.path,
                          snapshot,
                          connectionError,
                          shown,
                          designServer,
                          cardStyle,
                          dark,
                          customizing,
                          dashboardRefreshGeneration,
                          privateDesignServer,
                          designToken = designToken,
                          initialViewPath =
                            if (route.path == initialDashboardPath) initialViewPath else null,
                          onViewPathChanged =
                            if (route.path == initialDashboardPath) onViewPathChanged else null,
                          onViewShown = { shownView.show(route.path, it) },
                          linkedView = linkedView?.takeIf { it.dashboard == route.path },
                          onLinkedViewShown = { linkedView = null },
                          onLink = ::openLink,
                          detailsOf = detailsOf,
                          onDetailsOf = { detailsOf = it },
                        )
                      }
                      // Docked beside the dashboard where there is room, by default: the chat is a
                      // place to work in, not a little window over it.
                      var chatDocked by rememberSaveable { mutableStateOf(true) }
                      DashboardWithChat(
                        chat,
                        chatDocked,
                        dashboardModifier,
                        shown = dashboardAgent.chatAvailable && !customizing,
                        content = { contentModifier ->
                          Box(contentModifier) {
                            if (editSessions && !customizing)
                              DashboardDraftEntry(
                                connection,
                                route.path,
                                snapshot,
                                designs,
                                cardStyle,
                                dark,
                                Modifier.fillMaxSize(),
                                onOpenSession = { id ->
                                  stack.add(AgentEditDestination(route.path, id))
                                },
                                onApplied = { dashboardRefreshGeneration++ },
                                focusSessionId = chatDraft,
                                onSessionShown = { chat.showSession(it) },
                                // The chat names what is on screen: the draft's view while it is
                                // drawn.
                                onViewShown = { shownView.show(route.path, it) },
                                current = showDashboard,
                              )
                            else showDashboard(Modifier.fillMaxSize())
                          }
                        },
                      ) { chatModifier, docked, canDock ->
                        if (dashboardAgent.chatAvailable && !customizing)
                          DashboardChat(
                            dashboardAgent,
                            chat,
                            screen = { ChatScreen.of(shownView.on(route.path), snapshot) },
                            onDraft = { chatDraft = it },
                            modifier = chatModifier,
                            docked = docked,
                            onDockedChange = if (canDock) ({ chatDocked = it }) else null,
                            haCard = chatCardRenderer,
                            advice = adviceHost,
                            // Drafts in the thread too, to apply in the conversation. No Continue
                            // in Claude: the Claude app's link is the Android app's alone.
                            drafts =
                              rememberChatDraftHost(
                                connection,
                                designs,
                                cardStyle,
                                dark,
                                snapshot,
                                onApplied = { dashboardRefreshGeneration++ },
                                onOpenSession = { id ->
                                  stack.add(AgentEditDestination(route.path, id))
                                },
                              ),
                            snapshot = snapshot,
                            onOpenSessions =
                              if (editSessions) ({ stack.add(AgentEditDestination(route.path)) })
                              else null,
                            resume =
                              rememberChatResume(
                                if (editSessions) connection.client.agentEdits else null,
                                route.path,
                              ),
                            onResume = {
                              stack.add(AgentEditDestination(route.path, it.sessionId))
                            },
                            askButton = !homeChatAvailable,
                          )
                      }
                    }
                  }
                }
                entry<DashboardEditDestination> { route ->
                  DashboardEditEntry(
                    connection,
                    route.path,
                    title =
                      (list as? DashboardListState.Ready)
                        ?.dashboards
                        ?.firstOrNull { it.urlPath == route.path }
                        ?.title,
                    snapshot = snapshot,
                    designs = designs,
                    cardStyle = cardStyle,
                    dark = dark,
                    onBack = { if (stack.size > 1) stack.removeLastOrNull() },
                  )
                }
                entry<DraftInboxDestination> {
                  val preview = rememberDraftPreview(connection, designs, cardStyle, dark)
                  val opened = stack.firstOrNull() == DraftInboxDestination
                  if (draftInbox != null)
                    DraftInboxScreen(
                      draftInbox,
                      snapshot,
                      onOpen = { stack.add(AgentEditDestination(it.urlPath, it.id)) },
                      onBack = if (opened) null else ({ stack.removeLastOrNull() }),
                      onOpenHostMenu = onOpenHostMenu.takeIf { opened },
                    ) { _, card ->
                      preview(card, snapshot)
                    }
                  // Opened on, it is here before the connection that lists the drafts.
                  else
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                      CircularProgressIndicator()
                    }
                }
                entry<DraftLinkDestination> { route ->
                  OpenDraftLink(
                    connection.client.agentEdits,
                    route.sessionId,
                    onFound = {
                      stack.remove(route)
                      stack.add(AgentEditDestination(it.urlPath, it.id))
                    },
                    onBack = { if (stack.size > 1) stack.removeLastOrNull() },
                  )
                }
                entry<AgentEditDestination> { route ->
                  AgentEditEntry(
                    connection,
                    route.path,
                    title =
                      (list as? DashboardListState.Ready)
                        ?.dashboards
                        ?.firstOrNull { it.urlPath == route.path }
                        ?.title,
                    snapshot = snapshot,
                    designs = designs,
                    cardStyle = cardStyle,
                    dark = dark,
                    dashboardAgent = dashboardAgent,
                    sessionId = route.sessionId,
                    onApplied = {
                      dashboardRefreshGeneration++
                      // A new dashboard is in the list once it's created.
                      dashboardListGeneration++
                    },
                    onBack = { if (stack.size > 1) stack.removeLastOrNull() },
                  )
                }
              },
          )
        }
      },
    )
  }
}

/** The renderer of the agent's cards, with caches of its own that last as long as the window. */
@Composable
private fun rememberChatCardRenderer(
  connection: AppConnection,
  cards: ChatCards,
  designs: DesignSources,
  cardStyle: String,
  dark: Boolean,
): ChatCardRenderer {
  val scope = rememberCoroutineScope()
  val videos = LocalCameraVideos.current
  return remember(connection, cards, designs, cardStyle, dark, videos) {
    chatCardRenderer(
      cards,
      connection,
      snapshot = { cards.snapshotNow() },
      designCache =
        DashboardLoadCache(
          scope,
          load =
            dashboardDesignLoader(connection, designs.server, designs.privateServer, designs.token),
        ),
      pictureCache =
        DashboardLoadCache(scope, capacity = 12) { key: EntityPictureKey ->
          videos.pictureOr(key) { decodeEntityPicture(connection.pictures.load(key)) }
        },
      cardStyle = cardStyle,
      dark = dark,
    )
  }
}

/** Which Terrazzo commands [this] answer offers; null to try each (unknown, or older). */
private class Offered(val agent: Boolean, val designServer: Boolean)

private fun TerrazzoIntegration?.offers(): Offered? =
  when (this) {
    is TerrazzoIntegration.Installed ->
      Offered(
        agent = info.capabilities.agent != null,
        designServer = info.capabilities.designServer != null,
      )
    TerrazzoIntegration.Absent,
    is TerrazzoIntegration.Unsupported -> Offered(agent = false, designServer = false)
    is TerrazzoIntegration.TooOld,
    null -> null
  }

/** [AgentEditScreen] with drafts drawn as the dashboard draws its cards, read-only. */
@Composable
private fun AgentEditEntry(
  connection: AppConnection,
  path: String?,
  title: String?,
  snapshot: HaSnapshot,
  designs: DesignSources,
  cardStyle: String,
  dark: Boolean,
  dashboardAgent: DashboardAgent,
  sessionId: String?,
  onApplied: () -> Unit,
  onBack: () -> Unit,
) {
  val preview = rememberDraftPreview(connection, designs, cardStyle, dark)
  // Home Assistant's own sessions, answered by its conversation agent.
  AgentEditScreen(
    edits = connection.client.agentEdits,
    urlPath = path,
    title = title,
    snapshot = snapshot,
    onBack = onBack,
    onApplied = onApplied,
    initialSessionId = sessionId,
    // The dashboard below shows the session's drafts as they come (DashboardDraftEntry).
    onDashboard = onBack,
    dashboardAgent = dashboardAgent,
  ) { _, card ->
    preview(card, snapshot)
  }
}

/**
 * The dashboard with an agent's draft drawn in place while an edit session on it is open, from this
 * device or another ([DashboardAgentDraft]); [current] otherwise.
 */
@Composable
private fun DashboardDraftEntry(
  connection: AppConnection,
  path: String?,
  snapshot: HaSnapshot,
  designs: DesignSources,
  cardStyle: String,
  dark: Boolean,
  modifier: Modifier,
  onOpenSession: (String) -> Unit,
  onApplied: () -> Unit,
  focusSessionId: String? = null,
  onSessionShown: ((String?) -> Unit)? = null,
  onViewShown: ((View) -> Unit)? = null,
  current: @Composable (Modifier) -> Unit,
) {
  val preview = rememberDraftPreview(connection, designs, cardStyle, dark)
  val sources = remember(connection) { listOf(connection.client.agentEdits) }
  DashboardAgentDraft(
    sources = sources,
    urlPath = path,
    snapshot = snapshot,
    onOpenSession = onOpenSession,
    onApplied = onApplied,
    modifier = modifier,
    renderCard = { _, card -> preview(card, snapshot) },
    focusSessionId = focusSessionId,
    onSessionShown = onSessionShown,
    onViewShown = onViewShown,
    current = current,
  )
}

/**
 * The dashboard chat's draft cards on this connection, drawn as [DashboardDraftEntry] draws drafts.
 */
@Composable
private fun rememberChatDraftHost(
  connection: AppConnection,
  designs: DesignSources,
  cardStyle: String,
  dark: Boolean,
  snapshot: HaSnapshot,
  onApplied: () -> Unit,
  onOpenSession: (String) -> Unit,
): ChatDraftHost {
  val preview = rememberDraftPreview(connection, designs, cardStyle, dark)
  val latestSnapshot by rememberUpdatedState(snapshot)
  val latestApplied by rememberUpdatedState(onApplied)
  val latestOpen by rememberUpdatedState(onOpenSession)
  return remember(connection, preview) {
    ChatDraftHost(
      connection.client.agentEdits,
      renderCard = { _, card -> preview(card, latestSnapshot) },
      onApplied = { latestApplied() },
      onOpenSession = { latestOpen(it) },
    )
  }
}

/** Where cards' designs come from, as [dashboardDesignLoader] takes them. */
private data class DesignSources(
  val server: String,
  /** This Home Assistant has a design server of its own. */
  val privateServer: Boolean,
  val token: (suspend () -> String)?,
)

/**
 * Cards drawn as the dashboard draws them (library designs, the person's private ones, entity
 * pictures), read-only: for drafts that aren't the dashboard yet, the editor's and an agent's.
 */
@Composable
private fun rememberDraftPreview(
  connection: AppConnection,
  designs: DesignSources,
  cardStyle: String,
  dark: Boolean,
): @Composable (CardConfig, HaSnapshot) -> Unit {
  val scope = rememberCoroutineScope()
  val designCache =
    remember(connection, designs) {
      DashboardLoadCache(
        scope,
        load =
          dashboardDesignLoader(connection, designs.server, designs.privateServer, designs.token),
      )
    }
  // The designs chosen for single cards in Home Assistant, as [LiveDashboard] draws them.
  val selections by
    produceState(emptyMap<String, String>(), connection, designs.privateServer) {
      if (designs.privateServer)
        try {
          value =
            connection.customCards.readSelections { connection.client.terrazzoDesignSelections() }
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // Drawn in the app's own designs, as the dashboard is while it can't read them.
        }
    }
  val videos = LocalCameraVideos.current
  val pictureCache =
    remember(connection, videos) {
      DashboardLoadCache(scope, capacity = 12) { key: EntityPictureKey ->
        videos.pictureOr(key) { decodeEntityPicture(connection.pictures.load(key)) }
      }
    }
  return remember(designCache, pictureCache, cardStyle, dark, selections) {
    { card, snapshot ->
      // A draft's own data: the saved dashboard may have no weather card to have asked for.
      val alone = remember(card) { Dashboard(views = listOf(View(cards = listOf(card)))) }
      val data = rememberDashboardData(connection.client, alone) { snapshot.states }
      AuthenticatedCard(
        card,
        remember(snapshot, data) { withDashboardData(snapshot, data) },
        connection.client,
        designCache,
        pictureCache,
        cardStyle,
        dark,
        onMoreInfo = {},
        onAction = {},
        onToggle = {},
        onService = { _, _, _ -> },
        readOnly = true,
        designSelections = selections,
        customCards = connection.customCards,
      )
    }
  }
}

/**
 * The full editor ([EditorScope.Full]) on [path]'s stored config. Saves are conditional writes as
 * this connection's user: Home Assistant refuses non-administrators and YAML dashboards, and says
 * so.
 */
@Composable
private fun DashboardEditEntry(
  connection: AppConnection,
  path: String?,
  title: String?,
  snapshot: HaSnapshot,
  designs: DesignSources,
  cardStyle: String,
  dark: Boolean,
  onBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val snackbars = remember { SnackbarHostState() }
  var edits by remember(connection, path) { mutableStateOf<DashboardEditSession?>(null) }
  var error by remember(connection, path) { mutableStateOf<String?>(null) }
  val preview = rememberDraftPreview(connection, designs, cardStyle, dark)
  LaunchedEffect(connection, path) {
    connection.client.state.first { it == HaClient.ConnectionState.Ready }
    try {
      val config = connection.client.fetchDashboardConfig(path)
      edits =
        DashboardEditSession(config) { expected, replacement ->
          connection.client.compareAndReplaceDashboardConfig(expected, replacement, path)
        }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      error =
        "This dashboard has no saved configuration to edit. Take control of it in Home " +
          "Assistant first."
    }
  }
  val loaded = edits
  if (loaded == null) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
      TextButton(onClick = onBack) { Text("Back") }
      error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        ?: CircularProgressIndicator()
    }
    return
  }
  DashboardDraftEditor(
    edits = loaded,
    title = title,
    snackbars = snackbars,
    onBack = onBack,
    onSaved = {},
    launch = { block -> scope.launch { block() } },
    scope = EditorScope.Full,
    entities = snapshot.states.values,
  ) { card ->
    preview(card.toCardConfig(), snapshot)
  }
}

/** The header's Settings button and full screen, each when the host has it here. */
@Composable
internal fun HeaderActions(
  onSettings: (() -> Unit)?,
  isFullScreen: Boolean,
  onToggleFullScreen: (() -> Unit)?,
) {
  if (onSettings != null)
    IconButton(onClick = onSettings) {
      Icon(Icons.Default.Settings, contentDescription = "Settings")
    }
  if (onToggleFullScreen != null)
    IconButton(onClick = onToggleFullScreen) {
      Icon(
        if (isFullScreen) ExitFullScreenIcon else FullScreenIcon,
        contentDescription = if (isFullScreen) "Exit full screen" else "Full screen",
      )
    }
}

/**
 * A dashboard's less frequent actions, behind one "More options" button: one entry per job. "Edit
 * dashboard" is the editor; [onAskAgent] leads only while the dashboard shows no "Ask <agent>"
 * button, and a new dashboard is made from the [DashboardSwitcher].
 */
@Composable
internal fun DashboardMoreMenu(
  onEdit: (() -> Unit)?,
  onAskAgent: (() -> Unit)?,
  onCustomize: (() -> Unit)?,
  askAgentLabel: String = "Ask your agent",
  /** An administrator's way to set the dashboard agent up, while it isn't. */
  onSetUpAgent: (() -> Unit)? = null,
  setUpAgentLabel: String = "Set up a chat agent",
) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { expanded = true }) {
      Icon(Icons.Filled.MoreVert, contentDescription = "More options")
    }
    DropdownMenu(expanded, { expanded = false }) {
      if (onAskAgent != null)
        DropdownMenuItem(
          text = { Text(askAgentLabel) },
          onClick = {
            expanded = false
            onAskAgent()
          },
        )
      if (onEdit != null)
        DropdownMenuItem(
          text = { Text("Edit dashboard") },
          trailingIcon = LocalDesktopStyle.current?.let { { Text(it.shortcuts.edit) } },
          onClick = {
            expanded = false
            onEdit()
          },
        )
      if (onSetUpAgent != null)
        DropdownMenuItem(
          text = { Text(setUpAgentLabel) },
          onClick = {
            expanded = false
            onSetUpAgent()
          },
        )
      if (onCustomize != null)
        DropdownMenuItem(
          text = { Text("Customize") },
          onClick = {
            expanded = false
            onCustomize()
          },
        )
    }
  }
}

/** The card style every dashboard draws in: a setting, kept until it is changed again. */
@Composable
internal fun CardStyleSetting(cardStyle: String, onCardStyle: (String) -> Unit) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("Card style", style = MaterialTheme.typography.bodyLarge)
    CardStyleMenu(cardStyle, onCardStyle)
  }
}

private val FullScreenIcon
  get() = MdiIcons[Mdi.Fullscreen]

private val ExitFullScreenIcon
  get() = MdiIcons[Mdi.FullscreenExit]

@Composable
private fun CardStyleMenu(cardStyle: String, onCardStyle: (String) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  val label = CARD_STYLES.firstOrNull { it.first == cardStyle }?.second ?: cardStyle
  Box {
    TextButton(
      onClick = { expanded = true },
      // One accessible name, not the visible label read after it.
      modifier =
        Modifier.heightIn(min = 48.dp).clearAndSetSemantics {
          contentDescription = "Card style: $label"
          role = Role.Button
          onClick {
            expanded = true
            true
          }
        },
    ) {
      Text(label)
      Icon(Icons.Default.ArrowDropDown, contentDescription = null)
    }
    DropdownMenu(expanded, { expanded = false }) {
      CARD_STYLES.forEach { (style, name) ->
        DropdownMenuItem(
          text = { Text(name) },
          modifier = Modifier.semantics { selected = style == cardStyle },
          onClick = {
            onCardStyle(style)
            expanded = false
          },
        )
      }
    }
  }
}

@Composable
private fun LiveDashboard(
  connection: AppConnection,
  path: String?,
  snapshot: HaSnapshot,
  connectionError: String?,
  modifier: Modifier,
  designServer: String,
  cardStyle: String,
  dark: Boolean,
  customizing: Boolean,
  refreshGeneration: Int,
  privateDesignServer: Boolean,
  designToken: (suspend () -> String)? = null,
  initialViewPath: String? = null,
  onViewPathChanged: ((String) -> Unit)? = null,
  onViewShown: ((View) -> Unit)? = null,
  /** The view a card's link asked for here, and what to call once it is on screen. */
  linkedView: DashboardLink? = null,
  onLinkedViewShown: () -> Unit = {},
  /** Follows a card's `navigate` payload to a dashboard of this app; false when it isn't one. */
  onLink: ((String) -> Boolean)? = null,
  detailsOf: String? = null,
  onDetailsOf: (String?) -> Unit = {},
) {
  val uriHandler = LocalUriHandler.current
  var designCard by remember(connection, path) { mutableStateOf<CardConfig?>(null) }
  // The offline copy first, so a start with Home Assistant unreachable draws the last good
  // dashboard; the live read below still replaces it once connected.
  var dashboard by
    remember(connection, path, refreshGeneration) {
      mutableStateOf(connection.offline?.dashboard(connection.config.baseUrl, path))
    }
  var fetchedLive by remember(connection, path, refreshGeneration) { mutableStateOf(false) }
  var error by remember(connection, path) { mutableStateOf<String?>(null) }
  var selections by remember(connection) { mutableStateOf<Map<String, String>?>(null) }
  var selectionProblem by remember(connection) { mutableStateOf<String?>(null) }
  var selectionRetry by remember(connection) { mutableIntStateOf(0) }
  var designGeneration by remember(connection) { mutableIntStateOf(0) }
  val selectionLock = remember(connection) { Mutex() }
  val scope = rememberCoroutineScope()
  LaunchedEffect(connection, privateDesignServer, selectionRetry) {
    if (privateDesignServer) {
      while (true) {
        try {
          selectionLock.withLock {
            val updated =
              connection.customCards.readSelections {
                connection.client.terrazzoDesignSelections()
              }
            selectionProblem = null
            if (updated != selections) {
              selections = updated
              designGeneration++
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          // Keep the last selection while offline and retry after reconnection.
          val code = (e as? ee.schimke.ha.client.HaCommandException)?.code
          selectionProblem =
            if (code != null) "Couldn't load card selections from Home Assistant ($code)."
            else
              "Couldn't load card selections from Home Assistant. Check the connection and retry."
        }
        delay(30_000)
      }
    } else {
      selections = null
      selectionProblem = null
    }
  }
  // Keyed on the configured server so changing the setting reloads designs from it.
  val designCache =
    remember(connection, path, designServer, designGeneration, privateDesignServer) {
      DashboardLoadCache(
        scope,
        load = dashboardDesignLoader(connection, designServer, privateDesignServer, designToken),
      )
    }
  val videos = LocalCameraVideos.current
  val pictureCache =
    remember(connection, path, videos) {
      DashboardLoadCache(scope, capacity = 12) { key: EntityPictureKey ->
        videos.pictureOr(key) { decodeEntityPicture(connection.pictures.load(key)) }
      }
    }
  LaunchedEffect(connection, path, refreshGeneration) {
    connection.client.state.collectLatest { state ->
      if (state == HaClient.ConnectionState.Ready && !fetchedLive) {
        try {
          val live = connection.client.fetchDashboard(path)
          dashboard = live
          fetchedLive = true
          error = null
          connection.keep { it.putDashboard(connection.config.baseUrl, path, live) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          // A dashboard drawn from the offline cache stays; only nothing to draw is an error.
          if (dashboard != null) return@collectLatest
          error =
            if (e is UnsupportedDashboardException) e.message
            else
              "This dashboard is unavailable or is not a Lovelace dashboard. Choose another from Dashboards."
        }
      }
    }
  }
  // An action that failed says so and goes, rather than staying above the dashboard.
  val notices = remember { SnackbarHostState() }
  fun dispatch(payload: String) {
    // Inside Home Assistant its own frontend follows a card's link.
    if (connection.hostedAction == null && onLink?.invoke(payload) == true) return
    scope.launch {
      try {
        dispatchDashboardPayload(connection, payload, uriHandler)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        notices.showSnackbar("The action could not be completed.")
      }
    }
  }
  fun service(domain: String, service: String, data: JsonObject) =
    dispatch(
      buildJsonObject {
        put("type", "ee.schimke.ha.rc.components.HaAction.CallService")
        put("domain", domain)
        put("service", service)
        put("serviceData", data)
      }
        .toString(),
    )
  fun openInHomeAssistant(entityId: String) {
    try {
      uriHandler.openUri(
        connection.config.baseUrl.trimEnd('/') +
          "/lovelace?more-info-entity-id=" +
          entityId.encodeURLParameter(),
      )
    } catch (_: Exception) {
      scope.launch { notices.showSnackbar("Could not open Home Assistant in your browser.") }
    }
  }
  // A card with several entities, whose details show them together.
  var cardDetails by
    rememberSaveable(path, stateSaver = CardDetailsSaver) { mutableStateOf<CardDetails?>(null) }
  /** Home Assistant's history page: its own frontend goes there, a browser opens it otherwise. */
  fun openHistory(historyPath: String) {
    if (connection.hostedAction?.invoke(cardActionPayload(HaAction.Navigate(historyPath))) == true)
      return
    try {
      uriHandler.openUri(connection.config.baseUrl.trimEnd('/') + historyPath)
    } catch (_: Exception) {
      scope.launch { notices.showSnackbar("Could not open Home Assistant in your browser.") }
    }
  }
  /** The panel's own dialog inside Home Assistant; the app's anywhere else. */
  fun moreInfo(entityId: String) {
    val payload = buildJsonObject {
      put("type", "ee.schimke.ha.rc.components.HaAction.MoreInfo")
      put("entityId", entityId)
    }
      .toString()
    if (connection.hostedAction?.invoke(payload) != true) onDetailsOf(entityId)
  }
  // History graphs, statistics and weather cards draw from the recorder and forecasts. The
  // dashboard
  // waits for the first answer, so each arrives with its data rather than an empty state.
  val data = rememberDashboardData(connection.client, dashboard) { snapshot.states }
  val shown = remember(snapshot, data) { withDashboardData(snapshot, data) }
  val editing = designCard
  if (editing != null) {
    val homeServer =
      remember(connection, privateDesignServer) {
        if (!privateDesignServer) null
        else
          HomeDesignServer(
            haBaseUrl = connection.config.baseUrl,
            accessToken = { connection.accessToken() },
            link = { page ->
              try {
                val path = connection.client.terrazzoDesignLink(page)
                privateDesignEditorUrl(connection.config.baseUrl, path)
              } catch (e: CancellationException) {
                throw e
              } catch (_: Exception) {
                null
              }
            },
            // Asked afresh: the add-on may have been removed since this connection found it.
            stillAvailable = {
              try {
                (connection.client.terrazzoDesignServer()["available"] as? JsonPrimitive)
                  ?.booleanOrNull == true
              } catch (_: HaCommandException) {
                false // No Terrazzo integration any more.
              }
            },
          )
      }
    CardStudioScreen(
      editing,
      snapshot,
      onBack = { designCard = null },
      initialServerUrl = designServer,
      homeServer = homeServer,
      cloudSessionKey = connection.config.baseUrl.trimEnd('/') + ":" + cardFingerprint(editing),
      selectionProblem = selectionProblem,
      onRetrySelections = { selectionRetry++ },
      openEditorInBrowser = privateDesignServer,
      refreshSnapshot = { connection.client.snapshotWithDevices() },
      designKey = selectedDesignKey(editing, shown, cardStyle, dark),
      onPublished =
        if (selections != null)
          { id ->
            val fingerprint = cardFingerprint(editing)
            val exact = checkNotNull(selectedDesignKey(editing, shown, cardStyle, dark))
            // Loaded as the dashboard draws it: a Remote Compose card as the card it wraps.
            val drawn = studioCard(editing)
            val entity =
              ee.schimke.ha.design.CardDesignSlots.slotEntries(drawn)
                .orEmpty()
                .firstOrNull()
                ?.entityId
            val candidate =
              LibraryDesignKey(
                anonymousTemplateCard(drawn),
                cardStyle,
                dark,
                exact = exact,
                designId = id,
                device = entity?.let { ee.schimke.ha.design.entityDevice(it, shown) },
              )
            val bytes =
              loadSelectedDesign(
                candidate,
                connection.config.baseUrl,
                token = { connection.accessToken() },
              )
            if (
              bytes == null || !canBindWithCmp(bytes, exactTemplateBindings(editing, shown, bytes))
            )
              throw CardSelectionException(
                "The design was published but could not be loaded for this card. Try publishing again.",
              )
            selectionLock.withLock {
              connection.client.setTerrazzoDesignSelection(fingerprint, id)
              selections = selections.orEmpty() + (fingerprint to id)
              designGeneration++
            }
          }
        else null,
    ) {
      NativeCard(editing, shown) {}
    }
    return
  }
  val current = dashboard
  cardDetails?.let { details ->
    CardDetailsDialog(
      details,
      snapshot,
      remember(connection) { connection.client.historyLoader() },
      onEntity = ::moreInfo,
      onOpenInHomeAssistant = { openHistory(details.historyPath) },
      onDismiss = { cardDetails = null },
    )
  }
  detailsOf?.let { entityId ->
    DeviceDetailsDialog(
      entityId,
      snapshot,
      connection.client,
      cardStyle,
      dark,
      onService = ::service,
      onAction = ::dispatch,
      onOpenInHomeAssistant = { openInHomeAssistant(entityId) },
      onDismiss = { onDetailsOf(null) },
    )
  }
  Box(modifier) {
    Column(Modifier.fillMaxSize()) {
      (error ?: connectionError)?.let {
        Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
      }
      if (current == null || data == null) {
        if (error == null) CircularProgressIndicator(Modifier.padding(24.dp))
      } else
        Column(Modifier.weight(1f)) {
          DashboardContent(
            current,
            path,
            shown,
            Modifier.weight(1f),
            initialViewPath = initialViewPath,
            onViewPathChanged = onViewPathChanged,
            linkedView = linkedView?.view,
            onLinkedViewShown = onLinkedViewShown,
            onViewShown = onViewShown,
          ) { _, card ->
            Column {
              AuthenticatedCard(
                card,
                shown,
                connection.client,
                designCache,
                pictureCache,
                cardStyle,
                dark,
                designSelections = selections.orEmpty(),
                customCards = connection.customCards,
                offerCustomCards = true,
                customizing = customizing,
                onMoreInfo = ::moreInfo,
                onDetails = { cardDetails = it },
                onAction = ::dispatch,
                onToggle = { entityId ->
                  dispatch(
                    buildJsonObject {
                      put("type", "ee.schimke.ha.rc.components.HaAction.Toggle")
                      put("entityId", entityId)
                    }
                      .toString(),
                  )
                },
                onService = ::service,
              )
              if (customizing) {
                TextButton(onClick = { designCard = card }) { Text("Design or fix this card") }
                val fingerprint = cardFingerprint(card)
                // A home-made design of a custom card has its own way back ([CustomCard]).
                val chosen = selections.orEmpty()[fingerprint]
                if (chosen != null && !isCustomCardDesignId(chosen)) {
                  TextButton(
                    onClick = {
                      scope.launch {
                        try {
                          selectionLock.withLock {
                            connection.client.setTerrazzoDesignSelection(fingerprint, null)
                            selections = selections.orEmpty() - fingerprint
                          }
                        } catch (e: CancellationException) {
                          throw e
                        } catch (_: Exception) {
                          error = "Could not restore this card's default design. Try again."
                        }
                      }
                    },
                  ) {
                    Text("Use default design")
                  }
                }
              }
            }
          }
        }
    }
    SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
  }
}

/**
 * Where a dashboard card's design comes from, by its key: a template's URL, the design the home
 * selected for it (its add-on's design server), the person's own published design, or the public
 * library.
 */
internal fun dashboardDesignLoader(
  connection: AppConnection,
  designServer: String,
  privateDesignServer: Boolean,
  designToken: (suspend () -> String)?,
): suspend (LibraryDesignKey) -> ByteArray? = { key ->
  // Without a design sign-in of its own, a client reads the private designs of the account linked
  // to this Home Assistant through it (design_account.py), with its Home Assistant session.
  val home = HomeAccountDesigns(connection.config.baseUrl) { connection.accessToken() }
  if (key.templateUrl != null)
    loadLibraryDesign(
      key,
      designServer,
      AppCardUsage.userAgent?.header,
      homeBaseUrl = connection.config.baseUrl,
    )
  else if (key.designId != null && privateDesignServer)
    loadSelectedDesign(key, connection.config.baseUrl, token = { connection.accessToken() })
      // A `user:` design the home's add-on lacks may be on the person's design server account.
      ?: if (isUserDesignId(key.designId))
        loadUserDesign(key, designServer, designToken, home = home)
      else null
  // A design published privately to the person's design server account: the public resolve
  // below can't see it, so ask with their token.
  else if (isUserDesignId(key.designId)) loadUserDesign(key, designServer, designToken, home = home)
  else
    loadLibraryDesign(
      key,
      designServer,
      AppCardUsage.userAgent?.header,
      homeBaseUrl = connection.config.baseUrl,
    )
}

/** Only open a one-time link on the Home Assistant that issued it. */
internal fun privateDesignEditorUrl(home: String, path: String): String? =
  if (path.matches(Regex("/api/terrazzo/designs-open/[A-Za-z0-9_-]+"))) home.trimEnd('/') + path
  else null

/**
 * Resolves a Home Assistant sub-view URL segment into [views]: blank selects the first view (`0`),
 * a named view path or 0-based index selects that view, and `null` (no host route) or an unknown
 * segment returns `null`.
 */
internal fun resolveViewIndex(views: List<View>, viewPath: String?): Int? {
  if (viewPath == null || views.isEmpty()) return null
  val segment = viewPath.trim()
  if (segment.isEmpty()) return 0
  val byPath = views.indexOfFirst { it.path?.trim()?.equals(segment, ignoreCase = true) == true }
  if (byPath >= 0) return byPath
  val asInt = segment.toIntOrNull()
  if (asInt != null && asInt in views.indices) return asInt
  return null
}

/** Route segment to reflect the active view in the HA panel URL (`""` for single-view default). */
internal fun viewRouteSegment(views: List<View>, index: Int): String {
  val view = views.getOrNull(index) ?: return ""
  val named = view.path?.trim()?.takeIf { it.isNotEmpty() }
  if (named != null) return named
  return if (index == 0) "" else index.toString()
}

/** Common adaptive grid. The caller supplies generation so Android can retain local converters. */
@Composable
fun DashboardContent(
  dashboard: Dashboard,
  path: String?,
  snapshot: HaSnapshot,
  modifier: Modifier = Modifier,
  initialViewPath: String? = null,
  onViewPathChanged: ((String) -> Unit)? = null,
  /** A view a card's link asks for: selected, then [onLinkedViewShown] lets the choice go. */
  linkedView: String? = null,
  onLinkedViewShown: () -> Unit = {},
  /** The view on screen, each time it changes: what the dashboard chat tells the agent. */
  onViewShown: ((View) -> Unit)? = null,
  /** Drawn above the first card, across every column, and scrolled away with them. */
  lead: (@Composable () -> Unit)? = null,
  /** Below the last card: more of it where something floats over the dashboard. */
  bottomPadding: Dp = 16.dp,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  var selectedView by
    rememberSaveable(path) {
      mutableIntStateOf(resolveViewIndex(dashboard.views, initialViewPath) ?: 0)
    }
  LaunchedEffect(dashboard.views, initialViewPath) {
    resolveViewIndex(dashboard.views, initialViewPath)?.let { selectedView = it }
  }
  LaunchedEffect(dashboard.views, linkedView) {
    if (linkedView == null) return@LaunchedEffect
    resolveViewIndex(dashboard.views, linkedView)?.let {
      selectedView = it
      onViewPathChanged?.invoke(viewRouteSegment(dashboard.views, it))
    }
    onLinkedViewShown()
  }
  val index = selectedView.coerceIn(0, (dashboard.views.size - 1).coerceAtLeast(0))
  val view = dashboard.views.getOrNull(index)
  val currentOnViewShown by rememberUpdatedState(onViewShown)
  LaunchedEffect(view) { view?.let { currentOnViewShown?.invoke(it) } }
  Column(modifier) {
    if (dashboard.views.size > 1) {
      Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        dashboard.views.forEachIndexed { i, v ->
          val icon = remember(v.icon) { HaIconMap.mdi(v.icon) }
          FilterChip(
            selected = i == index,
            onClick = {
              selectedView = i
              onViewPathChanged?.invoke(viewRouteSegment(dashboard.views, i))
            },
            leadingIcon =
              icon?.let {
                {
                  Icon(
                    it,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                  )
                }
              },
            label = { Text(v.title ?: "View ${i + 1}") },
          )
        }
      }
    }
    if (
      view == null ||
        (view.header?.card == null &&
          view.cards.isEmpty() &&
          view.sections.all { it.cards.isEmpty() })
    ) {
      if (lead != null)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
          lead()
          Text("This dashboard has no cards.", Modifier.padding(vertical = 24.dp))
        }
      else Text("This dashboard has no cards.", Modifier.padding(24.dp))
    } else {
      val groups =
        remember(view, path, index, snapshot) { dashboardGroups(view, path, index, snapshot) }
      BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = dashboardColumnCount((maxWidth - 32.dp).value, view.maxColumns)
        LazyVerticalStaggeredGrid(
          columns = StaggeredGridCells.Fixed(columns),
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, bottomPadding),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
          verticalItemSpacing = 16.dp,
        ) {
          lead?.let {
            item(
              key = "lead",
              contentType = "lead",
              span = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine,
            ) {
              it()
            }
          }
          view.header
            ?.card
            ?.takeIf { cardVisible(it, snapshot) }
            ?.let { header ->
              item(
                key = "view-header",
                contentType = "view-header",
                span =
                  androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine,
              ) {
                renderCard(
                  CardKey(path, view.path ?: "view-$index", cardIndex = -1, type = header.type),
                  header,
                )
              }
            }
          groups.forEach { group ->
            val visibleCards =
              group.cards.filter { visibleDashboardCard(it.second, snapshot) != null }
            if (visibleCards.isEmpty()) return@forEach
            item(key = group.id, contentType = "card-group") {
              Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                group.title?.let {
                  Text(
                    it,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(vertical = 4.dp),
                  )
                }
                sectionRows(visibleCards).forEach { row ->
                  key(row.first().key.toCacheKey()) { SectionRow(row, renderCard) }
                }
              }
            }
          }
        }
      }
    }
  }
}

/** Cards side by side in a section, each as wide as it asks; a short row leaves its end empty. */
@Composable
private fun SectionRow(
  row: List<PlacedCard>,
  renderCard: @Composable (CardKey, CardConfig) -> Unit,
) {
  if (row.size == 1 && row.single().span == SECTION_COLUMNS) {
    renderCard(row.single().key, row.single().card)
    return
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    row.forEach { placed ->
      key(placed.key.toCacheKey()) {
        Box(Modifier.weight(placed.span.toFloat())) { renderCard(placed.key, placed.card) }
      }
    }
    val left = SECTION_COLUMNS - row.sumOf { it.span }
    if (left > 0) Spacer(Modifier.weight(left.toFloat()))
  }
}

@Composable
internal fun NativeCard(
  card: CardConfig,
  snapshot: HaSnapshot,
  readOnly: Boolean = false,
  onMoreInfo: ((String) -> Unit)? = null,
  onService: ((String, String, JsonObject) -> Unit)? = null,
  /**
   * Runs an [ee.schimke.ha.rc.components.HaAction] payload through the host's dispatch: what a
   * thermostat's, humidifier's or media player's controls send ([CardHostControls]). Null shows
   * them disabled.
   */
  onAction: ((String) -> Unit)? = null,
  toggle: (String) -> Unit,
) {
  if (card.type == ee.schimke.ha.model.MESSAGE_CARD_TYPE) {
    MessageComposeCard(card, snapshot)
    return
  }
  val children = childCards(card)
  if (children.isNotEmpty() && card.type in setOf("grid", "horizontal-stack", "vertical-stack")) {
    CardCluster(card, snapshot) { child ->
      NativeCard(child, snapshot, readOnly, onMoreInfo, onService, onAction, toggle)
    }
    return
  }
  if (card.type == "markdown") {
    DashboardMarkdown(card, snapshot)
    return
  }
  if (card.type == "heading") {
    Text(
      (card.raw["heading"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
      style = MaterialTheme.typography.titleLarge,
    )
    return
  }
  val entityId = (card.raw["entity"] as? JsonPrimitive)?.contentOrNull
  val entity = snapshot.states[entityId]
  val entities =
    (card.raw["entities"] as? JsonArray)
      ?.mapNotNull {
        when (it) {
          is JsonPrimitive -> it.contentOrNull
          is JsonObject -> (it["entity"] as? JsonPrimitive)?.contentOrNull
          else -> null
        }
      }
      .orEmpty()
  val configuredTap =
    ((card.raw["tap_action"] as? JsonObject)?.get("action") as? JsonPrimitive)?.contentOrNull
  val toggleCard =
    entityId != null && configuredTap == "toggle" && card.type in setOf("tile", "button")
  val inlineToggle =
    !toggleCard &&
      entityId?.substringBefore('.') in setOf("light", "switch", "input_boolean", "fan")
  val tapModifier =
    if (toggleCard)
      Modifier.clickable(
        enabled = !readOnly && entity?.state in setOf("on", "off"),
        role = Role.Button,
      ) {
        toggle(requireNotNull(entityId))
      }
    else if (
      entityId != null &&
        !inlineToggle &&
        onMoreInfo != null &&
        configuredTap in setOf(null, "more-info")
    )
      Modifier.clickable(role = Role.Button) { onMoreInfo(entityId) }
    else Modifier
  // A single entity's state is the card's reading: it leads, and the name labels it, as HA's tile.
  val reading = entities.isEmpty() && entity != null && card.type !in setOf("markdown", "heading")
  OutlinedCard(Modifier.fillMaxWidth().entityDetails(entityId, onMoreInfo).then(tapModifier)) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (entityId?.substringBefore('.') == "light") LightStateIcon(entity?.state)
        Text(
          (card.raw["name"] as? JsonPrimitive)?.contentOrNull
            ?: (card.raw["title"] as? JsonPrimitive)?.contentOrNull
            ?: entity?.attributes?.get("friendly_name")?.primitiveOrNull?.contentOrNull
            ?: entityId
            ?: if (card.type == "entities") "Status"
            else card.type.replace('-', ' ').replaceFirstChar { it.uppercaseChar() },
          style =
            if (reading) MaterialTheme.typography.bodyMedium
            else MaterialTheme.typography.titleMedium,
          color = if (reading) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
          modifier = Modifier.weight(1f),
        )
      }
      if (card.type == "markdown") {
        val source = (card.raw["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        Text(
          JinjaTemplate.render(source, snapshot)
            ?: "This template needs Home Assistant’s renderer. Open entity details in Home Assistant.",
        )
      } else if (card.type == "heading") {
        Text(
          (card.raw["heading"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
          style = MaterialTheme.typography.titleLarge,
        )
      } else if (entities.isNotEmpty()) {
        entities.forEach { id ->
          val value = snapshot.states[id]
          ListItem(
            modifier = Modifier.entityDetails(id, onMoreInfo),
            leadingContent =
              if (id.substringBefore('.') == "light") ({ LightStateIcon(value?.state) }) else null,
            headlineContent = {
              Text(value?.attributes?.get("friendly_name")?.primitiveOrNull?.contentOrNull ?: id)
            },
            supportingContent = {
              Text(if (value == null) "Entity not found" else formatState(value, snapshot))
            },
            trailingContent = {
              if (value != null && onService != null && id.substringBefore('.') in EDITED_DOMAINS)
                EntityEditor(value, !readOnly, onService)
              else if (id.substringBefore('.') in setOf("light", "switch", "input_boolean", "fan"))
                Switch(
                  checked = value?.state == "on",
                  onCheckedChange = { toggle(id) },
                  enabled = !readOnly && value?.state in setOf("on", "off"),
                )
            },
          )
        }
      } else if (entity != null) {
        Text(formatState(entity, snapshot), style = MaterialTheme.typography.titleLarge)
        if (inlineToggle) {
          Switch(
            checked = entity.state == "on",
            onCheckedChange = { toggle(requireNotNull(entityId)) },
            enabled = !readOnly && entity.state in setOf("on", "off"),
          )
        }
        CardHostControls(card, snapshot, if (readOnly) null else onAction, designed = false)
        // A tile's `cover-open-close` feature keeps its buttons when this card is a design's
        // fallback: the person still has the door's controls.
        val coverCommands = coverOpenCloseCommands(card, entity)
        if (coverCommands.isNotEmpty() && onService != null)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            coverCommands.forEach { command ->
              OutlinedButton(
                enabled = !readOnly && command.enabled,
                onClick = {
                  onService(
                    "cover",
                    command.service,
                    buildJsonObject { put("entity_id", entity.entityId) },
                  )
                },
              ) {
                Text(command.label)
              }
            }
          }
      } else {
        Text(
          if (entityId != null) "Entity not found"
          else if (card.type == "conditional")
            "This condition needs Home Assistant’s evaluator. Open the original dashboard to view it."
          else "Open this card in Home Assistant for its full view.",
        )
      }
      val action = cardServiceAction(card)
      if (action != null && onService != null)
        Button(
          enabled = !readOnly && entity?.state !in setOf("unknown", "unavailable"),
          onClick = { onService(action.domain, action.service, action.data) },
        ) {
          Text("Run action")
        }
    }
  }
}

internal suspend fun dispatchCardAction(client: HaClient, payload: String) {
  val call = cardActionCall(payload) ?: return
  client.callService(call.domain, call.service, call.entityId, call.serviceData, call.target)
}
