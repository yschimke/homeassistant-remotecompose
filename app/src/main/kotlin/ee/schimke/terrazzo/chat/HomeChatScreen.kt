package ee.schimke.terrazzo.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.terrazzo.LocalHaImageStack
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.MainActivity
import ee.schimke.terrazzo.core.prefs.DarkModePref
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.core.prefs.ThemeChoice
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.OpenDashboard
import ee.schimke.terrazzo.core.speech.DeviceSpeech
import ee.schimke.terrazzo.dashboard.ChatCardHost
import ee.schimke.terrazzo.dashboard.rememberChatCardPrompts
import ee.schimke.terrazzo.di.AppGraph
import ee.schimke.terrazzo.image.HaImageStack
import ee.schimke.terrazzo.shared.AdviceHost
import ee.schimke.terrazzo.shared.AgentSetupGuide
import ee.schimke.terrazzo.shared.AgentSetupStep
import ee.schimke.terrazzo.shared.ChatMenuItem
import ee.schimke.terrazzo.shared.ControlsLock
import ee.schimke.terrazzo.shared.HOME_CHAT_STARTERS
import ee.schimke.terrazzo.shared.HomeChatPanel
import ee.schimke.terrazzo.shared.VoiceConversation
import ee.schimke.terrazzo.ui.TerrazzoTheme
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/** What the chat's cards read from the app, in the app's theme: for a window outside the app. */
@Composable
internal fun HomeChatTheme(
  graph: AppGraph,
  imageStack: HaImageStack,
  preferences: PreferencesStore,
  content: @Composable () -> Unit,
) {
  CompositionLocalProvider(
    LocalTerrazzoGraph provides graph,
    LocalHaImageStack provides imageStack,
  ) {
    val theme by preferences.themeChoice.collectAsStateWithLifecycle(ThemeChoice.Default)
    val dark by preferences.darkMode.collectAsStateWithLifecycle(DarkModePref.Follow)
    TerrazzoTheme(theme, dark, content)
  }
}

/**
 * The home chat in a window of its own: the thread, or what stands in its way (sign-in, setup, no
 * connection). While started it keeps [chats] connected. [onBubble] closes a window that has just
 * moved into a bubble; null in the bubble itself. [onTall] says whether what shows wants more room
 * than the thread: the list of AI providers does. [over] when it is shown over one of the app's
 * dashboards.
 */
@Composable
internal fun HomeChatScreen(
  chats: HomeChats,
  onBubble: (() -> Unit)?,
  modifier: Modifier = Modifier,
  onTall: (Boolean) -> Unit = {},
  over: ChatOverDashboard? = null,
) {
  LifecycleStartEffect(chats) {
    chats.attach(over?.agent)
    onStopOrDispose { chats.detach() }
  }
  // Back from Home Assistant's pages: the guide moves on by itself.
  LifecycleResumeEffect(chats) {
    chats.check()
    onPauseOrDispose {}
  }
  if (over != null)
    // Only while in front: the same chat can be opened from the launcher over something else.
    LifecycleResumeEffect(chats, over) {
      chats.over = over.dashboard
      onPauseOrDispose { chats.over = null }
    }
  var changingAgent by rememberSaveable { mutableStateOf(false) }
  val status = chats.status
  val step =
    when {
      status is HomeChatStatus.SetUp -> status.step
      status is HomeChatStatus.Ready && changingAgent ->
        chats.options?.takeIf { it.isNotEmpty() }?.let(AgentSetupStep::Choose)
      else -> null
    }
  val tall = step == AgentSetupStep.AddProvider
  var wasTall by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(tall) {
    if (tall != wasTall) onTall(tall)
    wasTall = tall
  }
  val session = chats.session
  Box(modifier.padding(horizontal = 16.dp)) {
    when {
      status is HomeChatStatus.SignedOut ->
        OpenTheApp(
          "Sign in to chat",
          "Open Terrazzo and sign in to your Home Assistant first.",
        )
      status is HomeChatStatus.Demo ->
        OpenTheApp(
          "Chat needs your own home",
          "The demo has no Home Assistant to answer. Sign in to yours in Terrazzo to chat.",
        )
      status is HomeChatStatus.Starting || status is HomeChatStatus.Connecting || session == null ->
        Connecting(failed = (status as? HomeChatStatus.Connecting)?.failed == true)
      step != null -> {
        val uris = LocalUriHandler.current
        AgentSetupGuide(
          step,
          session.baseUrl,
          onOpen = { uris.openUri(it) },
          onChoose = { chats.choose(it) { changingAgent = false } },
          onCheck = chats::check,
          modifier = Modifier.fillMaxSize(),
          busy = chats.choosing,
          problem = chats.setupProblem,
          onBack =
            if (changingAgent && status is HomeChatStatus.Ready) ({ changingAgent = false })
            else null,
        )
      }
      else -> Chat(chats, session, onBubble, over, onChangeAgent = { changingAgent = true })
    }
  }
}

/** The dashboard the chat was opened over, in the app itself. */
internal class ChatOverDashboard(
  /** The agent as the app read it. */
  val agent: DashboardAgent,
  /** What is on screen now, for the agent. */
  val dashboard: () -> OpenDashboard,
  /** What to offer to ask about it, given whether the controls are unlocked. */
  val prompts: (unlocked: Boolean) -> List<String>,
  val onOpenDraft: (sessionId: String) -> Unit,
)

