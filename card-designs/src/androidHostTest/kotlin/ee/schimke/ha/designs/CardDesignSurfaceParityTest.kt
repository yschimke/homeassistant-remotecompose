package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.LauncherDesigns
import ee.schimke.ha.rc.LauncherLook
import ee.schimke.ha.rc.components.HaUberTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

/**
 * The other surfaces are rewrites of the card's design, not sources of their own
 * (server-owned-card-designs.md, "One source, every surface"): a launcher widget captured from the
 * card's `.uid` through the launcher harness is the launcher template its converter gives, byte for
 * byte, for every cell size the launcher grid offers and every widget theme and look.
 *
 * Each shard's test task takes a share of every type's keys, as [CardDesignKeyParityTest] does.
 */
val CardDesignSurfaceParityTest by
  testSuite(testConfig = CardDesignPart.parity) {
    robolectricTestSuite<CardDesignSurfaceParityTestContent>(
      "API 35",
      testConfig = LibraryRobolectric,
    )
  }

internal class CardDesignSurfaceParityTestContent :
  RobolectricTestSuiteContent({
    val sources by lazy { CardDesignLibrary.librarySources() }

    for (cardType in CheckedInCardDesigns.cardTypes) {
      test("$cardType: the design is the launcher template for every cell and theme") {
        val context = RuntimeEnvironment.getApplication()
        val densityDpi = context.resources.configuration.densityDpi
        val design = requireNotNull(CheckedInCardDesigns.designFor(cardType)) { "no $cardType.uid" }
        val keys = launcherKeys(sources, cardType)
        assertTrue(keys.isNotEmpty(), "the library's $cardType cards have launcher keys")
        val mine = CardDesignPart.mine(keys)
        println("$cardType: ${mine.size} of ${keys.size} launcher keys")
        val differing =
          mine
            .filterNot { key ->
              val converter = LauncherDesigns.capture(context, key, densityDpi)
              val fromDesign =
                LauncherDesigns.captureWith(context, key, densityDpi) { card, snapshot, modifier ->
                  design.RenderCard(card, snapshot, modifier)
                }
              converter.bytes.contentEquals(fromDesign.bytes) &&
                converter.actions == fromDesign.actions
            }
            .map { "${it.variant} ${it.shape} ${it.theme}" }
        assertEquals(emptyList(), differing)
      }
    }
  })

/**
 * Launcher keys for the [cardType] cards of [sources]: every launcher grid cell size in the classic
 * look, and one common size in every other card style's look, each for both widget themes and
 * modes.
 */
private fun launcherKeys(
  sources: List<CardDesignLibrary.Example>,
  cardType: String,
): List<DesignKey> {
  val cards = sources.filter {
    CardDesignTemplates.designCard(it.card, it.snapshot).type == cardType
  }
  val classicCells = (1..4).flatMap { columns -> (1..3).map { rows -> cell(columns, rows) } }
  val looks = HaUberTheme.all.map { LauncherLook(cardStyle = it) }
  return buildList {
    for (source in cards) for (dark in listOf(false, true)) {
      for (systemTheme in listOf(false, true)) {
        for ((w, h) in classicCells) {
          LauncherDesigns.keyFor(source.card, source.snapshot, w, h, dark, systemTheme)?.let(::add)
        }
        val (w, h) = cell(2, 1)
        for (look in looks) {
          LauncherDesigns.keyFor(
              source.card,
              source.snapshot,
              w,
              h,
              dark,
              systemTheme,
              look = look,
            )
            ?.let(::add)
        }
      }
    }
  }
    .distinct()
}

/** A launcher grid cell of [columns] × [rows], in dp: `(73n − 16) × (118m − 16)`. */
private fun cell(columns: Int, rows: Int) = (73 * columns - 16) to (118 * rows - 16)
