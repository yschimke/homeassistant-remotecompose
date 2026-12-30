package ee.schimke.ha.embed

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import ee.schimke.composeai.rcplayer.compose.LocalRcImageLoader
import ee.schimke.composeai.rcplayer.runtime.RcHostActionValue
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.MESSAGE_SUBMIT
import ee.schimke.ha.model.remoteComposeCardStyle
import ee.schimke.ha.model.remoteComposeDesignId
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.model.remoteComposeTemplateUrl
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.ConvertedCards
import ee.schimke.ha.rc.StablePictures
import ee.schimke.ha.rc.SystemHaClock
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cardPictureEntityIds
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HA_ACTION_NAME
import ee.schimke.ha.rc.components.HA_ENTITY_ACTION_NAME
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaControlLockMode
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.ha.rc.inDeviceFonts
import ee.schimke.ha.rc.isRelativeTimeState
import ee.schimke.ha.rc.liveViewCameras
import ee.schimke.ha.rc.rememberCaptureHost
import ee.schimke.terrazzo.shared.RemoteComposeCard
import ee.schimke.terrazzo.shared.canBindWithCmp
import ee.schimke.terrazzo.shared.canPlayWithCmp
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * What the cards inside it draw from and act on: a home, its pictures and the designs. [onDetails]
 * is asked to show more about an entity, and [onProblem] is told, in words for a person, when an
 * action didn't run. An action that needs a yes asks for it here.
 */
@Composable
fun ProvideHome(
  controller: HomeController,
  home: Home,
  colors: HomeCardColors = HomeCardColors.fromTheme(),
  onDetails: (entityId: String) -> Unit = {},
  onProblem: (String) -> Unit = {},
  content: @Composable () -> Unit,
) {
  val images = rememberHomeImages(home)
  val scope = rememberCoroutineScope()
  val uris = LocalUriHandler.current
  val details by rememberUpdatedState(onDetails)
  val problem by rememberUpdatedState(onProblem)
  val host =
    remember(controller, home, images, colors) {
      CardHost(
        home,
        images,
        controller.designs,
        colors,
        scope,
        open = { url ->
          runCatching { uris.openUri(url) }
            .onFailure { problem("There is nothing to open $url with.") }
        },
        details = { details(it) },
        problem = { problem(it) },
        log = controller.app.log,
      )
    }
  CompositionLocalProvider(LocalCardHost provides host, content = content)
  host.asking?.let { asked ->
    AlertDialog(
      onDismissRequest = { host.asking = null },
      text = { Text(asked.question.orEmpty()) },
      confirmButton = {
        TextButton(
          onClick = {
            host.asking = null
            host.send(asked.call)
          },
        ) {
          Text("Yes")
        }
      },
      dismissButton = { TextButton(onClick = { host.asking = null }) { Text("Cancel") } },
    )
  }
}

@Stable
internal class CardHost(
  val home: Home,
  val images: HomeImages,
  val designs: HomeDesigns,
  val colors: HomeCardColors,
  private val scope: CoroutineScope,
  private val open: (String) -> Unit,
  private val details: (String) -> Unit,
  private val problem: (String) -> Unit,
  val log: (String) -> Unit,
) {
  var asking by mutableStateOf<CardTap.Call?>(null)
  val bindings = colors.bindings()

  fun tap(action: HaAction) {
    when (val tap = home.scope.judge(action, home.state.value.snapshot)) {
      CardTap.Nothing -> Unit
      is CardTap.Details -> details(tap.entityId)
      is CardTap.Open -> open(tap.url)
      is CardTap.Refused -> log("a tap did nothing: ${tap.reason}")
      is CardTap.Call -> if (tap.question != null) asking = tap else send(tap.call)
    }
  }

  fun send(call: HaAction.CallService) {
    scope.launch {
      try {
        home.call(call)
      } catch (e: HomeCallException) {
        problem(e.message.orEmpty())
      }
    }
  }
}

private val LocalCardHost =
  staticCompositionLocalOf<CardHost> { error("a HomeCard needs a ProvideHome around it") }

private val converters: CardRegistry by lazy { defaultRegistry() }

/**
 * One Lovelace [card], live, wherever an app puts it. It is drawn with the design the person chose
 * for it, else the one [card] names, else the design server's for a card of its shape, else by the
 * app itself: the last needs no network, and is what shows if a design is slow to come.
 */
@Composable
fun HomeCard(
  card: CardConfig,
  modifier: Modifier = Modifier,
  style: String = AppTemplate.DEFAULT_STYLE,
) {
  val host = LocalCardHost.current
  val state by host.home.state.collectAsState()
  val inner = remember(card) { remoteComposeInnerCard(card) ?: card }
  val chosen =
    state.terrazzo?.designs?.let { designs ->
      remember(card, designs) { designs[cardFingerprint(card)] ?: designs[cardFingerprint(inner)] }
    }
  val url = remember(card) { remoteComposeTemplateUrl(card)?.takeIf { it.startsWith("https://") } }
  LiveCard(
    host,
    inner,
    state.snapshot,
    remoteComposeCardStyle(card) ?: style,
    designId = chosen ?: remoteComposeDesignId(card),
    url = url.takeIf { chosen == null },
    modifier,
  )
}

