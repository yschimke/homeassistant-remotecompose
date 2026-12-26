@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.capture

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.remote.player.core.platform.BitmapLoader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.client.design.DesignedBlob
import ee.schimke.ha.client.design.DesignsById
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.JinjaTemplate
import ee.schimke.ha.model.TemplateBindings
import ee.schimke.ha.rc.CachedCardPreview
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.CardTemplatePlayback
import ee.schimke.ha.rc.HaActionDispatcher
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.LauncherDesigns
import ee.schimke.ha.rc.LauncherLook
import ee.schimke.ha.rc.LocalHaActionDispatcher
import ee.schimke.ha.rc.LocalHaClock
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.StablePictures
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.ha.rc.captureLauncherWidgetDocument
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cardIconSignature
import ee.schimke.ha.rc.cardSnapshotBindings
import ee.schimke.ha.rc.cards.cardVisibilitySignature
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.cards.shutter.withEnhancedShutter
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import ee.schimke.ha.rc.converterFor
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.ha.rc.framedDesignProperties
import ee.schimke.ha.rc.platformWidgetDocument
import ee.schimke.ha.rc.systemThemedWidgetsProfile
import ee.schimke.ha.rc.widgetsProfile
import ee.schimke.terrazzo.core.capture.CaptureArchive
import ee.schimke.terrazzo.core.capture.CaptureEvent
import ee.schimke.terrazzo.core.capture.CaptureJson
import ee.schimke.terrazzo.core.capture.CaptureSources
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import ee.schimke.terrazzo.dashboard.CardDesignChoice
import ee.schimke.terrazzo.dashboard.CardDesigns
import ee.schimke.terrazzo.dashboard.cardTemplateFor
import ee.schimke.terrazzo.widget.TerrazzoWidgetProvider
import ee.schimke.terrazzo.widget.WidgetNamedDesigns
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.time.Duration
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/** Which document a replayed card plays. */
internal enum class ReplayRow {
  /** The documents in the capture, as they are there: recorded, or edited since. */
  Recorded,
  /** Documents made again from the capture's states and designs by the code in this checkout. */
  Rebuilt,
}

/** What one card did in one [row] of a replay. */
internal class SlotReplay(val slot: String, val row: ReplayRow) {
  class Frame(val t: Long, val states: String, val image: Bitmap?, val problem: String?)

  /** A touch, what it did when it was recorded, and what it does now. */
  class Tap(
    val t: Long,
    val x: Float,
    val y: Float,
    val recorded: CaptureEvent.Action?,
    val now: List<HaAction>,
  )

  val frames = mutableListOf<Frame>()
  val taps = mutableListOf<Tap>()
}

/**
 * Plays a session capture (docs/testing/session-capture.md) on this machine: each card's documents,
 * states and touches at the times they happened, on a clock of its own. Dashboard cards play in the
 * app's Compose player and widgets in Android's own `RemoteViews` one, as on the phone.
 *
 * It has no Home Assistant session, sign-in or network, so a tap can only be listed, never sent.
 */
