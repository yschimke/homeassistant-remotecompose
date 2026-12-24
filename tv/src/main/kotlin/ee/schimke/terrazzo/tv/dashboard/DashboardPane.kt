package ee.schimke.terrazzo.tv.dashboard

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Tab
import androidx.tv.material3.TabDefaults
import androidx.tv.material3.TabRow
import androidx.tv.material3.TabRowDefaults
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.SectionsGridLayout
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.LocalCardCaptureEpoch
import ee.schimke.ha.rc.LocalRelativeTimeTick
import ee.schimke.ha.rc.LovelaceSectionCardFlow
import ee.schimke.ha.rc.LovelaceSectionsGrid
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.rememberRelativeTimeTick
import ee.schimke.ha.rc.sectionFlowItems
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.dashboard.DashboardLayout
import ee.schimke.terrazzo.dashboard.ViewLayout
import ee.schimke.terrazzo.dashboard.buildDashboardLayout
import ee.schimke.terrazzo.dashboard.shown
import ee.schimke.terrazzo.shared.inThisWindow
import ee.schimke.terrazzo.tv.ui.OnTvSurface
import ee.schimke.terrazzo.tv.ui.TV_EDGE_Y

/** [board]'s views as they show now, and the snapshot to draw them with. */
@Composable
internal fun rememberLayout(board: LiveBoard): Pair<DashboardLayout, HaSnapshot>? {
  val dashboard = board.dashboard ?: return null
  val snapshot = board.snapshot.inThisWindow()
  val configured = remember(dashboard) { buildDashboardLayout(dashboard) }
  return remember(configured, snapshot) { configured.shown(snapshot) } to snapshot
}

/** What a card in [session] is drawn with: a clock for "3 min ago", and the demo's own changes. */
@Composable
internal fun ProvideCardUpdates(session: HaSession, content: @Composable () -> Unit) {
  val demo = (session as? DemoHaSession)?.actionRouter
  val epoch by produceState(0L, demo) { demo?.epoch?.collect { value = it } }
  CompositionLocalProvider(
    LocalRelativeTimeTick provides rememberRelativeTimeTick(),
    LocalCardCaptureEpoch provides epoch,
    content = content,
  )
}

/**
 * [board], browsed with a remote: its views as tabs, and the one at [view] laid out as Home
 * Assistant lays it out for this width.
 */
@Composable
internal fun DashboardPane(
  session: HaSession,
  board: LiveBoard,
  view: Int,
  onView: (Int) -> Unit,
  onCard: (CardConfig) -> Unit,
  content: FocusRequester,
  modifier: Modifier = Modifier,
) {
  val shown = rememberLayout(board)
  if (shown == null) {
    Waiting(board.failed, modifier)
    return
  }
  val (layout, snapshot) = shown
  val index = view.coerceIn(0, (layout.views.size - 1).coerceAtLeast(0))
  val current = layout.views.getOrNull(index)
  Column(modifier.fillMaxSize()) {
    val colors = MaterialTheme.colorScheme
    // Up from the cards lands on the open view's tab, wherever the card is: stopping on another
    // one would open it.
    val openTab = remember { FocusRequester() }
    if (layout.views.size > 1)
      TabRow(
        selectedTabIndex = index,
        modifier =
          Modifier.padding(start = 4.dp, bottom = 12.dp)
            .focusProperties { onEnter = { openTab.requestFocus() } }
            .focusGroup(),
        indicator = { positions, active ->
          positions.getOrNull(index)?.let {
            TabRowDefaults.PillIndicator(
              currentTabPosition = it,
              doesTabRowHaveFocus = active,
              activeColor = colors.primary,
              inactiveColor = colors.surfaceContainerHighest,
            )
          }
        },
      ) {
        layout.views.forEachIndexed { i, it ->
          Tab(
            selected = i == index,
            onFocus = { onView(i) },
            modifier = if (i == index) Modifier.focusRequester(openTab) else Modifier,
            colors =
              TabDefaults.pillIndicatorTabColors(
                contentColor = colors.onSurfaceVariant,
                inactiveContentColor = colors.onSurfaceVariant,
                selectedContentColor = colors.onSurface,
                focusedContentColor = colors.onPrimary,
                focusedSelectedContentColor = colors.onPrimary,
              ),
          ) {
            OnTvSurface {
              Text(
                it.title ?: "View ${i + 1}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
              )
            }
          }
        }
      }
    if (current == null || current.isEmpty) {
      Message("Nothing to show here.")
      return@Column
    }
    key(board.path, current.viewPath) {
      // The card the remote was on, to come back to from the menu or the tabs. focusRestorer
      // chose the first card in sight instead.
      var last by remember { mutableStateOf<FocusRequester?>(null) }
      ViewCards(
        session,
        current,
        snapshot,
        Modifier.focusRequester(content)
          .focusProperties { onEnter = { runCatching { last?.requestFocus() } } }
          .focusGroup(),
        contentPadding = PaddingValues(top = 8.dp, bottom = TV_EDGE_Y + 8.dp),
        onFocus = { last = it },
        onCard = onCard,
      )
    }
  }
}

