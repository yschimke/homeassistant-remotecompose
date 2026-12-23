package ee.schimke.terrazzo.desktop.preview

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeCardStyle
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.components.HaUberTheme
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** A card everywhere it can be put, in each situation, as `report.json` holds it. */
@Serializable
internal data class PlacedReport(
  val situation: String,
  /** "1x1" to "4x3" on the launcher, "watch small" or "watch large". */
  val place: String,
  val width: Int,
  val height: Int,
  val drawnBy: String,
  /** What nobody should be shown: fix it first. */
  val problems: List<String> = emptyList(),
  /** Worth a look. */
  val remarks: List<String> = emptyList(),
)

/** What [drawPlaces] made of a card: the pictures, and what it found in them. */
internal class CardPlaces(
  val sheets: List<ByteArray>,
  val reports: List<PlacedReport>,
  /** The findings by kind, each with where it was seen. */
  val summary: List<String>,
)

/** Whether [card] is one people put on a home screen or a watch: a heading isn't. */
internal fun canBePlaced(card: CardConfig): Boolean = card.type != CardTypes.HEADING

/** Draws [card] in the app, on the launcher and on the watch, in each of [situations]. */
internal suspend fun drawPlaces(
  card: CardConfig,
  title: String,
  situations: List<Situation>,
  places: List<PreviewPlace>,
  clock: HaClock,
  registry: CardRegistry,
  look: PreviewLook,
): CardPlaces {
  val leaf = remoteComposeInnerCard(card) ?: card
  val style = remoteComposeCardStyle(card)?.let(HaUberTheme::byId) ?: look.cardStyle
  // The watch is always dark, whatever the phone is.
  val watchLook = look.copy(dark = true)
  val seen = linkedMapOf<FindingKind, MutableList<Triple<String, String, Finding>>>()
  val reports = mutableListOf<PlacedReport>()
  val bands = situations.map { situation ->
    val snapshot = situation.snapshot
    val onPhone = namedDesign(card, leaf, snapshot, style, look)
    val onWatch = if (look.dark) onPhone else namedDesign(card, leaf, snapshot, style, watchLook)
    val frames =
      placesFor(card, places).map { place ->
        val watch = place is PreviewPlace.Watch
        val placeLook = if (watch) watchLook else look
        val document =
          widgetDocument(
            card,
            place,
            snapshot,
            clock,
            registry,
            placeLook,
            if (watch) onWatch else onPhone,
          )
        val drawn =
          document.bytes?.let {
            drawDocument(it, emptyMap(), place.widthDp, place.heightDp, placeLook, clock)
          }
        val findings =
          findingsOf(
            place,
            if (drawn?.failure == null) document
            else WidgetDocument(null, DrawnBy.Failed, refusal = drawn.failure),
            drawn,
            look.density,
            situation.longNames,
          )
        (findings.problems + findings.remarks).forEach {
          seen.getOrPut(it.kind) { mutableListOf() } += Triple(situation.name, place.name, it)
        }
        reports +=
          PlacedReport(
            situation.name,
            place.name,
            place.widthDp,
            place.heightDp,
            document.drawnBy.name.lowercase(),
            findings.problems.map { it.text },
            findings.remarks.map { it.text },
          )
        SheetFrame(
          place.name,
          place.widthDp,
          place.heightDp,
          drawn?.image,
          findings,
          onWatch = watch,
        )
      }
    SheetBand(situation.name, frames + inTheApp(card, snapshot, clock, registry, look))
  }
  return CardPlaces(
    drawSheets(title, bands),
    reports,
    seen.entries.sortedBy { it.key }.map { (kind, where) -> where.summed(kind, situations.size) },
  )
}

/** One kind of finding, wherever it was seen, on one line with an example. */
private fun List<Triple<String, String, Finding>>.summed(kind: FindingKind, all: Int): String {
  val places = map { it.second }.distinct().joinToString()
  val situations = map { it.first }.distinct()
  val whenSeen =
    if (all == 1 || situations.size == all) "" else ", when ${situations.joinToString()}"
  val example = first()
  return "${kind.says} ($places$whenSeen). ${example.second}: ${example.third.text}"
}

/** [card] on a phone's dashboard, to hold the widgets against. */
private suspend fun inTheApp(
  card: CardConfig,
  snapshot: HaSnapshot,
  clock: HaClock,
  registry: CardRegistry,
  look: PreviewLook,
): SheetFrame {
  val width = PHONE_WIDTH_DP - DASHBOARD_MARGINS_DP
  val prepared = preparePreviewCard(card, snapshot, clock, registry, look)
  val image =
    if (prepared.document == null) null
    else drawDocument(prepared.bytes, prepared.values, width, null, look, clock).image
  val height = image?.let { (it.height / look.density).roundToInt() } ?: 1
  return SheetFrame(
    "in the app",
    width,
    height.coerceAtMost(TALLEST_IN_THE_APP_DP),
    image,
    WidgetFindings(emptyList(), emptyList()),
  )
}

/** The entities of [cards] that [snapshot] has no state for. */
internal fun missingStates(cards: Collection<CardConfig>, snapshot: HaSnapshot): Set<String> =
  cards.flatMap(::cardEntityIds).filterTo(linkedSetOf()) { it !in snapshot.states }

/** A long list is on the dashboard's own pictures; here it would push the widgets off the sheet. */
private const val TALLEST_IN_THE_APP_DP = 600
