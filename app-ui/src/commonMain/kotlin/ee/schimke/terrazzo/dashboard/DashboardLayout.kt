package ee.schimke.terrazzo.dashboard

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.SectionSpan
import ee.schimke.ha.model.SectionsGrid
import ee.schimke.ha.model.SectionsGridLayout
import ee.schimke.ha.model.ViewHeader
import ee.schimke.ha.model.arrayOrNull
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.model.visibilityShows
import ee.schimke.ha.rc.CardWidthClass
import ee.schimke.terrazzo.shared.visibleDashboardCard
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull

/**
 * Structured projection of a Lovelace [Dashboard] that preserves the pieces the renderer needs to
 * lay out faithfully:
 *
 * - **views** keep their order and titles so multi-view dashboards can render boundaries (most
 *   dashboards have one view; HA tabs map to views, which we don't expose as tabs yet).
 * - **sections** keep their titles. HA's modern dashboard model uses sections as the column unit on
 *   wide screens; we mirror that on Expanded widths and stack-with-headings on Compact.
 * - **orphan cards** are the legacy `view.cards` array used before sections existed. They render as
 *   a single column above any sections in the same view.
 *
 * The previous renderer concatenated all cards from all views and sections into one flat list
 * ([flattenCards] in `DashboardViewScreen`), which threw away every grouping signal HA exposes.
 * This type keeps those signals so the layout layer can reflow them per width class.
 */
data class DashboardLayout(val views: List<ViewLayout>) {
  val sectionCount: Int
    get() = views.sumOf { it.sections.size }

  val isEmpty: Boolean
    get() = views.all { it.orphanCards.isEmpty() && it.sections.isEmpty() && it.header == null }
}

data class ViewLayout(
  val title: String?,
  /**
   * Lovelace's [ee.schimke.ha.model.View.path] — the optional view slug. Used as part of the stable
   * key for pinned sections so that reordering views in HA doesn't silently invalidate pins (the
   * path is the only sort-stable handle a view exposes).
   */
  val viewPath: String,
  val orphanCards: List<CardConfig>,
  val sections: List<SectionLayout>,
  /** The sections view's `header`; its card renders above the sections at full width. */
  val header: ViewHeader? = null,
  /** HA's `max_columns` for the sections grid (null = HA's default of 4). */
  val maxColumns: Int? = null,
  /** HA's `dense_section_placement`. */
  val denseSectionPlacement: Boolean = false,
) {
  /**
   * Place this view's sections in a view [viewWidthDp] wide inside a window [windowWidthDp] wide,
   * with HA's sections-grid rules ([SectionsGrid.layoutInView]: responsive column gap, 24 dp row
   * gap, one column gap of padding either side). [singleTrackMaxWidthDp] caps a layout whose
   * sections all span the full width.
   */
  fun sectionsGrid(
    viewWidthDp: Float,
    windowWidthDp: Float = viewWidthDp,
    singleTrackMaxWidthDp: Float? = null,
  ): SectionsGridLayout =
    SectionsGrid.layoutInView(
      spans = sections.map { SectionSpan(it.columnSpan, it.rowSpan) },
      viewWidthDp = viewWidthDp,
      windowWidthDp = windowWidthDp,
      maxColumns = maxColumns,
      dense = denseSectionPlacement,
      singleTrackMaxWidthDp = singleTrackMaxWidthDp,
    )
}

data class SectionLayout(
  val title: String?,
  val cards: List<CardConfig>,
  /** HA's `column_span` (null = 1), clamped to the grid's columns when placed. */
  val columnSpan: Int? = null,
  /** HA's `row_span` (null = 1). */
  val rowSpan: Int? = null,
  /** Its place among the view's sections as configured, whichever of them show ([shown]). */
  val index: Int = 0,
  /** HA's `visibility` conditions for the section. */
  val visibility: JsonElement? = null,
  /** Every card configured in the section, where [cards] are the ones that show ([shown]). */
  val authoredCards: List<CardConfig> = cards,
)

/**
 * This layout with only what shows under [snapshot]: cards, sections and headers that their
 * `visibility:` (or a `conditional`'s conditions) hides are left out, and so is a section whose
 * cards are all hidden, so none of them keeps a gap or a heading. Views stay.
 */