internal class SessionReplay(
  private val context: Context,
  private val rule: ComposeContentTestRule,
  private val capture: CaptureArchive,
  /** Draw a frame this often; null draws one after each thing that happens to the card. */
  private val everyMs: Long? = null,
) {
  private val registry = defaultRegistry().withEnhancedShutter()
  private val images = CapturedImages(capture)

  private class Playing(
    val key: Any,
    val event: CaptureEvent.Card,
    val document: ByteArray,
    val row: ReplayRow,
    val snapshot: HaSnapshot,
    val designs: CardDesigns,
    val clock: HaClock,
  )

  private var playing by mutableStateOf<Playing?>(null)
  private val dispatched = mutableListOf<HaAction>()

  /** Every card of the capture ([slots] only, when given), in each of [rows]. */
  fun run(rows: Collection<ReplayRow>, slots: Set<String>? = null): List<SlotReplay> {
    val cards =
      capture.events
        .filterIsInstance<CaptureEvent.Card>()
        .groupBy { it.slot }
        .filterKeys { slots == null || it in slots }
    // A widget has no composition, and a rule takes only one.
    if (cards.values.any { it.first().surface != CaptureSurfaces.WIDGET }) {
      rule.mainClock.autoAdvance = false
      rule.setContent { playing?.let { key(it.key) { Card(it) } } }
    }
    return cards.flatMap { (slot, documents) ->
      rows.map { row ->
        if (documents.first().surface == CaptureSurfaces.WIDGET) widget(slot, documents, row)
        else dashboard(slot, documents, row)
      }
    }
  }

  // --- time
  // ---------------------------------------------------------------------------------------

  /** What happens to [slot], in order; its entities are found as the capture found them. */
  private fun timeline(slot: String, cards: List<CaptureEvent.Card>): List<CaptureEvent> {
    val recorded = capture.events.filterIsInstance<CaptureEvent.State>()
    val home =
      HaSnapshot(
        states = recorded.associate { it.entity to EntityState(it.entity, it.state.orEmpty()) },
        devices = recorded.mapNotNull { e -> e.device?.let { e.entity to it } }.toMap(),
      )
    val entities = cards.flatMapTo(HashSet()) { SessionCaptures.entities(it.card, home) }
    // The sun, for a design shaded by it.
    entities +=
      SessionCaptures.sharedEntities(
        cards
          .flatMap { card -> card.designs.map { it.file } + card.document }
          .distinct()
          .map(capture::file),
      )
    return capture.events.filter { event ->
      when (event) {
        is CaptureEvent.Card -> event.slot == slot
        is CaptureEvent.Data -> event.slot == slot
        is CaptureEvent.State -> event.entity in entities
        is CaptureEvent.Touch -> event.slot == slot
        else -> false
      }
    }
  }

  /**
   * When to draw: after each thing that happens has had [SETTLE_MS] to finish, or just before the
   * next if that comes first; or at a steady rate.
   */
  private fun frameTimes(timeline: List<CaptureEvent>, from: Long): List<Long> {
    val happenings = timeline.map { maxOf(it.t, from) }.distinct()
    val end = happenings.last() + SETTLE_MS
    val times =
      if (everyMs != null) (from..end step everyMs).toList()
      else
        happenings.mapIndexed { i, t ->
          minOf(t + SETTLE_MS, happenings.getOrNull(i + 1)?.minus(1) ?: Long.MAX_VALUE)
        }
    if (times.size <= MAX_FRAMES) return times
    // The first and last, and the rest spread evenly between.
    return List(MAX_FRAMES) { times[it * (times.size - 1) / (MAX_FRAMES - 1)] }.distinct()
  }

  private fun HaSnapshot.with(event: CaptureEvent): HaSnapshot =
    when (event) {
      is CaptureEvent.State -> with(event)
      is CaptureEvent.Data -> {
        val data =
          CaptureJson.decodeFromString(
            HaSnapshot.serializer(),
            capture.file(event.file).decodeToString(),
          )
        copy(
          history = data.history,
          statistics = data.statistics,
          cardStatistics = data.cardStatistics,
          forecasts = data.forecasts,
          listItems = data.listItems,
          temperatureUnit = data.temperatureUnit,
        )
      }
      else -> this
    }

  private fun HaSnapshot.with(event: CaptureEvent.State): HaSnapshot {
    val state = event.state
    return copy(
      states =
        if (state == null) states - event.entity
        else
          states +
            (event.entity to
              EntityState(
                entityId = event.entity,
                state = state,
                attributes = event.attributes,
                lastChanged = event.changedAtMs?.let(Instant::fromEpochMilliseconds),
                lastUpdated = event.updatedAtMs?.let(Instant::fromEpochMilliseconds),
              )),
      devices = event.device?.let { devices + (event.entity to it) } ?: devices,
    )
  }

  private fun summary(snapshot: HaSnapshot, event: CaptureEvent.Card): String =
    cardEntityIds(event.card).joinToString { id ->
      val state = snapshot.states[id]
      val position =
        (state?.attributes?.get("current_position") as? kotlinx.serialization.json.JsonPrimitive)
          ?.content
      (state?.state ?: "missing") + position?.let { " $it%" }.orEmpty()
    }

  private fun recordedAction(surface: String, touch: CaptureEvent.Touch): CaptureEvent.Action? =
    capture.events.filterIsInstance<CaptureEvent.Action>().firstOrNull {
      it.surface == surface &&
        (it.slot == null || it.slot == touch.slot) &&
        it.t in touch.t..touch.t + TAP_ACTION_MS
    }

  private fun designsOf(event: CaptureEvent.Card) =
    CardDesigns(
      byDesign =
        DesignsById(
          event.designId
            ?.let { id ->
              mapOf(
                id to event.designs.map { DesignedBlob(it.key, it.device, capture.file(it.file)) },
              )
            }
            .orEmpty(),
        ),
    )

  /** The capture's own time, standing still between events so a frame is the same each run. */
  private fun clockAt(t: Long) =
    object : HaClock {
      override fun now() = Instant.fromEpochMilliseconds(capture.manifest.startedAtMs + t)

      override fun zone(): TimeZone =
        capture.manifest.timeZone?.let { runCatching { TimeZone.of(it) }.getOrNull() }
          ?: TimeZone.UTC

      override val isFrozen = true
    }

  // --- dashboard cards
  // ----------------------------------------------------------------------------

  private fun dashboard(
    slot: String,
    cards: List<CaptureEvent.Card>,
    row: ReplayRow,
  ): SlotReplay {
    val replay = SlotReplay(slot, row)
    val timeline = timeline(slot, cards)
    val from = cards.first().t
    val frames = ArrayDeque(frameTimes(timeline, from))
    var card = cards.first()
    var snapshot = HaSnapshot()
    var now = from
    var down: Offset? = null

    fun show() {
      // Whatever it loads has arrived by the frame it is next seen in.
      images.at = frames.firstOrNull() ?: now
      rule.runOnUiThread {
        playing =
          Playing(
            slot to row,
            card,
            capture.file(card.document),
            row,
            snapshot,
            designsOf(card),
            clockAt(now),
          )
        Snapshot.sendApplyNotifications()
      }
    }
    fun advanceTo(t: Long) {
      // What is still moving after this long moves forever; the time in between adds nothing.
      rule.mainClock.advanceTimeBy((t - now).coerceIn(0, LONGEST_WAIT_MS))
      now = maxOf(now, t)
    }
    fun drawUntil(t: Long) {
      while (frames.isNotEmpty() && frames.first() < t) {
        val at = frames.removeFirst()
        advanceTo(at)
        val image = runCatching {
          rule
            .onNodeWithTag(TAG)
            .captureToImage()
            .asAndroidBitmap()
            .copy(Bitmap.Config.ARGB_8888, false)
        }
        replay.frames +=
          SlotReplay.Frame(at, summary(snapshot, card), image.getOrNull(), image.problem())
      }
    }
    // A card's state is recorded with its first document, so both are in place before it is drawn.
    val (before, after) = timeline.partition { it.t <= from && it !is CaptureEvent.Touch }
    before.forEach { snapshot = snapshot.with(it) }
    before.filterIsInstance<CaptureEvent.Card>().lastOrNull()?.let { card = it }
    show()
    rule.mainClock.advanceTimeBy(FRAME_MS * 3)
    for (event in after) {
      drawUntil(event.t)
      advanceTo(event.t)
      when (event) {
        is CaptureEvent.State,
        is CaptureEvent.Data -> {
          snapshot = snapshot.with(event)
          show()
        }
        is CaptureEvent.Card -> {
          card = event
          show()
        }
        is CaptureEvent.Touch -> {
          val density = card.look.densityDpi / 160f
          val at = Offset(event.x * density, event.y * density)
          val node = rule.onNodeWithTag(TAG)
          if (event.phase != CaptureEvent.Touch.UP) {
            dispatched.clear()
            node.performTouchInput { down(at) }
            down = at
          }
          if (event.phase == CaptureEvent.Touch.TAP) advanceTo(now + TAP_MS)
          val started = down
          if (event.phase != CaptureEvent.Touch.DOWN && started != null) {
            node.performTouchInput {
              if (at != started) moveTo(at)
              up()
            }
            down = null
            // A tap is only sure once a second one hasn't followed.
            rule.mainClock.advanceTimeBy(DOUBLE_TAP_MS)
            replay.taps +=
              SlotReplay.Tap(
                event.t,
                event.x,
                event.y,
                recordedAction(CaptureSurfaces.DASHBOARD, event),
                dispatched.toList(),
              )
          }
        }
        else -> Unit
      }
    }
    drawUntil(Long.MAX_VALUE)
    return replay
  }

  @Composable
  private fun Card(play: Playing) {
    val event = play.event
    val card = event.card
    val look = event.look
    val style =
      ThemeStyle.entries.firstOrNull { it.name == look.style } ?: ThemeStyle.entries.first()
    val cardStyle = HaUberTheme.byId(look.cardStyle) ?: HaUberTheme.Classic
    val androidContext = LocalContext.current
    CompositionLocalProvider(
      LocalDensity provides Density(look.densityDpi / 160f, look.fontScale),
      LocalHaClock provides play.clock,
      LocalHaActionDispatcher provides HaActionDispatcher { dispatched += it },
    ) {
      val designCard = CardDesignTemplates.designCard(card, play.snapshot, registry)
      // The keys here and below are those of the app's own card slot.
      val designShape =
        registry.converterFor(designCard.type)?.framedDesignProperties(designCard, play.snapshot)
      val templateValues =
        TemplateBindings.cardTemplates(card).associate {
          it.key to JinjaTemplate.render(it.template, play.snapshot)
        }
      val template =
        remember(play.document, play.row, event, designCard, designShape) {
          when {
            play.row == ReplayRow.Rebuilt && event.designId != null ->
              cardTemplateFor(
                androidContext,
                designCard,
                play.snapshot,
                play.designs,
                style,
                look.dark,
                registry,
                cardStyle,
                variant = event.designVariant,
                designId = event.designId,
                selectedCard = ee.schimke.terrazzo.dashboard.NamedDesigns.selectedCard(card),
              )
            event.source == CaptureSources.DESIGN ->
              CardDesignTemplates.playback(designCard, play.document, registry)
            play.row == ReplayRow.Recorded -> asRecorded(event, play.document)
            else -> null
          }
        }
      val signature = registry.cardDataSignature(card, play.snapshot)
      Box(
        Modifier.testTag(TAG)
          .background(androidx.compose.ui.graphics.Color(backdrop(look.dark)))
          .width(look.widthDp.dp),
      ) {
        CachedCardPreview(
          cacheKey =
            listOf(
              play.key,
              card,
              look,
              templateValues,
              signature,
              cardIconSignature(card, play.snapshot),
              cardVisibilitySignature(card, play.snapshot),
            ),
          profile = androidXExperimentalWrap,
          card = card,
          snapshot = play.snapshot,
          liveBindings = signature == null,
          bitmapLoader = images,
          template = template,
          stablePictures = true,
        ) {
          ProvideCardRegistry(registry) {
            ProvideCardStyle(cardStyle, cardStyle.cardPalette(style, look.dark), look.dark) {
              RenderChild(
                card,
                StablePictures.snapshot(card, play.snapshot),
                RemoteModifier.fillMaxWidth(),
              )
            }
          }
        }
      }
    }
  }

  /** A converter's document played as its bytes are: its own actions, and its entities' values. */
  private fun asRecorded(event: CaptureEvent.Card, document: ByteArray): CardTemplatePlayback {
    val entities = cardEntityIds(event.card)
    return CardTemplatePlayback(
      bytes = document,
      bindings = { snapshot, clock ->
        if (event.bindings) cardSnapshotBindings(entities, snapshot, clock.zone())
        else CardSnapshotBindings(emptyMap(), emptyMap(), emptyMap(), emptyMap())
      },
      tapAction = HaAction.None,
      bitmapUrl = { url, snapshot -> StablePictures.resolve(url, snapshot) ?: url },
      slotAction = { _, _, action -> action },
    )
  }

  // --- launcher widgets
  // ---------------------------------------------------------------------------

  private val widgetProfile =
    if (Build.VERSION.SDK_INT >= TerrazzoWidgetProvider.SYSTEM_THEME_MIN_HOST_API)
      systemThemedWidgetsProfile
    else widgetsProfile

  private class WidgetView(val view: View, val actions: Map<Int, HaAction>)

  private fun widget(slot: String, cards: List<CaptureEvent.Card>, row: ReplayRow): SlotReplay {
    val replay = SlotReplay(slot, row)
    val timeline = timeline(slot, cards)
    val frames = ArrayDeque(frameTimes(timeline, cards.first().t))
    var card = cards.first()
    var snapshot = HaSnapshot()
    var shown: Result<WidgetView>? = null

    fun rebuild(t: Long) {
      images.at = t
      shown = runCatching { ReplayClock.at(clockAt(t)) { launch(card, snapshot, row) } }
    }
    fun drawUntil(t: Long) {
      while (frames.isNotEmpty() && frames.first() < t) {
        val at = frames.removeFirst()
        val image = checkNotNull(shown).mapCatching { draw(it.view, card) }
        // A launcher's player that can't draw a document draws a warning sign, and says nothing.
        val warning = shown?.getOrNull()?.let { failure(it.view) }
        replay.frames +=
          SlotReplay.Frame(
            at,
            summary(snapshot, card),
            image.getOrNull(),
            image.problem()
              ?: warning?.let { "The launcher's player can't draw it: ${it.reasons()}" },
          )
      }
    }
    // States come just before the document drawn for them; take a moment's worth together.
    timeline
      .groupBy { it.t }
      .forEach { (t, events) ->
        if (shown != null) drawUntil(t)
        var stale = false
        for (event in events) {
          if (event is CaptureEvent.State || event is CaptureEvent.Data) {
            snapshot = snapshot.with(event)
            stale = stale || row == ReplayRow.Rebuilt
          }
          if (event is CaptureEvent.Card) {
            card = event
            stale = true
          }
        }
        if (stale && t >= cards.first().t) rebuild(t)
        for (touch in events.filterIsInstance<CaptureEvent.Touch>()) {
          if (touch.phase == CaptureEvent.Touch.DOWN) continue
          val now = shown?.getOrNull()?.let { tap(it, card, touch) }
          replay.taps +=
            SlotReplay.Tap(
              touch.t,
              touch.x,
              touch.y,
              recordedAction(CaptureSurfaces.WIDGET, touch),
              listOfNotNull(now),
            )
        }
      }
    drawUntil(Long.MAX_VALUE)
    return replay
  }

  private fun launch(card: CaptureEvent.Card, snapshot: HaSnapshot, row: ReplayRow): WidgetView {
    val (bytes, actions) =
      when (row) {
        ReplayRow.Recorded ->
          capture.file(card.document) to
            card.actions
              .mapNotNull { (id, action) -> decodeHaAction(action.toString())?.let { id to it } }
              .toMap()
        ReplayRow.Rebuilt ->
          rebuiltWidget(card, snapshot).let { (bytes, actions) ->
            platformWidgetDocument(bytes, TerrazzoWidgetProvider.android16Wire(widgetProfile)) to
              actions
          }
      }
    val views = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(bytes)).build())
    for (id in actions.keys) {
      // To this process only, and with nothing in it but the id it is looked up by.
      val intent = Intent("replayed-tap.$id").setPackage(context.packageName).putExtra(ID, id)
      views.setOnClickPendingIntent(
        id,
        PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_MUTABLE),
      )
    }
    val view = FrameLayout(context).also { it.addView(views.apply(context, it)) }
    return WidgetView(view, actions)
  }

  /** As `TerrazzoWidgetProvider` draws it: the design it names, its launcher design, or itself. */
  private fun rebuiltWidget(
    event: CaptureEvent.Card,
    snapshot: HaSnapshot,
  ): Pair<ByteArray, Map<Int, HaAction>> {
    val look = event.look
    val cardStyle = HaUberTheme.byId(look.cardStyle) ?: HaUberTheme.Classic
    val launcherLook =
      LauncherLook(cardStyle, ThemeStyle.entries.firstOrNull { it.name == look.style })
    val named =
      WidgetNamedDesigns.render(
        context = context,
        card = event.card,
        styleCard = event.card,
        snapshot = snapshot,
        widthDp = look.widthDp,
        heightDp = look.heightDp,
        dark = look.dark,
        cardStyle = cardStyle,
        captureProfile = widgetProfile,
        systemTheme = widgetProfile === systemThemedWidgetsProfile,
        registry = registry,
        fetchImage = images::bytes,
        designs = {
          designsOf(event).let { designs ->
            val palette = ThemeStyle.entries.firstOrNull { it.name == look.designStyle }
            if (palette == null) designs
            else designs.copy(loadedFor = CardDesignChoice("", palette, cardStyle))
          }
        },
        override = CardDesignOverride(variant = event.designVariant, designId = event.designId),
        layoutWidthDp =
          look.designWidthDp.takeIf { it > 0 } ?: WidgetNamedDesigns.dashboardCardWidthDp(context),
      )
    if (named is WidgetNamedDesigns.Result.Drawn) return named.baked.bytes to named.baked.actions
    LauncherDesigns.render(
        context = context,
        card = event.card,
        snapshot = snapshot,
        widthDp = look.widthDp,
        heightDp = look.heightDp,
        densityDpi = look.densityDpi,
        dark = look.dark,
        systemTheme = widgetProfile === systemThemedWidgetsProfile,
        registry = registry,
        fetchImage = images::bytes,
        look = launcherLook,
      )
      ?.let {
        return it.bytes to it.actions
      }
    val density = look.densityDpi / 160f
    val direct =
      captureLauncherWidgetDocument(
        context,
        event.card,
        snapshot,
        registry,
        (look.widthDp * density).toInt(),
        (look.heightDp * density).toInt(),
        look.densityDpi,
        widgetProfile,
        look.dark,
        launcherLook,
        null,
        fetchImage = images::bytes,
      )
    return direct.bytes to
      direct.actions
        .mapNotNull { (id, payload) -> decodeHaAction(payload)?.let { id to it } }
        .toMap()
  }

  private fun draw(view: View, card: CaptureEvent.Card): Bitmap {
    val density = card.look.densityDpi / 160f
    val w = (card.look.widthDp * density).toInt()
    val h = (card.look.heightDp * density).toInt()
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    // The platform player measures its text on the first pass and lays it out on the second.
    repeat(2) {
      view.measure(
        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
      )
      view.layout(0, 0, w, h)
      bitmap.eraseColor(backdrop(card.look.dark))
      view.draw(Canvas(bitmap))
    }
    return bitmap
  }

  /** Why the platform player under [view] gave up on its document, or null when it hasn't. */
  private fun failure(view: View): Throwable? {
    var player = view
    while (player is ViewGroup && player.childCount > 0) player = player.getChildAt(0)
    fun field(name: String): Any? =
      player.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(player)
    if (field("mDisable") != true) return null
    // It kept the fact and not the reason, which drawing once more gives.
    return runCatching {
      val document = field("mDocument")!!.let { it.javaClass.getMethod("getDocument").invoke(it)!! }
      document.javaClass.methods
        .first { it.name == "paint" && it.parameterCount == 2 }
        .invoke(document, field("mARContext"), field("mTheme"))
    }
      .exceptionOrNull()
      ?.let { it.cause ?: it } ?: IllegalStateException("It drew only the second time")
  }

  private fun tap(
    widget: WidgetView,
    card: CaptureEvent.Card,
    touch: CaptureEvent.Touch,
  ): HaAction? {
    draw(widget.view, card)
    val shadow = shadowOf(context.applicationContext as android.app.Application)
    shadow.clearBroadcastIntents()
    val density = card.look.densityDpi / 160f
    // The test's clock starts near zero, where a first tap reads as the second of a double tap.
    ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
    val at = SystemClock.uptimeMillis()
    for ((action, time) in
      listOf(MotionEvent.ACTION_DOWN to at, MotionEvent.ACTION_UP to at + 50)) {
      val event = MotionEvent.obtain(at, time, action, touch.x * density, touch.y * density, 0)
      widget.view.dispatchTouchEvent(event)
      event.recycle()
    }
    shadowOf(Looper.getMainLooper()).idle()
    return shadow.broadcastIntents.lastOrNull()?.let { widget.actions[it.getIntExtra(ID, -1)] }
  }

  companion object {
    private const val TAG = "replayed-card"
    private const val ID = "id"
    private const val FRAME_MS = 16L
    private const val SETTLE_MS = 700L
    private const val TAP_MS = 50L
    private const val TAP_ACTION_MS = 500L
    private const val DOUBLE_TAP_MS = 350L
    private const val LONGEST_WAIT_MS = 3_000L
    private const val MAX_FRAMES = 40

    private fun backdrop(dark: Boolean): Int = if (dark) 0xFF1B1D21.toInt() else 0xFFDDE3EA.toInt()

    private fun Throwable.reasons(): String =
      generateSequence(this) { it.cause }
        .joinToString(": ") { it.message ?: it.javaClass.simpleName }

    private fun Result<*>.problem(): String? = exceptionOrNull()?.reasons()
  }
}