@Composable
private fun LiveCard(
  host: CardHost,
  card: CardConfig,
  snapshot: HaSnapshot,
  style: String,
  designId: String?,
  url: String?,
  modifier: Modifier,
) {
  val dark = host.colors.isDark
  val request =
    remember(card, snapshot, style, dark, designId, url) {
      HomeDesigns.request(card, snapshot, style, dark, designId, url)
    }
  var design by remember(request) { mutableStateOf(request?.let(host.designs::peek)) }
  var waiting by remember(request) { mutableStateOf(request != null && design == null) }
  LaunchedEffect(request, host) {
    if (request == null) return@LaunchedEffect
    launch {
      delay(DESIGN_WAIT)
      waiting = false
    }
    host.designs.design(request, host.home).collect {
      if (it != null) design = it
      waiting = false
    }
  }
  val tick = rememberTick(card, snapshot)
  val colors = if (style == AppTemplate.DEFAULT_STYLE) host.bindings else emptyMap()
  val played =
    remember(card, snapshot, design) {
      design?.let {
        CardDesignTemplates.playback(CardDesignTemplates.designCard(card, snapshot), it)
      }
    }
  val values =
    remember(played, snapshot, tick, colors) {
      played?.bindings?.invoke(snapshot, SystemHaClock)?.named()?.plus(colors)
    }
  // A design that reads something this home doesn't have would show its placeholder as a fact.
  val usable =
    remember(played, values) {
      played != null && canBindWithCmp(played.bytes, values.orEmpty(), hostPictures = true)
    }
  // The app this is embedded in is not made to download fonts.
  val shown = remember(played) { played?.let { inDeviceFonts(it.bytes) } }
  when {
    played != null && shown != null && usable -> {
      WithPictures(host, card, snapshot, { played.bitmapUrl(it, snapshot) }) {
        RemoteComposeCard(
          shown,
          modifier.fillMaxWidth(),
          values.orEmpty(),
          animateLayoutChanges = false,
          hostPictures = true,
        ) { event ->
          val (name, payload) = event.named() ?: return@RemoteComposeCard
          val live = host.home.state.value.snapshot
          when (name) {
            HA_ACTION_NAME -> host.tap(played.resolveTap(decodeHaAction(payload), live))
            HA_ENTITY_ACTION_NAME -> host.tap(played.resolveEntityAction(payload, live))
          }
        }
      }
    }
    !waiting -> ConvertedCard(host, card, snapshot, style, dark, tick, colors, modifier)
  }
}

/** [card] drawn by the app itself, with no server. */
@Composable
private fun ConvertedCard(
  host: CardHost,
  card: CardConfig,
  snapshot: HaSnapshot,
  style: String,
  dark: Boolean,
  tick: Long,
  colors: Map<String, RcNamedValue>,
  modifier: Modifier,
) {
  if (converters.get(card.type) == null) {
    LaunchedEffect(card.type) { host.log("no way to draw a ${card.type} card") }
    return
  }
  val capture = rememberCaptureHost()
  // A picture whose address changes with every frame stays one document this way.
  val still = remember(card, snapshot) { StablePictures.snapshot(card, snapshot) }
  // A slider here only shows its value when the home's scope sends nothing.
  val controlLock =
    if (host.home.scope.readOnly) HaControlLockMode.ReadOnly else HaControlLockMode.Off
  val key =
    remember(card, still, style, dark, tick, controlLock) {
      ConvertedCards.key(
        card,
        still,
        ThemeStyle.entries.first(),
        dark,
        HaUberTheme.byId(style),
        converters,
        controlLock = controlLock,
      )
    }
  // The last one stays until the next is drawn, so a card never blinks.
  var shown by
    remember(card, style, dark) { mutableStateOf<Pair<ConvertedCards.Key, ByteArray>?>(null) }
  val latest by rememberUpdatedState(still)
  LaunchedEffect(key, capture) {
    try {
      val bytes =
        inDeviceFonts(
          ConvertedCards.capture(capture, key, latest, converters, hostColors = true),
        )
      if (canPlayWithCmp(bytes, hostPictures = true)) shown = key to bytes
      else host.log("this device's player can't play a ${card.type} card")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      host.log("couldn't draw a ${card.type} card: ${e.message}")
    }
  }
  val (drawn, bytes) = shown ?: return
  val values =
    remember(drawn, snapshot, tick, colors) {
      ConvertedCards.bindings(drawn, snapshot).named() + colors
    }
  WithPictures(host, card, snapshot, { StablePictures.resolve(it, snapshot) ?: it }) {
    RemoteComposeCard(
      bytes,
      modifier.fillMaxWidth(),
      values,
      animateLayoutChanges = false,
      inputEditing = !host.home.scope.readOnly,
      onInputSubmit = { action, inputs -> inputCall(action, inputs, snapshot)?.let(host::tap) },
      hostPictures = true,
    ) { event ->
      val (name, payload) = event.named() ?: return@RemoteComposeCard
      if (name == HA_ACTION_NAME) decodeHaAction(payload)?.let(host::tap)
    }
  }
}

