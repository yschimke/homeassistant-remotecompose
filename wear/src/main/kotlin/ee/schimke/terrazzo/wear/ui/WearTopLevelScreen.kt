package ee.schimke.terrazzo.wear.ui

import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.PinnedCard
import ee.schimke.terrazzo.wearsync.proto.PinnedCardSet
import ee.schimke.terrazzo.wearsync.proto.PinnedSection
import ee.schimke.terrazzo.wearsync.proto.PinnedSectionSet
import ee.schimke.terrazzo.wearsync.proto.WearSettings

/**
 * Wear's top-level screen. Replaces the legacy "home" surface — there is no longer a separate
 * landing page; the pinned set IS the landing page.
 *
 * Renders the user's pinned items (cards + sections) as a single list ordered by
 * [PinnedCard.orderIndex] / [PinnedSection.orderIndex], which the mobile pin store keeps in
 * lockstep:
 *
 * - **Pinned sections** show as a tonal button with the section title + "N cards"; tap drills into
 *   [WearSectionScreen].
 * - **Pinned cards** play their Remote Compose content inline: the user pinned them precisely
 *   because they want top-level access. A long press (or a tap the card doesn't take) opens one
 *   full screen ([onOpenCard], [WearCardScreen]).
 *
 * A double pinch scrolls to the next entry ([WearListScreen]'s gesture scroll).
 *
 * Cards inside a section can also be pinned independently as top-level entries; in that case they
 * show twice (once at the top level, once inside the section). That's the v1 behaviour deliberately
 * — the user pinned both, we render both.
 *
 * The watch only shows what the phone chose: everything is pinned, ordered and styled there. With
 * nothing pinned the list says so and offers to open the phone app ([onOpenOnPhone]).
 *
 * "All dashboards", "Widgets" (on watches that show them, [onOpenWidgets]) and "Settings" stay at
 * the bottom as utility destinations.
 */
@Composable
fun WearTopLevelScreen(
  settings: WearSettings,
  pinned: PinnedCardSet,
  sections: PinnedSectionSet,
  values: WearValues,
  onOpenSection: (PinnedSection) -> Unit,
  onBrowseDashboards: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
  onInputSend: (suspend (String, Map<String, String>) -> Unit)? = null,
  onOpenCard: (sectionKey: String?, card: CardSummary) -> Unit = { _, _ -> },
  onOpenOnPhone: (() -> Unit)? = null,
  onOpenWidgets: (() -> Unit)? = null,
  onNavigate: (String) -> Unit = {},
) {
  val items = remember(pinned, sections) { mergeOrdered(pinned.cards, sections.sections) }
  val expandedSections = remember { mutableStateListOf<String>() }
  // The pinned list composes here: the launch is fully drawn (`timeToFullDisplayMs`).
  ReportDrawn()

  val rows =
    buildList<HomeRow> {
      items.forEach { entry ->
        add(HomeRow.Entry(entry))
        if (entry is TopLevelEntry.Section && entry.section.sectionKey in expandedSections) {
          entry.section.cards.forEach { card -> add(HomeRow.SectionCard(entry.section, card)) }
        }
      }
    }
  WearListScreen(modifier = modifier, spacing = 6.dp, gestureScroll = true) { spec ->
    item {
      ListHeader(
        modifier = wearHeaderModifier(spec),
        transformation = SurfaceTransformation(spec),
      ) {
        Text("Pinned")
      }
    }
    if (settings.demoMode) {
      item { DemoBanner(modifier = wearTextModifier(spec)) }
    }

    if (items.isEmpty()) {
      WEAR_EMPTY_PINNED.forEach { text ->
        item { EmptyPinned(text, modifier = wearTextModifier(spec)) }
      }
      onOpenOnPhone?.let { open ->
        item {
          OpenOnPhoneButton(
            open,
            modifier = wearButtonModifier(spec),
            transformation = SurfaceTransformation(spec),
          )
        }
      }
    } else {
      items(rows, key = { it.key }) { row ->
        when (row) {
          is HomeRow.Entry ->
            when (val entry = row.entry) {
              is TopLevelEntry.Card -> {
                val card = entry.card.card
                if (card.type == ee.schimke.ha.model.MESSAGE_CARD_TYPE) {
                  WearMessageCard(card.rawJson, values, onInputSend, wearCardModifier(spec))
                } else {
                  WearRemoteCard(
                    card,
                    values,
                    modifier = wearCardModifier(spec),
                    onOpen = { onOpenCard(null, card) },
                    onNavigate = onNavigate,
                  )
                }
              }
              is TopLevelEntry.Section -> {
                val section = entry.section
                val expanded = section.sectionKey in expandedSections
                PinnedSectionRow(
                  section = section,
                  expanded = expanded,
                  modifier = wearButtonModifier(spec),
                  transformation = SurfaceTransformation(spec),
                  onClick = {
                    if (expanded) expandedSections.remove(section.sectionKey)
                    else expandedSections += section.sectionKey
                  },
                )
              }
            }
          is HomeRow.SectionCard -> {
            val card = row.card
            if (card.type == ee.schimke.ha.model.MESSAGE_CARD_TYPE) {
              WearMessageCard(card.rawJson, values, onInputSend, wearCardModifier(spec))
            } else {
              WearRemoteCard(
                card,
                values,
                modifier = wearCardModifier(spec),
                onOpen = { onOpenCard(row.section.sectionKey, card) },
                onNavigate = onNavigate,
              )
            }
          }
        }
      }
    }

    item {
      Button(
        onClick = onBrowseDashboards,
        modifier = wearButtonModifier(spec),
        transformation = SurfaceTransformation(spec),
        colors = ButtonDefaults.filledTonalButtonColors(),
      ) {
        Text("All dashboards")
      }
    }
    onOpenWidgets?.let { open ->
      item {
        Button(
          onClick = open,
          modifier = wearButtonModifier(spec),
          transformation = SurfaceTransformation(spec),
          colors = ButtonDefaults.filledTonalButtonColors(),
        ) {
          Text("Widgets")
        }
      }
    }
    item {
      Button(
        onClick = onOpenSettings,
        modifier = wearButtonModifier(spec),
        transformation = SurfaceTransformation(spec),
        colors = ButtonDefaults.filledTonalButtonColors(),
      ) {
        Text("Settings")
      }
    }
  }
}

