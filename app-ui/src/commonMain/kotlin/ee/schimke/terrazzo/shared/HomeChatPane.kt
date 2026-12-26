package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.ViewSidebar
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.a2ui.A2uiSurface
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.model.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async

/** The dashboard behind the home chat, as each message tells the agent. */
internal class ChatOver(val urlPath: String?, val screen: ChatScreen)

/**
 * The view on screen and the dashboard it belongs to, so that while another dashboard loads, "these
 * lights" can't mean the last one's.
 */
@Stable
internal class ShownView {
  private var shown by mutableStateOf<Pair<String?, View>?>(null)

  fun show(urlPath: String?, view: View) {
    shown = urlPath to view
  }

  /** The view open on the dashboard at [urlPath]; null until it shows one. */
  fun on(urlPath: String?): View? = shown?.takeIf { it.first == urlPath }?.second
}

/**
 * The home chat on the web and desktop: the one chat of this window, which stays as the person
 * moves between dashboards. On a phone the app's `HomeChats` does this, and more.
 */
@Stable
internal class WindowHomeChat(
  private val scope: CoroutineScope,
  open: MutableState<Boolean>,
  typed: MutableState<String>,
  private val assist: suspend (HomeTurn) -> DashboardChatReply,
) {
  /** The dashboard in view, or null while there is none (Settings, Drafts). */
  var over: () -> ChatOver? = { null }

  /** A reply came while the chat was closed. */
  var unread by mutableStateOf(false)
    private set

  private var spoken = false

  val state: DashboardChatState =
    DashboardChatState(open, typed) { text, _, _, conversationId, sessionId ->
        ask(text, conversationId, sessionId)
      }
      .also { it.scope = scope }

  fun toggle() {
    state.open = !state.open
    unread = false
  }

  /** Sends [said] as a spoken turn; the reply's words, or null when none came. */
  suspend fun say(said: String): String? =
    // Sent from here, so stopping the voice doesn't cancel a question already on its way.
    scope
      .async {
        spoken = true
        try {
          val before = state.lines.size
          state.send(said, ChatScreen(), onDraft = {})
          state.lines.drop(before).lastOrNull { !it.fromPerson }?.text
        } finally {
          spoken = false
        }
      }
      .await()

  private suspend fun ask(
    text: String,
    conversationId: String?,
    sessionId: String?,
  ): DashboardChatReply {
    val history = state.lines.dropLast(1).filter { !it.error }.takeLast(MAX_HISTORY)
    val reply = assist(HomeTurn(text, over(), conversationId, sessionId, spoken, history))
    if (!state.open) unread = true
    return reply
  }

  private companion object {
    /** Lines said before that go with a message; the integration keeps no more. */
    const val MAX_HISTORY = 20
  }
}

/** One message of the home chat, with what goes along with it. */
internal class HomeTurn(
  val text: String,
  val over: ChatOver?,
  val conversationId: String?,
  val sessionId: String?,
  val spoken: Boolean,
  val history: List<ee.schimke.ha.client.dashboard.DashboardChatLine>,
)

@Composable
internal fun rememberWindowHomeChat(client: HaClient): WindowHomeChat {
  val scope = rememberCoroutineScope()
  val open = rememberSaveable { mutableStateOf(false) }
  val typed = rememberSaveable { mutableStateOf("") }
  return remember(client) {
    WindowHomeChat(scope, open, typed) { turn ->
      client.terrazzoAssist(
        turn.text,
        urlPath = turn.over?.urlPath,
        view = turn.over?.screen?.viewTitle,
        entityIds = turn.over?.screen?.entityIds.orEmpty(),
        conversationId = turn.conversationId,
        sessionId = turn.sessionId,
        a2uiCatalogs = listOf(A2uiSurface.HA_CATALOG_ID, A2uiSurface.BASIC_CATALOG_ID),
        home = true,
        spoken = turn.spoken,
        history = turn.history,
      )
    }
  }
}

/**
 * [chat] in its window: a pane beside the dashboard when [docked], else over it, and the whole of a
 * phone-sized page. Escape stops a spoken conversation, else closes it.
 */
