package ee.schimke.terrazzo.tv.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.terrazzo.core.speech.DeviceSpeech
import ee.schimke.terrazzo.shared.AgentSetupStep
import ee.schimke.terrazzo.shared.ChatLine
import ee.schimke.terrazzo.shared.VoiceConversation
import ee.schimke.terrazzo.shared.VoicePhase
import ee.schimke.terrazzo.shared.eventMessage
import ee.schimke.terrazzo.shared.quickPrompts
import ee.schimke.terrazzo.tv.dashboard.TvCard
import ee.schimke.terrazzo.tv.home.TvAgent
import ee.schimke.terrazzo.tv.home.TvHome
import ee.schimke.terrazzo.tv.ui.TvButton
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The home's agent beside the dashboard it is asked about: prompts that fit what is on screen, to
 * press rather than type, talking, and typing for what is left. Its replies carry live cards, which
 * open as the dashboard's do. Back closes it.
 */
@Composable
internal fun AgentPanel(
  home: TvHome,
  baseUrl: String,
  /** What the dashboard behind shows, for the prompts. */
  onScreen: List<EntityState>,
  snapshot: HaSnapshot,
  onCard: (CardConfig) -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BackHandler(onBack = onClose)
  val colors = MaterialTheme.colorScheme
  val agent = home.agent
  val focus = remember { FocusRequester() }
  val composer = remember { FocusRequester() }
  LaunchedEffect(agent::class) { runCatching { focus.requestFocus() } }
  Column(
    modifier
      .fillMaxHeight()
      .background(colors.surfaceContainerLow, RoundedCornerShape(24.dp))
      .padding(horizontal = 16.dp, vertical = 14.dp)
      .focusRequester(focus)
      .focusGroup(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        (agent as? TvAgent.Ready)?.agent?.displayName ?: "Agent",
        Modifier.weight(1f).padding(start = 4.dp),
        style = MaterialTheme.typography.titleLarge,
        color = colors.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      // Without an agent the conversation isn't shown, so there is nothing to start again.
      if (agent is TvAgent.Ready && home.chat.lines.isNotEmpty())
        TvButton(
          "New chat",
          {
            composer.requestFocus()
            home.chat.startNew()
          },
          icon = "mdi:plus",
        )
    }
    when (agent) {
      is TvAgent.Ready -> Chat(home, baseUrl, onScreen, snapshot, composer, onCard)
      TvAgent.Asking ->
        Box(Modifier.weight(1f).fillMaxWidth().focusable(), Alignment.Center) {
          if (home.connected) CircularProgressIndicator()
          else Text("Connecting to Home Assistant.", color = colors.onSurfaceVariant)
        }
      TvAgent.Demo ->
        Told(
          "The demo has no agent",
          "Connected to your own Home Assistant, you ask here about what is on the screen: " +
            "\"Is everything closed?\", or \"Turn off the lights here\".",
          "Close" to onClose,
        )
      is TvAgent.SetUp -> {
        val (title, text) = setupWords(agent.step)
        Told(title, text, "Check again" to home::checkAgent)
      }
    }
  }
}

/** Setting an agent up needs a keyboard and a browser: the TV says what to do, not does it. */
internal fun setupWords(step: AgentSetupStep): Pair<String, String> =
  when (step) {
    is AgentSetupStep.Integration ->
      if (step.update)
        "Update Terrazzo in Home Assistant" to
          "The chat needs a newer Terrazzo integration than this home has. Update it, restart " +
            "Home Assistant, then check again."
      else
        "Add Terrazzo to Home Assistant" to
          "The chat runs through the Terrazzo integration. Open Terrazzo on your phone and " +
            "choose Ask to be guided through it, then check again."
    AgentSetupStep.AskAdministrator ->
      "Ask an administrator" to
        "Nobody has set up an agent for this home yet. Someone who manages Home Assistant can " +
          "do it from Terrazzo on their phone."
    AgentSetupStep.AddProvider,
    is AgentSetupStep.Choose,
    is AgentSetupStep.InHomeAssistant ->
      "Choose an agent" to
        "Open Terrazzo on your phone and choose Ask to pick who answers for this home, then " +
          "check again."
  }