/**
 * Interleave pinned cards and pinned sections by their shared `orderIndex`. Tie-break by stable key
 * so renders don't flicker when two pins share an index.
 */
internal fun mergeOrdered(
  cards: List<PinnedCard>,
  sections: List<PinnedSection>,
): List<TopLevelEntry> {
  val combined = ArrayList<TopLevelEntry>(cards.size + sections.size)
  cards.forEach { combined += TopLevelEntry.Card(it) }
  sections.forEach { combined += TopLevelEntry.Section(it) }
  return combined.sortedWith(compareBy<TopLevelEntry> { it.orderIndex }.thenBy { it.key })
}

internal sealed interface TopLevelEntry {
  val key: String
  val orderIndex: Int

  data class Card(val card: PinnedCard) : TopLevelEntry {
    override val key: String
      get() = "card:${card.cardKey.ifEmpty { card.card.primaryEntityId }}"

    override val orderIndex: Int
      get() = card.orderIndex
  }

  data class Section(val section: PinnedSection) : TopLevelEntry {
    override val key: String
      get() = "section:${section.sectionKey.ifEmpty { section.title }}"

    override val orderIndex: Int
      get() = section.orderIndex
  }
}

/** One rendered home-list row; expanded section cards are flattened into the list scope. */
private sealed interface HomeRow {
  val key: String

  data class Entry(val entry: TopLevelEntry) : HomeRow {
    override val key: String = entry.key
  }

  data class SectionCard(val section: PinnedSection, val card: CardSummary) : HomeRow {
    override val key: String = "${section.sectionKey}:${card.rawJson}"
  }
}

@Composable
private fun DemoBanner(modifier: Modifier = Modifier) {
  Box(
    modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = "Demo data from your phone",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.tertiary,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun EmptyPinned(text: String, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier.fillMaxWidth(),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      textAlign = TextAlign.Center,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/**
 * Opens Terrazzo on the phone, where everything the watch shows is chosen: the watch only views.
 */
@Composable
internal fun OpenOnPhoneButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  transformation: SurfaceTransformation? = null,
) {
  Button(
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
    transformation = transformation,
    colors = ButtonDefaults.filledTonalButtonColors(),
  ) {
    Text("Open on phone")
  }
}

/** The pinned list with nothing pinned: where to choose what the watch shows, an item each. */
internal val WEAR_EMPTY_PINNED =
  listOf(
    "Nothing pinned yet.",
    "On your phone, long-press a card and turn on Show on watch, or tap a section's pin.",
  )

@Composable
private fun PinnedSectionRow(
  section: PinnedSection,
  expanded: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  transformation: SurfaceTransformation? = null,
) {
  val title = section.title.ifEmpty { "Section" }
  val cardCount = section.cards.size
  Button(
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
    transformation = transformation,
    colors = ButtonDefaults.filledTonalButtonColors(),
  ) {
    Column {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text =
          "$cardCount card${if (cardCount == 1) "" else "s"} · " +
            if (expanded) "Collapse" else "Expand",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