@Composable
internal fun HomeChatPane(
  agent: DashboardAgent,
  chat: WindowHomeChat,
  haCard: ChatCardRenderer,
  modifier: Modifier,
  docked: Boolean,
  onDockedChange: ((Boolean) -> Unit)?,
  /** What to offer to ask about the dashboard in view; null while there is none. */
  prompts: List<String>?,
  connected: Boolean,
  voice: VoiceConversation?,
  advice: AdviceHost?,
  onOpenDraft: (sessionId: String) -> Unit,
  onOpenSettings: (path: String) -> Unit,
) {
  val state = chat.state
  if (!state.open) return
  val talking = voice != null && voice.phase != VoicePhase.Off
  val focus = remember { FocusRequester() }
  // The message box, which had the keyboard, is gone while talking.
  LaunchedEffect(talking, docked) { if (talking) focus.requestFocus() }
  BoxWithConstraints(modifier) {
    val sheet = !docked && maxWidth < SHEET_BELOW
    val floating = !docked && !sheet
    Surface(
      modifier =
        (if (floating)
            Modifier.width(FLOATING_WIDTH.coerceAtMost(maxWidth))
              .fillMaxHeight()
              .heightIn(max = FLOATING_MAX_HEIGHT)
          else Modifier.fillMaxSize())
          .onPreviewKeyEvent { event ->
            if (event.key != Key.Escape || event.type != KeyEventType.KeyDown)
              return@onPreviewKeyEvent false
            if (talking) voice.stop() else chat.toggle()
            true
          }
          .focusRequester(focus)
          .focusTarget(),
      shape = if (floating) MaterialTheme.shapes.large else RectangleShape,
      color = MaterialTheme.colorScheme.surface,
      shadowElevation = if (floating) 6.dp else 0.dp,
    ) {
      HomeChatPanel(
        agent = agent,
        state = state,
        haCard = haCard,
        modifier = Modifier.fillMaxSize().padding(16.dp),
        voice = voice,
        note = if (connected) null else "Reconnecting to Home Assistant…",
        canSend = connected,
        onOpenDraft = onOpenDraft,
        onReset = {
          voice?.stop()
          state.startNew()
        },
        prompts = prompts ?: HOME_CHAT_STARTERS,
        overDashboard = prompts != null,
        actions = {
          if (onDockedChange != null && !sheet)
            IconButton(onClick = { onDockedChange(!docked) }) {
              Icon(
                if (docked) Icons.Filled.PictureInPicture else Icons.Filled.ViewSidebar,
                contentDescription = if (docked) "Float the chat" else "Dock the chat",
              )
            }
          IconButton(onClick = chat::toggle) {
            Icon(Icons.Filled.Close, contentDescription = "Close the chat")
          }
        },
        // A desktop has a real keyboard; on a tablet's page it would cover the prompts.
        focused = LocalDesktopStyle.current != null,
        onOpenSettings = onOpenSettings,
        advice = advice,
      )
    }
  }
}

/** The microphone and voice for [chat], where this computer and [client] have them. */
@Composable
internal fun rememberWindowVoice(
  chat: WindowHomeChat,
  client: HaClient,
  audio: ChatAudio?,
  /** Whether the window has room for the chat now; it has none while a dashboard is edited. */
  shown: Boolean,
): VoiceConversation? {
  val scope = rememberCoroutineScope()
  val voice =
    remember(chat, client, audio) {
      audio?.let { VoiceConversation(scope, AssistSpeech(client, it), chat::say) }
    }
  QuietWhileHidden(voice, visible = chat.state.open && shown)
  return voice
}

/** Out of sight, [voice] neither listens nor talks. */
@Composable
internal fun QuietWhileHidden(voice: VoiceConversation?, visible: Boolean) {
  LaunchedEffect(voice, visible) { if (!visible) voice?.stop() }
}

/** The header's way in to the chat, and out of it; a dot says that a reply is waiting. */
@Composable
internal fun AskAgentButton(agent: DashboardAgent, chat: WindowHomeChat) {
  val open = chat.state.open
  val colors = MaterialTheme.colorScheme
  val label = agent.name?.takeIf { it.isNotBlank() }?.let { "Ask $it" } ?: "Ask your agent"
  val described = Modifier.semantics {
    stateDescription =
      when {
        open -> "Open"
        chat.unread -> "New reply"
        else -> "Closed"
      }
  }
  val icon =
    @Composable { modifier: Modifier ->
      BadgedBox(badge = { if (chat.unread) Badge() }) {
        Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = modifier)
      }
    }
  val desktop = LocalDesktopStyle.current
  if (desktop == null)
    IconButton(
      onClick = chat::toggle,
      modifier = described.semantics { contentDescription = label },
    ) {
      icon(Modifier)
    }
  else
    OutlinedButton(
      onClick = chat::toggle,
      modifier = described.padding(start = 8.dp),
      shape = MaterialTheme.shapes.small,
      colors =
        ButtonDefaults.outlinedButtonColors(
          containerColor = if (open) colors.secondaryContainer else Color.Transparent,
          contentColor = if (open) colors.onSecondaryContainer else colors.onSurfaceVariant,
        ),
      contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
      icon(Modifier.size(18.dp))
      Spacer(Modifier.width(8.dp))
      Text(
        label,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 160.dp),
      )
      Spacer(Modifier.width(16.dp))
      Text(desktop.shortcuts.chat, style = MaterialTheme.typography.labelMedium)
    }
}