/** The capture's pictures, by the address a card names them by. */
internal class CapturedImages(private val capture: CaptureArchive) : BitmapLoader {
  private val events = capture.events.filterIsInstance<CaptureEvent.Image>()

  /** The time in the capture, in ms from its start. */
  @Volatile var at: Long = 0

  /**
   * [url]'s picture as it was [at] that time, or the first it had after. An address edited, or seen
   * with another token, still finds the pictures its path had. Null when the capture has none: a
   * replay never fetches one.
   */
  fun bytes(url: String): ByteArray? {
    val wanted = url.local()
    val pictures =
      events
        .filter { it.url.local() == wanted }
        .ifEmpty {
          events.filter { it.url.local().substringBefore('?') == wanted.substringBefore('?') }
        }
    val image = pictures.lastOrNull { it.t <= at } ?: pictures.firstOrNull()
    return image?.let { capture.file(it.file) }
  }

  override fun loadBitmap(name: String): InputStream =
    ByteArrayInputStream(bytes(name) ?: ByteArray(0))

  private fun String.local(): String =
    if ("://" in this) "/" + substringAfter("://").substringAfter('/', "") else this
}

/** Frames of one card side by side, a line for each row, with what was happening over each. */
internal object ReplaySheet {
  private const val MAX_PX = 1_780
  private const val CELL_PX = 340
  private const val LABEL_PX = 40
  private const val GAP_PX = 12