internal val ViewLayout.isEmpty: Boolean
  get() = orphanCards.isEmpty() && sections.all { it.cards.isEmpty() } && header == null

/** The cards of one [view], scrolling. With no [onCard] the remote doesn't stop on them. */
@Composable
internal fun ViewCards(
  session: HaSession,
  view: ViewLayout,
  snapshot: HaSnapshot,
  modifier: Modifier = Modifier,
  state: LazyListState = rememberLazyListState(),
  contentPadding: PaddingValues = PaddingValues(),
  onFocus: (FocusRequester) -> Unit = {},
  onCard: ((CardConfig) -> Unit)?,
) {
  val registry = remember { defaultRegistry() }
  @Composable
  fun card(card: CardConfig) {
    val here = remember { FocusRequester() }
    TvCard(
      card,
      snapshot,
      registry,
      session.baseUrl,
      Modifier.focusRequester(here).onFocusChanged { if (it.isFocused) onFocus(here) },
      onClick = onCard?.let { { it(card) } },
    )
  }
  ProvideCardUpdates(session) {
    BoxWithConstraints(modifier) {
      val width = maxWidth
      val rows = remember(view, width) { sectionRows(view.sectionsGrid(width.value)) }
      LazyColumn(
        Modifier.fillMaxSize(),
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        view.header?.card?.let {
          item(key = "header") { Box(Modifier.padding(horizontal = 6.dp)) { card(it) } }
        }
        if (view.orphanCards.isNotEmpty())
          item(key = "cards") {
            ShortestColumn(minWidth = MASONRY_COLUMN, gap = 12.dp) {
              view.orphanCards.forEach { card(it) }
            }
          }
        rows.forEachIndexed { r, (sections, grid) ->
          item(key = "row-$r") {
            LovelaceSectionsGrid(
              grid,
              Modifier.fillMaxWidth().padding(horizontal = 6.dp),
              columnGap = COLUMN_GAP,
            ) {
              sections.forEach { i ->
                SectionCards(view.sections[i].title, view.sections[i].cards, snapshot, registry) {
                  card(it)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SectionCards(
  title: String?,
  cards: List<CardConfig>,
  snapshot: HaSnapshot,
  registry: CardRegistry,
  card: @Composable (CardConfig) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    title
      ?.takeIf { it.isNotBlank() }
      ?.let {
        Text(
          it,
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
      }
    LovelaceSectionCardFlow(sectionFlowItems(cards, snapshot, registry)) {
      cards.forEach { Box { card(it) } }
    }
  }
}

/**
 * [grid] a row at a time, each with the indices of its sections, so a long dashboard is drawn as it
 * is scrolled to. One piece when a section spans several rows, since those hang together.
 */
internal fun sectionRows(grid: SectionsGridLayout): List<Pair<List<Int>, SectionsGridLayout>> {
  val indexed = grid.placements.withIndex()
  if (grid.placements.any { it.rowSpan > 1 })
    return listOf(grid.placements.indices.toList() to grid)
  return indexed
    .groupBy { it.value.row }
    .toSortedMap()
    .values
    .map { row ->
      row.map { it.index } to grid.copy(placements = row.map { it.value.copy(row = 0) })
    }
}

/**
 * Cards of a view without sections, as Home Assistant's masonry: each under the shortest column.
 */
@Composable
private fun ShortestColumn(minWidth: Dp, gap: Dp, content: @Composable () -> Unit) {
  Layout(content, Modifier.fillMaxWidth().padding(horizontal = 6.dp)) { cards, constraints ->
    val gapPx = gap.roundToPx()
    val columns =
      ((constraints.maxWidth + gapPx) / (minWidth.roundToPx() + gapPx)).coerceIn(
        1,
        cards.size.coerceAtLeast(1),
      )
    val width = (constraints.maxWidth - gapPx * (columns - 1)) / columns
    val bottoms = IntArray(columns)
    val placed = cards.map { card ->
      val placeable = card.measure(Constraints.fixedWidth(width))
      val column = bottoms.indices.minBy { bottoms[it] }
      val at = Triple(placeable, column * (width + gapPx), bottoms[column])
      // A card that shows nothing now takes no gap either.
      if (placeable.height > 0) bottoms[column] += placeable.height + gapPx
      at
    }
    layout(constraints.maxWidth, (bottoms.max() - gapPx).coerceAtLeast(0)) {
      placed.forEach { (placeable, x, y) -> placeable.place(x, y) }
    }
  }
}

@Composable
private fun Waiting(failed: Boolean, modifier: Modifier) {
  Box(modifier.fillMaxSize(), Alignment.Center) {
    if (failed) Message("Home Assistant can't open this dashboard now. Trying again.")
    else CircularProgressIndicator()
  }
}

@Composable
internal fun Message(text: String) {
  Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
    Text(
      text,
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}

private val MASONRY_COLUMN = 300.dp
private val COLUMN_GAP = 24.dp
