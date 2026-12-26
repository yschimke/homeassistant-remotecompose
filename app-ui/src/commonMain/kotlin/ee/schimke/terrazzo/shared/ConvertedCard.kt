package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import ee.schimke.composeai.rcplayer.runtime.RcHostActionValue
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CaptureHost
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.ConvertedCards
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HA_ACTION_NAME
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaControlLockMode
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.ha.rc.isRelativeTimeState
import ee.schimke.ha.rc.rememberCaptureHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** The converters this host draws cards with, and looks card designs up through. */
internal val sharedConverters: CardRegistry by lazy { defaultRegistry() }

/**
 * [card] drawn by its own converter in this app, as the Android app draws a card no design covers.
 * [fallback] stands in until the first document is ready, and for good ([onUnavailable]) when the
 * converter can't draw the card here: an unknown type, or one the player lacks a capability for.
 * Its taps are the card's own actions on its own entities, so they run through [onAction] as they
 * are. Without one, a toggle runs [onToggle], nothing else but more-info runs, and a slider only
 * shows its value.
 */
@Composable
internal fun ConvertedCard(
  card: CardConfig,
  snapshot: HaSnapshot,
  style: String,
  dark: Boolean,
  onMoreInfo: ((String) -> Unit)?,
  onAction: ((String) -> Unit)?,
  onToggle: ((String) -> Unit)? = null,
  onUnavailable: @Composable () -> Unit = {},
  /** What the host adds beneath the drawn card. [fallback] has its own controls. */
  controls: @Composable () -> Unit = {},
  fallback: @Composable () -> Unit,
) {
  if (sharedConverters.get(card.type) == null) {
    fallback()
    onUnavailable()
    return
  }
  val host = rememberCaptureHost()
  val entities = remember(card) { cardEntityIds(card) }
  // A relative time ("3 h ago") a converter bakes moves with the clock, not the entity.
  // So do a clock card's date and zone offset.
  val relative =
    ConvertedCards.followsClock(card) || entities.any { isRelativeTimeState(snapshot.states[it]) }
  val tick by
    produceState(0L, relative) {
      while (relative) {
        delay(20_000)
        value++
      }
    }
  val controlLock = if (onAction == null) HaControlLockMode.ReadOnly else HaControlLockMode.Off
  val key =
    remember(card, snapshot, style, dark, tick, controlLock) {
      ConvertedCards.key(
        card,
        snapshot,
        ThemeStyle.entries.first(),
        dark,
        HaUberTheme.byId(style),
        sharedConverters,
        controlLock = controlLock,
      )
    }
  // The last document keeps drawing while the next is captured, so a card never blinks.
  var shown by
    remember(card, style, dark) { mutableStateOf(ConvertedDocuments[key]?.let { key to it }) }
  var failed by remember(card, style, dark) { mutableStateOf(false) }
  val current by rememberUpdatedState(snapshot)
  LaunchedEffect(key, host) {
    val bytes = ConvertedDocuments[key] ?: captureOrNull(host, key, current)
    if (bytes != null) shown = key to bytes
    failed = bytes == null
  }
  val document = shown
  if (document == null || failed) {
    fallback()
    if (failed) onUnavailable()
    return
  }
  val (drawn, bytes) = document
  val values =
    remember(drawn, snapshot, tick) { ConvertedCards.bindings(drawn, snapshot).toNamedValues() }
  val details = Modifier.entityDetails(entities.singleOrNull(), onMoreInfo)
  RemoteComposeCard(bytes, details.fillMaxWidth(), values, animateLayoutChanges = false) { event ->
    if (event is RcPlayerEvent.HostNamedAction && event.name == HA_ACTION_NAME) {
      val payload = (event.value as? RcHostActionValue.TextValue)?.value
      when (val action = decodeHaAction(payload)) {
        null,
        HaAction.None -> Unit
        is HaAction.MoreInfo -> onMoreInfo?.invoke(action.entityId)
        is HaAction.Toggle ->
          if (onAction != null) onAction(cardActionPayload(action))
          else onToggle?.invoke(action.entityId)
        // A slider's release, as the call it makes; a tap that moved nothing makes none.
        is HaAction.SetValue ->
          action.toCallService()?.let { onAction?.invoke(cardActionPayload(it)) }
        else -> onAction?.invoke(cardActionPayload(action))
      }
    }
  }
  controls()
}

private suspend fun captureOrNull(
  host: CaptureHost,
  key: ConvertedCards.Key,
  snapshot: HaSnapshot,
): ByteArray? =
  try {
    ConvertedCards.capture(host, key, snapshot, sharedConverters).takeIf(::canPlayWithCmp)?.also {
      ConvertedDocuments[key] = it
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Throwable) {
    println("Terrazzo: couldn't draw a ${key.card.type} card · $e")
    null
  }

/** The latest documents, so a card scrolled back into view draws at once. UI thread only. */
private object ConvertedDocuments {
  private const val CAPACITY = 64
  private val documents = LinkedHashMap<ConvertedCards.Key, ByteArray>()

  operator fun get(key: ConvertedCards.Key): ByteArray? = documents[key]

  operator fun set(key: ConvertedCards.Key, bytes: ByteArray) {
    documents.remove(key)
    documents[key] = bytes
    while (documents.size > CAPACITY) documents.remove(documents.keys.first())
  }
}
