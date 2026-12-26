package ee.schimke.terrazzo.desktop.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rcplayer.compose.LocalRcTimeSource
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.rcInputComponents
import ee.schimke.composeai.rcplayer.runtime.RcInputDrafts
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.composeai.rcplayer.runtime.RcTimeSnapshot
import ee.schimke.composeai.rcplayer.runtime.RcTimeSource
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.SectionsGrid
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.LovelaceSectionCardFlow
import ee.schimke.ha.rc.LovelaceSectionsGrid
import ee.schimke.ha.rc.cardWidthClass
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import ee.schimke.ha.rc.components.terrazzoColorScheme
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.sectionFlowItems
import ee.schimke.terrazzo.dashboard.SectionLayout
import ee.schimke.terrazzo.dashboard.ViewLayout
import ee.schimke.terrazzo.dashboard.namesItself
import ee.schimke.terrazzo.dashboard.packAndChunk
import ee.schimke.terrazzo.dashboard.resolveSectionHeading
import ee.schimke.terrazzo.shared.RcDisabledWarning
import ee.schimke.terrazzo.shared.RcErrorBoundary
import ee.schimke.terrazzo.ui.WindowSize
import ee.schimke.terrazzo.ui.layoutConfig
import kotlin.time.Instant
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime

/** What the composables below draw: the captured cards, and who hears of them. */
internal class PreviewScene(
  val cards: Map<CardConfig, PreviewCard>,
  val snapshot: HaSnapshot,
  val clock: HaClock,
  val registry: CardRegistry,
  val look: PreviewLook,
  /** Hears where each card is laid out. */
  val onCardPlaced: (CardConfig, LayoutCoordinates) -> Unit = { _, _ -> },
  /** Hears a tap's action. Nothing here can send one: the preview has no connection to a home. */
  val onEvent: (CardConfig, RcPlayerEvent) -> Unit = { _, _ -> },
)

/**
 * [view] as the phone app's dashboard screen (`DashboardViewScreen` in `:app`) lays it out at
 * [width]: the same section groups, headings, card flow and document player, without the app's
 * bars.
 */
@Composable
internal fun PreviewDashboardView(
  view: ViewLayout,
  width: Dp,
  scene: PreviewScene,
  modifier: Modifier = Modifier,
) {
  val look = scene.look
  val palette = look.cardStyle.cardPalette(ThemeStyle.entries.first(), look.dark)
  val scheme = terrazzoColorScheme(ThemeStyle.entries.first(), look.dark)
  val background =
    if (look.cardStyle.id == HaUberTheme.Classic.id) scheme.surface else palette.dashboardBackground
  val config = layoutConfig(WindowSize.fromWidthDp(width.value.toInt()))
  val grid =
    view.sectionsGrid(
      width.value,
      singleTrackMaxWidthDp = config.maxContentWidth.takeIf { it != Dp.Unspecified }?.value,
    )
  val timeSource = remember(scene.clock) { scene.clock.asRcTimeSource() }
  MaterialTheme(colorScheme = scheme) {
    CompositionLocalProvider(LocalRcTimeSource provides timeSource) {
      Column(
        modifier
          .background(background)
          .fillMaxWidth()
          .padding(horizontal = config.horizontalGutter)
          .padding(bottom = ItemGap),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        val content =
          Modifier.padding(top = ItemGap)
            .padding(
              horizontal =
                (grid.horizontalPaddingDp.dp - config.horizontalGutter).coerceAtLeast(0.dp),
            )
            .widthIn(max = grid.maxWidthDp.dp)
            .fillMaxWidth()
        view.header?.let { header ->
          header.card?.let { card ->
            Box(
              content.padding(top = 8.dp),
              contentAlignment = if (header.centered) Alignment.TopCenter else Alignment.TopStart,
            ) {
              Card(card, scene, Modifier.widthIn(max = SectionsGrid.HEADER_MAX_WIDTH_DP.dp))
            }
          }
        }
        packAndChunk(view.orphanCards, config.compactCardsPerRow) {
            scene.registry.cardWidthClass(it, scene.snapshot)
          }
          .forEach { row ->
            Row(
              Modifier.padding(top = ItemGap).widthIn(max = config.maxContentWidth).fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              row.cards.forEach { Card(it, scene, Modifier.weight(1f)) }
            }
          }
        if (view.sections.isEmpty()) return@Column
        if (grid.singleTrack)
          view.sections.forEachIndexed { index, section ->
            StackedSection(section, index, scene, content)
          }
        else
          LovelaceSectionsGrid(grid, content) {
            view.sections.forEach { section ->
              SectionSurface(scene) {
                section.title?.let { SectionHeading(it) }
                SectionCards(section.cards, scene)
              }
            }
          }
      }
    }
  }
}