  fun write(replays: List<SlotReplay>, directory: File, name: String): List<File> {
    val count = replays.maxOf { it.frames.size }
    val columns = (MAX_PX - GAP_PX) / (CELL_PX + GAP_PX)
    val tallest =
      replays
        .flatMap { it.frames }
        .mapNotNull { it.image }
        .maxOfOrNull { it.height * CELL_PX / it.width } ?: CELL_PX / 2
    val cellHeight = tallest.coerceAtMost(MAX_PX / 2 - LABEL_PX - GAP_PX * 2)
    val bandHeight = (LABEL_PX + cellHeight + GAP_PX) * replays.size + GAP_PX
    val bands = (MAX_PX / bandHeight).coerceAtLeast(1)
    return (0 until count).chunked(columns * bands).mapIndexed { page, indices ->
      val lines = indices.chunked(columns)
      val sheet =
        Bitmap.createBitmap(
          GAP_PX + lines.first().size * (CELL_PX + GAP_PX),
          lines.size * bandHeight,
          Bitmap.Config.ARGB_8888,
        )
      sheet.eraseColor(Color.WHITE)
      val canvas = Canvas(sheet)
      val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f }
      lines.forEachIndexed { line, frames ->
        replays.forEachIndexed { rowIndex, replay ->
          val top = line * bandHeight + GAP_PX + rowIndex * (LABEL_PX + cellHeight + GAP_PX)
          frames.forEachIndexed { column, index ->
            val frame = replay.frames.getOrNull(index) ?: return@forEachIndexed
            val left = GAP_PX + column * (CELL_PX + GAP_PX)
            text.color = Color.BLACK
            canvas.drawText(
              "${"%.2f".format(frame.t / 1000f)} s  ${frame.states.take(28)}",
              left.toFloat(),
              top + 15f,
              text,
            )
            text.color = Color.DKGRAY
            canvas.drawText(replay.row.name.lowercase(), left.toFloat(), top + 33f, text)
            val image = frame.image
            if (image == null) {
              text.color = Color.RED
              canvas.drawText(
                frame.problem.orEmpty().take(44),
                left.toFloat(),
                top + LABEL_PX + 20f,
                text,
              )
            } else {
              val scale =
                minOf(CELL_PX.toFloat() / image.width, cellHeight.toFloat() / image.height)
              canvas.drawBitmap(
                image,
                null,
                android.graphics.RectF(
                  left.toFloat(),
                  (top + LABEL_PX).toFloat(),
                  left + image.width * scale,
                  top + LABEL_PX + image.height * scale,
                ),
                Paint(Paint.FILTER_BITMAP_FLAG),
              )
            }
          }
        }
      }
      val suffix = if (count > columns * bands) "-${page + 1}" else ""
      File(directory, "$name$suffix.png").also { file ->
        file.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
      }
    }
  }
}