@Composable
private fun Chat(
  chats: HomeChats,
  session: HaSession,
  onBubble: (() -> Unit)?,
  over: ChatOverDashboard?,
  onChangeAgent: () -> Unit,
) {
  val context = LocalContext.current
  val uris = LocalUriHandler.current
  val graph = LocalTerrazzoGraph.current
  val snackbars = remember { SnackbarHostState() }
  val permanentWrite by
    graph.preferencesStore.permanentWriteMode.collectAsStateWithLifecycle(initialValue = false)
  val sessionWrite by graph.sessionWriteMode.writeMode.collectAsStateWithLifecycle()
  val readOnly = !(sessionWrite ?: permanentWrite)
  val prompts = rememberChatCardPrompts(snackbars, readOnly)

  val scope = rememberCoroutineScope()
  val speech =
    remember(context) { if (DeviceSpeech.available(context)) ChatSpeech(context) else null }
  DisposableEffect(speech) { onDispose { speech?.close() } }
  val voice = remember(speech, chats) { speech?.let { VoiceConversation(scope, it, chats::say) } }
  // Out of sight, it neither listens nor talks.
  LifecycleStartEffect(voice) { onStopOrDispose { voice?.stop() } }
  var microphoneRefused by remember { mutableStateOf(false) }
  val microphone =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      microphoneRefused = !granted
      if (granted) voice?.talk()
    }
  val bubble = rememberBubbleMove(chats, onBubble)
  // Connecting usually takes a moment; only one that doesn't is worth a line.
  var offline by remember { mutableStateOf(false) }
  LaunchedEffect(chats.connected) {
    offline = false
    if (!chats.connected) {
      delay(OFFLINE_NOTE_DELAY)
      offline = true
    }
  }
  Box(Modifier.fillMaxSize()) {
    HomeChatPanel(
      agent = chats.agent,
      state = chats.chat,
      haCard = { card, slots, cardModifier ->
        ChatCardHost(
          session,
          readOnly,
          chats.loaded,
          card,
          slots,
          cardModifier,
          prompts = prompts,
          onUnlock = { graph.sessionWriteMode.set(true) },
        )
      },
      modifier = Modifier.fillMaxSize().padding(bottom = 8.dp),
      menu =
        buildList {
          if (onBubble != null) add(ChatMenuItem("Keep as a bubble", bubble))
          if (!chats.options.isNullOrEmpty()) add(ChatMenuItem("Change agent", onChangeAgent))
          if (over == null)
            add(ChatMenuItem("Open Terrazzo") { context.startActivity(appIntent(context)) })
        },
      onReset = {
        voice?.stop()
        chats.reset()
      },
      lock = ControlsLock(!readOnly, graph.sessionWriteMode::set),
      voice = voice,
      onTalk = {
        microphoneRefused = false
        val granted =
          ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) voice?.talk() else microphone.launch(Manifest.permission.RECORD_AUDIO)
      },
      note =
        when {
          offline -> "Reconnecting to Home Assistant…"
          microphoneRefused -> "Allow the microphone in Android's app settings to talk."
          else -> null
        },
      canSend = chats.connected,
      onOpenDraft =
        over?.onOpenDraft
          ?: { id ->
            context.startActivity(
              Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse("https://ha.coo.ee/drafts/${Uri.encode(id)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
          },
      prompts = over?.prompts?.invoke(!readOnly) ?: HOME_CHAT_STARTERS,
      overDashboard = over != null,
      advice =
        remember(session, uris) {
          AdviceHost(open = { uris.openUri(session.baseUrl.trimEnd('/') + it) }, fix = chats::fix)
        },
    )
    SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter))
  }
}

private val OFFLINE_NOTE_DELAY = 1500.milliseconds

/**
 * "Keep as a bubble": asks for what Android still needs (notifications, then bubbles, which start
 * off for every app), posts the bubble and hands over to [onBubble].
 */
@Composable
private fun rememberBubbleMove(chats: HomeChats, onBubble: (() -> Unit)?): () -> Unit {
  val context = LocalContext.current
  var explaining by rememberSaveable { mutableStateOf(false) }
  var waiting by rememberSaveable { mutableStateOf(false) }
  fun move(): Boolean {
    if (!ChatBubble.allowed(context)) return false
    ChatBubble.show(context, chats.agent.displayName)
    onBubble?.invoke()
    return true
  }
  val notifications =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      if (!move()) explaining = true
    }
  // Back from Android's bubble settings, allowed or not.
  LifecycleResumeEffect(waiting) {
    if (waiting) {
      waiting = false
      move()
    }
    onPauseOrDispose {}
  }
  if (explaining)
    AlertDialog(
      onDismissRequest = { explaining = false },
      title = { Text("Allow the chat bubble") },
      text = {
        Text(
          "Android asks you to allow bubbles for each app. On the next screen choose “All " +
            "conversations can bubble”. The chat is Terrazzo's only one.",
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            explaining = false
            waiting = true
            context.startActivity(ChatBubble.settings(context))
          },
        ) {
          Text("Open settings")
        }
      },
      dismissButton = { TextButton(onClick = { explaining = false }) { Text("Not now") } },
    )
  return {
    val asked =
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    if (!asked) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    else if (!move()) explaining = true
  }
}

private fun appIntent(context: android.content.Context): Intent =
  Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

@Composable
private fun OpenTheApp(title: String, text: String) {
  val context = LocalContext.current
  Column(
    Modifier.fillMaxWidth().padding(vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(
      text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = { context.startActivity(appIntent(context)) }) { Text("Open Terrazzo") }
  }
}

@Composable
private fun Connecting(failed: Boolean) {
  Column(
    Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator()
    Text(
      if (failed) "Can't reach Home Assistant. Trying again…" else "Connecting to Home Assistant…",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