fun DashboardLayout.shown(snapshot: HaSnapshot): DashboardLayout {
  fun List<CardConfig>.showing() = filter { visibleDashboardCard(it, snapshot) != null }
  return copy(
    views =
      views.map { view ->
        view.copy(
          orphanCards = view.orphanCards.showing(),
          sections =
            view.sections.mapNotNull { section ->
              if (!visibilityShows(section.visibility, snapshot)) return@mapNotNull null
              val cards = section.authoredCards.showing()
              if (cards.isEmpty() && section.authoredCards.isNotEmpty()) null
              else section.copy(cards = cards)
            },
          header =
            view.header?.takeIf { header ->
              header.card?.let { visibleDashboardCard(it, snapshot) } != null
            },
        )
      },
  )
}

/**
 * Project a Lovelace dashboard payload onto [DashboardLayout]. View / section / card order is
 * preserved. Empty views (no orphans, no sections) survive the projection — the renderer drops them
 * with [DashboardLayout.isEmpty] handling rather than us pruning here, so a dashboard that
 * legitimately has zero cards still surfaces a "no cards" empty state instead of the loading
 * spinner.
 */
fun buildDashboardLayout(dashboard: Dashboard): DashboardLayout =
  DashboardLayout(
    views =
      dashboard.views.mapIndexed { viewIndex, view ->
        ViewLayout(
          title = view.title,
          viewPath = view.path?.takeIf { it.isNotEmpty() } ?: "view-$viewIndex",
          orphanCards = view.cards,
          sections =
            view.sections.mapIndexed { index, section ->
              SectionLayout(
                title = section.title,
                cards = section.cards,
                columnSpan = section.columnSpan,
                rowSpan = section.rowSpan,
                index = index,
                visibility = section.visibility,
              )
            },
          header = view.header?.takeIf { it.card != null },
          maxColumns = view.maxColumns,
          denseSectionPlacement = view.denseSectionPlacement == true,
        )
      },
  )

/**
 * What heads a stacked section, and the cards left under it: its own title, else a first card that
 * only names the section, else its number. [icon] is that card's own (`mdi:garage`).
 */
data class SectionHeadingModel(
  val title: String,
  val visibleCards: List<CardConfig>,
  val icon: String? = null,
)

private val SECTION_HEADER_CARD_TYPES: Set<String> = setOf("heading", "button", "tile", "entity")

fun resolveSectionHeading(section: SectionLayout, sectionIndex: Int): SectionHeadingModel {
  section.title?.let {
    return SectionHeadingModel(title = it, visibleCards = section.cards)
  }
  val firstCard = section.cards.firstOrNull()
  if (firstCard != null && firstCard.canActAsSectionHeader()) {
    return SectionHeadingModel(
      title = firstCard.headingLikeTitle(),
      visibleCards = section.cards.drop(1),
      icon = firstCard.raw["icon"]?.primitiveOrNull?.contentOrNull,
    )
  }
  return SectionHeadingModel(title = "Section ${sectionIndex + 1}", visibleCards = section.cards)
}

/** Whether the section has a name of its own: a title, or a heading card at its start. */
val SectionLayout.namesItself: Boolean
  get() =
    title != null ||
      cards.firstOrNull()?.let { it.type == "heading" && it.canActAsSectionHeader() } == true

private fun CardConfig.canActAsSectionHeader(): Boolean {
  if (type !in SECTION_HEADER_CARD_TYPES) return false
  val entity = raw["entity"]?.primitiveOrNull?.contentOrNull
  val entities = raw["entities"]?.arrayOrNull?.isNotEmpty() == true
  return entity.isNullOrBlank() && !entities && headingLikeTitle().isNotBlank()
}

private fun CardConfig.headingLikeTitle(): String =
  raw["title"]?.primitiveOrNull?.contentOrNull
    ?: raw["heading"]?.primitiveOrNull?.contentOrNull
    ?: raw["name"]?.primitiveOrNull?.contentOrNull
    ?: type

/**
 * One emitted dashboard row in the LazyColumn. Either a single full-width card or a cluster of
 * compact cards sharing the row.
 */
data class DashboardRow(val cards: List<CardConfig>)

/**
 * Group consecutive cards by [CardWidthClass], then chunk Compact groups into rows of [perRow].
 * Authored order is preserved — a Full card between two Compact runs splits them into two clusters.
 */
fun packAndChunk(
  cards: List<CardConfig>,
  perRow: Int,
  widthClassOf: (CardConfig) -> CardWidthClass,
): List<DashboardRow> = buildList {
  val pending = mutableListOf<CardConfig>()
  fun flushPending() {
    if (pending.isEmpty()) return
    pending.chunked(perRow).forEach { add(DashboardRow(it.toList())) }
    pending.clear()
  }
  for (card in cards) {
    if (widthClassOf(card) == CardWidthClass.Full) {
      flushPending()
      add(DashboardRow(listOf(card)))
    } else {
      pending += card
    }
  }
  flushPending()
}
