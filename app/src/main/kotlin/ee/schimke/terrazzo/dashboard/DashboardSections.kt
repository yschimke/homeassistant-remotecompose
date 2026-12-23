package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.SectionsGridLayout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A place the [SectionTabs] scroll to: section [sectionIndex] ([SectionLayout.index]) of view
 * [viewIndex], or its [heading] card further down. A null [sectionIndex] is what the view shows
 * outside its stacked sections: its loose cards, or all its sections side by side.
 */
internal data class SectionStop(
  val viewIndex: Int,
  val sectionIndex: Int?,
  val title: String,
  val heading: CardConfig? = null,
)

/**
 * The stops of a dashboard top to bottom. In a dashboard of one view: each stacked section, and
 * each title heading card inside one, as many dashboards put everything under headings in a single
 * section. With several views, only the sections, and a view with a single one goes by the view's
 * name: such views often start with the same heading. A view's loose cards or side-by-side sections
 * are one stop, named after the view.
 */
internal fun DashboardLayout.sectionStops(grids: List<SectionsGridLayout>): List<SectionStop> =
  views.flatMapIndexed { viewIndex, view ->
    val stacks = grids[viewIndex].singleTrack
    buildList {
      if (view.orphanCards.isNotEmpty() || (!stacks && view.sections.isNotEmpty())) {
        val fallback = if (viewIndex == 0) "Top" else "View ${viewIndex + 1}"
        add(SectionStop(viewIndex, null, view.title ?: fallback))
      }
      if (stacks) {
        val viewTitle = view.title.takeIf { views.size > 1 && view.sections.size == 1 && isEmpty() }
        view.sections.forEach { section ->
          val title = viewTitle ?: resolveSectionHeading(section, section.index).title
          add(SectionStop(viewIndex, section.index, title))
          // The first card is the section's own start, heading or not.
          if (views.size == 1)
            section.cards.drop(1).forEach { card ->
              card.titleHeading()?.let { add(SectionStop(viewIndex, section.index, it, card)) }
            }
        }
      }
    }
  }

/** What a `heading` card in HA's title style says, or null for any other card. */
private fun CardConfig.titleHeading(): String? {
  if (type != "heading") return null
  if ((raw["heading_style"] as? JsonPrimitive)?.contentOrNull == "subtitle") return null
  return (raw["heading"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}

/**
 * Which stop is being read, given the list item each starts at ([items]) and the [first] item on
 * screen: the last to have started, or the last of all once the list is scrolled to its end, where
 * a short last section never reaches the top. Stops folded away in a closed section share its item:
 * the section itself is the one read.
 */
internal fun currentStop(items: List<Int>, first: Int, atEnd: Boolean): Int {
  if (atEnd) return items.lastIndex
  val started = items.filter { it <= first }.maxOrNull() ?: return 0
  return items.indexOf(started)
}

/**
 * The dashboard's sections as a row of tabs above its cards: it says which section is being read,
 * and a tap goes straight to another. [items] are the list items the [stops] start at. [tapped] is
 * the stop last gone to; it stays selected until the list is dragged ([onDragged]), as a short
 * section near the end can't reach the top.
 */
@Composable
internal fun SectionTabs(
  stops: List<SectionStop>,
  items: List<Int>,
  listState: LazyListState,
  tapped: SectionStop?,
  onDragged: () -> Unit,
  onSelect: (SectionStop) -> Unit,
  modifier: Modifier = Modifier,
) {
  LaunchedEffect(listState) {
    listState.interactionSource.interactions.collect {
      if (it is DragInteraction.Start) onDragged()
    }
  }
  val reading by
    remember(items, listState) {
      derivedStateOf {
        val first = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.offset + it.size > 0 }
        currentStop(
          items,
          first?.index ?: 0,
          atEnd = listState.canScrollBackward && !listState.canScrollForward,
        )
      }
    }
  val selected = stops.indexOf(tapped).takeIf { it >= 0 } ?: reading
  SecondaryScrollableTabRow(
    selectedTabIndex = selected,
    modifier = modifier.testTag("section-tabs"),
    containerColor = Color.Transparent,
    contentColor = MaterialTheme.colorScheme.onSurface,
    edgePadding = 8.dp,
  ) {
    stops.forEachIndexed { index, stop ->
      Tab(
        selected = index == selected,
        onClick = { onSelect(stop) },
        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        text = {
          Text(
            stop.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
          )
        },
      )
    }
  }
}

/** How many items short of a far stop [scrollToStop] lands before it glides the rest of the way. */
private const val GLIDE_ITEMS = 2

/**
 * Bring item [index] to the top of the list. One that is off screen is approached from
 * [GLIDE_ITEMS] away, so a jump across a long dashboard is quick and doesn't draw every card on the
 * way, yet still shows which way it went.
 */
internal suspend fun LazyListState.scrollToStop(index: Int) {
  if (layoutInfo.visibleItemsInfo.none { it.index == index }) {
    val from =
      if (index > firstVisibleItemIndex) maxOf(firstVisibleItemIndex, index - GLIDE_ITEMS)
      else minOf(firstVisibleItemIndex, index + GLIDE_ITEMS)
    if (from != firstVisibleItemIndex) scrollToItem(from)
  }
  animateScrollToItem(index)
}
