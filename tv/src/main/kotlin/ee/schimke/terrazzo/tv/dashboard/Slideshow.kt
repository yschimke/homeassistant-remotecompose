package ee.schimke.terrazzo.tv.dashboard

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.tv.ui.TV_EDGE_X
import ee.schimke.terrazzo.tv.ui.TV_EDGE_Y
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One screen of the slideshow: view [view] of the dashboard at [dashboard]. [turn] counts them, so
 * a home with a single view still starts over.
 */
internal data class Slide(val dashboard: Int, val view: Int, val turn: Int = 0)

/** The slide after [now], where dashboard [now] has [views] views and there are [dashboards]. */
internal fun nextSlide(now: Slide, views: Int, dashboards: Int): Slide =
  if (now.view + 1 < views) now.copy(view = now.view + 1, turn = now.turn + 1)
  else Slide((now.dashboard + 1) % dashboards.coerceAtLeast(1), 0, now.turn + 1)

/**
 * Every view of every one of [dashboards] in turn, for a TV left on: each stays a while, a tall one
 * scrolling to its end, and the screen stays awake. Any button on the remote goes back.
 */
@Composable
internal fun Slideshow(session: HaSession, dashboards: List<DashboardSummary>, onExit: () -> Unit) {
  val view = LocalView.current
  DisposableEffect(view) {
    view.keepScreenOn = true
    onDispose { view.keepScreenOn = false }
  }
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  BackHandler(onBack = onExit)
  var slide by remember { mutableStateOf(Slide(0, 0)) }
  // Slides passed over in a row, so a home with nothing to show doesn't spin.
  var skipped by remember { mutableIntStateOf(0) }
  Box(
    Modifier.fillMaxSize()
      .onPreviewKeyEvent {
        // On release, so the same press doesn't also act on the screen underneath.
        if (it.type == KeyEventType.KeyUp) onExit()
        true
      }
      .focusRequester(focus)
      .focusable(),
  ) {
    Crossfade(slide, animationSpec = tween(900), label = "slide") { shown ->
      val summary = dashboards.getOrNull(shown.dashboard) ?: return@Crossfade
      SlideContent(session, summary, shown) { views, empty ->
        if (shown != slide) return@SlideContent
        skipped = if (empty) skipped + 1 else 0
        if (skipped > MAX_SKIPPED) {
          delay(EMPTY_HOME_WAIT)
          skipped = 0
        }
        slide = nextSlide(shown, views, dashboards.size)
      }
    }
  }
}

@Composable
private fun SlideContent(
  session: HaSession,
  summary: DashboardSummary,
  slide: Slide,
  /** The slide has been shown, or has nothing to show; tells how many views its dashboard has. */
  onDone: suspend (views: Int, empty: Boolean) -> Unit,
) {
  val board = rememberLiveBoard(session, summary.urlPath)
  val shown = rememberLayout(board)
  val views = shown?.first?.views.orEmpty()
  val view = views.getOrNull(slide.view)
  val state = rememberLazyListState()
  val step = with(LocalDensity.current) { SCROLL_STEP.toPx() }
  val ready = view != null && !view.isEmpty
  val done by rememberUpdatedState(onDone)
  val count by rememberUpdatedState(views.size)
  val loaded = shown != null
  LaunchedEffect(ready, loaded, board.failed) {
    if (!ready) {
      // Loaded with nothing in it, refused, or a home that doesn't answer: on to the next.
      if (!loaded && !board.failed) delay(LOAD_WAIT)
      done(count, true)
      return@LaunchedEffect
    }
    delay(SLIDE_TIME)
    // A view taller than the TV moves on down, slowly enough to read.
    withTimeoutOrNull(MAX_SCROLL_TIME) {
      while (state.canScrollForward) {
        state.animateScrollBy(step, tween(1_800, easing = LinearEasing))
        delay(SCROLL_WAIT)
      }
    }
    done(count, false)
  }
  Column(
    Modifier.fillMaxSize().padding(horizontal = TV_EDGE_X, vertical = TV_EDGE_Y),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      listOfNotNull(summary.title, view?.title?.takeIf { it != summary.title })
        .joinToString("  ·  "),
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (shown == null) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
    else if (view != null) ViewCards(session, view, shown.second, state = state, onCard = null)
  }
}

private val SLIDE_TIME = 20.seconds
private val LOAD_WAIT = 15.seconds
private val SCROLL_WAIT = 6.seconds
private val MAX_SCROLL_TIME = 60.seconds
private val EMPTY_HOME_WAIT = 30.seconds
private val SCROLL_STEP = 220.dp
private const val MAX_SKIPPED = 30