@Composable
private fun StackedSection(
  section: SectionLayout,
  index: Int,
  scene: PreviewScene,
  modifier: Modifier,
) {
  SectionSurface(scene, modifier) {
    if (section.namesItself) {
      val heading = resolveSectionHeading(section, index)
      // A heading card that names the section is drawn as the section's own heading.
      val titled = section.cards.firstOrNull()?.takeIf { heading.visibleCards.firstOrNull() !== it }
      SectionHeading(
        heading.title,
        Modifier.onPlaced { at -> titled?.let { scene.onCardPlaced(it, at) } },
        icon = heading.icon,
        collapsible = true,
      )
      SectionCards(heading.visibleCards, scene)
    } else SectionCards(section.cards, scene)
  }
}

@Composable
private fun SectionSurface(
  scene: PreviewScene,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val palette = scene.look.cardStyle.cardPalette(ThemeStyle.entries.first(), scene.look.dark)
  Surface(
    color = palette.sectionBackground,
    shape = RoundedCornerShape(20.dp),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      Modifier.padding(horizontal = 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      content()
    }
  }
}

/** A section's title; when [collapsible], with the arrow that folds the section on the phone. */
@Composable
private fun SectionHeading(
  title: String,
  modifier: Modifier = Modifier,
  icon: String? = null,
  collapsible: Boolean = false,
) {
  Row(
    // The phone's row is as tall as its 48 dp pin button.
    modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    remember(icon) { HaIconMap.mdi(icon) }
      ?.let {
        Icon(
          it,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.padding(end = 8.dp).size(20.dp),
        )
      }
    Text(
      title,
      Modifier.weight(1f),
      style =
        MaterialTheme.typography.titleLarge.copy(
          fontFamily = PreviewTypefaces.default,
          fontWeight = FontWeight.Medium,
        ),
      color = MaterialTheme.colorScheme.onSurface,
    )
    if (collapsible)
      Icon(
        Icons.Filled.ExpandLess,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface,
      )
  }
}

@Composable
private fun SectionCards(cards: List<CardConfig>, scene: PreviewScene) {
  LovelaceSectionCardFlow(
    sectionFlowItems(cards, scene.snapshot, scene.registry),
    Modifier.fillMaxWidth(),
  ) {
    cards.forEach { Card(it, scene, Modifier.fillMaxWidth()) }
  }
}

@Composable
private fun Card(config: CardConfig, scene: PreviewScene, modifier: Modifier) {
  Box(modifier.fillMaxWidth().onPlaced { scene.onCardPlaced(config, it) }) {
    val card = scene.cards.getValue(config)
    val document = card.document
    if (document == null) {
      RcDisabledWarning(card.notes.lastOrNull().orEmpty())
      return@Box
    }
    val values =
      remember(card) { mutableStateMapOf<String, RcNamedValue>().apply { putAll(card.values) } }
    val inputs = remember(card) { rcInputComponents(RcInputDrafts(), editable = true) }
    RcErrorBoundary(card.bytes, namedValues = { card.values }) { fail ->
      RcComposePlayer(
        document,
        NoPictures,
        customComponents = inputs,
        modifier = UnboundedHeight,
        namedValues = values,
        onEvent = { event -> runCatching { scene.onEvent(config, event) }.onFailure(fail) },
        typefaces = PreviewTypefaces,
      )
    }
  }
}

/** A draft's pictures sit behind the home's sign-in, which the preview doesn't have. */
internal val NoPictures = RcImageLoader { null }

/** The card at the height its document wants, as the phone's player measures it. */
private val UnboundedHeight: Modifier = Modifier.layout { measurable, constraints ->
  val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
  layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** The player's clock at this one's time, so a card's "3 h ago" and its clock face agree. */
internal fun HaClock.asRcTimeSource(): RcTimeSource {
  val clock = this
  return object : RcTimeSource {
    override fun currentTimeMillis(): Long = clock.now().toEpochMilliseconds()

    override fun snapshot(epochMillis: Long): RcTimeSnapshot {
      val instant = Instant.fromEpochMilliseconds(epochMillis)
      val local = instant.toLocalDateTime(clock.zone())
      return RcTimeSnapshot(
        epochMillis = epochMillis,
        year = local.year,
        month = local.month.ordinal + 1,
        dayOfMonth = local.day,
        dayOfYear = local.dayOfYear,
        hour = local.hour,
        minute = local.minute,
        second = local.second,
        isoDayOfWeek = local.dayOfWeek.ordinal + 1,
        offsetSeconds = clock.zone().offsetAt(instant).totalSeconds,
      )
    }
  }
}

private val ItemGap = 12.dp