/**
 * What a text field or a choice in a card sends: the value for its own entity, a choice only when
 * it is one of the entity's options. [action] carries the call the card was drawn with.
 */
private fun inputCall(
  action: String,
  inputs: Map<String, String>,
  snapshot: HaSnapshot,
): HaAction? {
  if (!action.startsWith("$MESSAGE_SUBMIT:")) return null
  val drawn =
    decodeHaAction(action.removePrefix("$MESSAGE_SUBMIT:")) as? HaAction.CallService ?: return null
  val id = drawn.entityId ?: return null
  val value = inputs[id]?.takeIf { it.length <= MAX_INPUT } ?: return null
  val domain = id.substringBefore('.')
  if (domain == "input_text") {
    return HaAction.CallService(domain, "set_value", id, buildJsonObject { put("value", value) })
  }
  val options =
    (snapshot.states[id]?.attributes?.get("options") as? JsonArray).orEmpty().map {
      (it as? JsonPrimitive)?.contentOrNull
    }
  if (domain !in CHOICES || value !in options) return null
  return HaAction.CallService(domain, "select_option", id, buildJsonObject { put("option", value) })
}

/**
 * Gives [content] the card's pictures, and fetches a camera's again every few seconds: sooner for a
 * card that asks for its live view.
 */
@Composable
private fun WithPictures(
  host: CardHost,
  card: CardConfig,
  snapshot: HaSnapshot,
  resolve: (String) -> String?,
  content: @Composable () -> Unit,
) {
  val ids = remember(card) { cardPictureEntityIds(card) + cardEntityIds(card) }
  val pictures = ids.map { snapshot.states[it]?.attribute("entity_picture") }
  val camera = ids.any { it.startsWith("camera.") }
  val every =
    remember(card) { if (liveViewCameras(card).isEmpty()) CAMERA_FRAME else LIVE_CAMERA_FRAME }
  val loading = remember(host.images) { PicturesLoading() }
  val frame by
    produceState(0L, camera, every, loading) {
      while (camera) {
        delay(every)
        // Asking again drops what is on its way, so a camera slower than this would never show.
        withTimeoutOrNull(CAMERA_FRAME) { loading.awaitNone() }
        // The time, so that a card shown again later doesn't ask for a frame already kept.
        value = Clock.System.now().toEpochMilliseconds()
      }
    }
  val current by rememberUpdatedState(resolve)
  val loader =
    remember(host.images, pictures, frame) {
      CardImages(host.images, loading) { name -> current(name)?.atFrame(frame) }
    }
  CompositionLocalProvider(LocalRcImageLoader provides loader, content = content)
}

/** Counts up while the card says how long ago something was, which no entity announces. */
@Composable
private fun rememberTick(card: CardConfig, snapshot: HaSnapshot): Long {
  val ids = remember(card) { cardEntityIds(card) }
  val relative =
    ConvertedCards.followsClock(card) || ids.any { isRelativeTimeState(snapshot.states[it]) }
  val tick by
    produceState(0L, relative) {
      while (relative) {
        delay(RELATIVE_TIME)
        value++
      }
    }
  return tick
}

private fun RcPlayerEvent.named(): Pair<String, String?>? =
  (this as? RcPlayerEvent.HostNamedAction)?.let {
    it.name to (it.value as? RcHostActionValue.TextValue)?.value
  }

private fun CardSnapshotBindings.named(): Map<String, RcNamedValue> = buildMap {
  strings.forEach { (name, value) -> put(name, RcNamedValue.Text(value)) }
  booleans.forEach { (name, value) -> put(name, RcNamedValue.Integer(if (value) 1 else 0)) }
  ints.forEach { (name, value) -> put(name, RcNamedValue.Integer(value)) }
  floats.forEach { (name, value) -> put(name, RcNamedValue.FloatValue(value)) }
}

private val CHOICES = setOf("select", "input_select")
private const val MAX_INPUT = 255
private val DESIGN_WAIT = 400.milliseconds
private val CAMERA_FRAME = 10.seconds
private val LIVE_CAMERA_FRAME = 2.seconds
private val RELATIVE_TIME = 20.seconds
