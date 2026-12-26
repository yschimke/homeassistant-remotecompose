package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntSize
import ee.schimke.composeai.rcplayer.runtime.RcHostActionValue
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CaptureHost
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.ConvertedCards
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cardPictureUrls
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HA_ACTION_NAME
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaControlLockMode
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.PictureImageStrategy
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.ha.rc.isRelativeTimeState
import ee.schimke.ha.rc.rememberCaptureHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
  /** Loads the card's pictures, which its document carries. Null draws none. */
  pictureCache: DashboardLoadCache<EntityPictureKey, ImageBitmap>? = null,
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
  val (pictures, arriving) = rememberCardPictures(card, snapshot, pictureCache)
  val documentKey =
    ConvertedDocumentKey(key, pictures.keys, pictureCache?.owner.takeIf { pictures.isNotEmpty() })
  // The last document keeps drawing while the next is captured, so a card never blinks.
  var shown by
    remember(card, style, dark) {
      mutableStateOf(ConvertedDocuments[documentKey]?.let { key to it })
    }
  var failed by remember(card, style, dark) { mutableStateOf(false) }
  val current by rememberUpdatedState(snapshot)
  LaunchedEffect(key, pictures, arriving, host) {
    // A camera's next frame: the last one stays up until it is here.
    if (arriving && shown != null) return@LaunchedEffect
    val bytes =
      ConvertedDocuments[documentKey] ?: captureOrNull(host, documentKey, current, pictures)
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
  key: ConvertedDocumentKey,
  snapshot: HaSnapshot,
  pictures: Map<String, ImageBitmap>,
): ByteArray? =
  try {
    ConvertedCards.capture(
        host,
        key.card,
        snapshot,
        sharedConverters,
        pictures = PictureImageStrategy.Inline(pictures::get),
        hostEditsInputs = true,
      )
      .takeIf(::canPlayWithCmp)
      ?.also { ConvertedDocuments[key] = it }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Throwable) {
    println("Terrazzo: couldn't draw a ${key.card.card.type} card · $e")
    null
  }

/**
 * The pictures [card] draws, by address, as they arrive, and whether any still is to. One that
 * can't be loaded is left out: the card then draws its placeholder there.
 */
@Composable
private fun rememberCardPictures(
  card: CardConfig,
  snapshot: HaSnapshot,
  cache: DashboardLoadCache<EntityPictureKey, ImageBitmap>?,
): Pair<Map<String, ImageBitmap>, Boolean> {
  val urls =
    remember(card, snapshot, cache) {
      if (cache == null) emptySet() else cardPictureUrls(card, snapshot)
    }
  var loaded by
    remember(card, cache) {
      // What this dashboard has already: a card scrolled back into view has its picture at once.
      val ready = urls.mapNotNull { url ->
        cache?.peek(EntityPictureKey(url, ""))?.let { url to it.within(CARD_PICTURE_MAX_PX) }
      }
      mutableStateOf<Map<String, ImageBitmap?>>(ready.toMap())
    }
  LaunchedEffect(urls, cache) {
    // A camera's address changes with every token: the ones gone from the card go from here too.
    loaded = loaded.filterKeys { it in urls }
    for (url in urls - loaded.keys) launch {
      try {
        val picture = cache?.get(EntityPictureKey(url, "")) ?: return@launch
        if (isCameraFrame(url)) cache.forget(EntityPictureKey(url, ""))
        loaded = loaded + (url to picture.within(CARD_PICTURE_MAX_PX))
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        loaded = loaded + (url to null)
      }
    }
  }
  return remember(loaded, urls) {
    val drawn = urls.mapNotNull { url -> loaded[url]?.let { url to it } }.toMap()
    drawn to !loaded.keys.containsAll(urls)
  }
}

/** The longest side a card's document carries a picture at: more than any card shows. */
private const val CARD_PICTURE_MAX_PX = 1024

/** This picture, scaled down where a side is longer than [maxPx]. */
private fun ImageBitmap.within(maxPx: Int): ImageBitmap {
  val longest = maxOf(width, height)
  if (longest <= maxPx) return this
  val size =
    IntSize(
      (width.toLong() * maxPx / longest).toInt().coerceAtLeast(1),
      (height.toLong() * maxPx / longest).toInt().coerceAtLeast(1),
    )
  val scaled = ImageBitmap(size.width, size.height)
  Canvas(scaled)
    .drawImageRect(
      this,
      dstSize = size,
      paint = Paint().apply { filterQuality = FilterQuality.Medium },
    )
  return scaled
}

/**
 * A document, and the pictures it carries: it is captured again as they arrive. The same address is
 * another picture in another home, so one with pictures counts only for the [pictureCache] they
 * came from.
 */
private data class ConvertedDocumentKey(
  val card: ConvertedCards.Key,
  val pictures: Set<String>,
  val pictureCache: Any?,
) {
  /** Whether it can be drawn again: a camera's frame is shown once. */
  val lasts: Boolean
    get() = pictures.none(::isCameraFrame)
}

/** The latest documents, so a card scrolled back into view draws at once. UI thread only. */
private object ConvertedDocuments {
  private const val CAPACITY = 64
  private val documents = LinkedHashMap<ConvertedDocumentKey, ByteArray>()

  operator fun get(key: ConvertedDocumentKey): ByteArray? = documents[key]

  operator fun set(key: ConvertedDocumentKey, bytes: ByteArray) {
    if (!key.lasts) return
    documents.remove(key)
    documents[key] = bytes
    while (documents.size > CAPACITY) documents.remove(documents.keys.first())
  }
}