@Composable
private fun Told(title: String, text: String, action: Pair<String, () -> Unit>) {
  Column(Modifier.padding(4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(
      text,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TvButton(action.first, action.second)
  }
}

@Composable
private fun ColumnScope.Chat(
  home: TvHome,
  baseUrl: String,
  onScreen: List<EntityState>,
  snapshot: HaSnapshot,
  /** The button that is always there: where the remote waits when what it pressed goes away. */
  composer: FocusRequester,
  onCard: (CardConfig) -> Unit,
) {
  val chat = home.chat
  val context = LocalContext.current
  val registry = remember { defaultRegistry() }
  val list = rememberLazyListState()
  var typing by remember { mutableStateOf(false) }
  val newest = remember { FocusRequester() }
  var awaited by remember { mutableStateOf(false) }

  // One conversation for as long as the panel is open. Closing it, or leaving the app, stops
  // listening and speaking.
  val speech = remember(context) { ChatSpeech(context.applicationContext) }
  val voice =
    remember(home) { VoiceConversation(home.scope, speech) { home.say(it, aloud = true) } }
  DisposableEffect(voice) {
    onDispose {
      voice.stop()
      speech.close()
    }
  }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { voice.stop() }
  val microphone =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) voice.talk()
    }
  fun talk() {
    if (voice.phase != VoicePhase.Off) voice.stop()
    else if (
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    )
      voice.talk()
    else microphone.launch(Manifest.permission.RECORD_AUDIO)
  }
  fun ask(text: String) {
    composer.requestFocus()
    awaited = true
    home.scope.launch { home.say(text, aloud = false) }
  }

  fun stopTyping() {
    composer.requestFocus()
    typing = false
  }
  fun send() {
    val text = chat.typed
    if (text.isBlank()) return
    chat.typed = ""
    typing = false
    ask(text)
  }

  LaunchedEffect(chat.lines.size, chat.busy) {
    // The start of a new reply, not its end: it is read from the top.
    if (chat.lines.isNotEmpty()) list.animateScrollToItem(chat.lines.lastIndex)
    // The remote goes to the reply it asked for, ready to read on or open a card.
    if (awaited && !chat.busy && chat.lines.lastOrNull()?.fromPerson == false) {
      awaited = false
      runCatching { newest.requestFocus() }
    }
  }
  if (chat.lines.isEmpty())
    Text(
      "Ask about what is on the screen, or anything in your home.",
      Modifier.padding(horizontal = 4.dp),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  else
    LazyColumn(
      Modifier.weight(1f).fillMaxWidth(),
      state = list,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(chat.lines.size) { i ->
        Reachable(
          list,
          i,
          if (i == chat.lines.lastIndex) Modifier.focusRequester(newest) else Modifier,
        ) {
          ChatLine(
            chat.lines[i],
            haCard = { card, _, modifier ->
              (card["type"] as? JsonPrimitive)?.contentOrNull?.let { type ->
                val config = CardConfig(type, card)
                TvCard(config, snapshot, registry, baseUrl, modifier) { onCard(config) }
              }
            },
            inputs = chat.surfaceInputs,
          ) { event ->
            ask(eventMessage(event))
          }
        }
      }
      if (chat.busy)
        item(key = "busy") {
          Row(
            Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text("Thinking", color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
    }

  val said = chat.lines.filter { it.fromPerson }.map { it.text }
  val prompts = quickPrompts(onScreen, home.unlocked).filterNot { it in said }
  if (!chat.busy && !typing && voice.phase == VoicePhase.Off)
    Column(
      // Before anything is said they have the panel to themselves; after, two follow a reply.
      if (chat.lines.isEmpty()) Modifier.weight(1f).verticalScroll(rememberScrollState())
      else Modifier,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      prompts.take(if (chat.lines.isEmpty()) 4 else 2).forEach { prompt ->
        TvButton(prompt, { ask(prompt) }, Modifier.padding(horizontal = 4.dp))
      }
    }
  VoiceStatus(voice)
  if (typing) {
    Typed(
      chat.typed,
      onChange = { chat.typed = it },
      onSend = ::send,
      onClose = ::stopTyping,
    )
  }
  Row(
    Modifier.padding(horizontal = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (!typing && remember(context) { DeviceSpeech.available(context) })
      TvButton(
        if (voice.phase == VoicePhase.Off) "Talk" else "Stop",
        ::talk,
        icon = if (voice.phase == VoicePhase.Off) "mdi:microphone" else "mdi:stop",
      )
    TvButton(
      if (typing) "Send" else "Type",
      { if (typing) send() else typing = true },
      Modifier.focusRequester(composer),
      icon = if (typing) "mdi:send" else "mdi:keyboard-outline",
    )
    if (typing) TvButton("Cancel", ::stopTyping)
  }
}

@Composable
private fun VoiceStatus(voice: VoiceConversation) {
  val words =
    when (voice.phase) {
      VoicePhase.Off -> voice.problem ?: return
      VoicePhase.Listening -> voice.heard.ifEmpty { "Listening" }
      VoicePhase.Thinking -> voice.heard
      VoicePhase.Speaking -> "Speaking"
    }
  Text(
    words,
    Modifier.padding(horizontal = 4.dp),
    style = MaterialTheme.typography.titleMedium,
    color =
      if (voice.phase == VoicePhase.Off) MaterialTheme.colorScheme.error
      else MaterialTheme.colorScheme.primary,
  )
}

@Composable
private fun Typed(
  text: String,
  onChange: (String) -> Unit,
  onSend: () -> Unit,
  onClose: () -> Unit,
) {
  BackHandler(onBack = onClose)
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  OutlinedTextField(
    text,
    onChange,
    Modifier.fillMaxWidth().padding(4.dp).focusRequester(focus),
    placeholder = { Text("Ask your home") },
    singleLine = true,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
    keyboardActions = KeyboardActions(onSend = { onSend() }),
  )
}

/**
 * A line of the thread the remote can stop on, ringed while it does. Up and down move within one
 * taller than the panel before they leave it, so a long reply can be read to its end.
 */
@Composable
private fun Reachable(
  list: LazyListState,
  index: Int,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val interactions = remember { MutableInteractionSource() }
  val focused by interactions.collectIsFocusedAsState()
  val step = with(LocalDensity.current) { 120.dp.toPx() }
  val shape = RoundedCornerShape(18.dp)
  Box(
    modifier
      .fillMaxWidth()
      .onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionDown && event.key != Key.DirectionUp)
          return@onPreviewKeyEvent false
        if (!focused) return@onPreviewKeyEvent false // On a card or a button inside the line.
        val layout = list.layoutInfo
        val item =
          layout.visibleItemsInfo.firstOrNull { it.index == index }
            ?: return@onPreviewKeyEvent false
        val hidden =
          if (event.key == Key.DirectionDown) item.offset + item.size - layout.viewportEndOffset
          else layout.viewportStartOffset - item.offset
        if (hidden <= 0) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown)
          scope.launch {
            val by = minOf(step, hidden.toFloat())
            list.animateScrollBy(if (event.key == Key.DirectionDown) by else -by)
          }
        true
      }
      .focusable(interactionSource = interactions)
      .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
      .padding(6.dp),
  ) {
    content()
  }
}
