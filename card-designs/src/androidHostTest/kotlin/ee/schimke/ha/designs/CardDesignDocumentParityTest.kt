package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.cards.CardDesignDocument
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.rc.CardDesignTemplates
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

/**
 * A card type migrates to a UI Builder card design only once its design draws what its converter
 * draws (server-owned-card-designs.md, "Migrating a card type"): for every library key of the type,
 * the design captured through the same harness gives the same bytes as the converter's template.
 *
 * There are some 17,000 keys, two captures each, so each shard's test task takes a share of every
 * type's ([CardDesignPart]).
 */
val CardDesignKeyParityTest by
  testSuite(testConfig = CardDesignPart.parity) {
    robolectricTestSuite<CardDesignKeyParityTestContent>("API 35", testConfig = LibraryRobolectric)
  }

internal class CardDesignKeyParityTestContent :
  RobolectricTestSuiteContent({
    val libraryKeys: Map<String, List<DesignKey>> by lazy {
      CardDesignLibrary.librarySources()
        .flatMap { CardDesignLibrary.keysOf(it.card, it.snapshot) }
        .distinct()
        .groupBy { it.cardType }
    }

    for (cardType in CheckedInCardDesigns.cardTypes) {
      test("$cardType: the design draws every key as the converter does") {
        val context = RuntimeEnvironment.getApplication()
        val design = requireNotNull(CheckedInCardDesigns.designFor(cardType)) { "no $cardType.uid" }
        val keys = libraryKeys[cardType].orEmpty()
        assertTrue(keys.isNotEmpty(), "the library has $cardType keys")
        val mine = CardDesignPart.mine(keys)
        println("$cardType: ${mine.size} of ${keys.size} library keys")
        val differing =
          mine
            .filterNot { key ->
              val converter = CardDesignTemplates.capture(context, key)
              val fromDesign = CheckedInCardDesigns.captureDesign(context, key, design)
              converter.bytes.contentEquals(fromDesign.bytes)
            }
            .map { "${it.shape} ${it.theme}" }
        assertEquals(emptyList(), differing)
      }
    }
  })

/** Every checked-in design parses and validates. */
val CardDesignDocumentParityTest by
  testSuite(testConfig = CardDesignPart.checks) {
    robolectricTestSuite<CardDesignDocumentParityTestContent>(
      "API 35",
      testConfig = LibraryRobolectric,
    )
  }

internal class CardDesignDocumentParityTestContent :
  RobolectricTestSuiteContent({
    val designs =
      CheckedInCardDesigns.DIRECTORY.listFiles { file -> file.extension == "uid" }!!.sorted()
    for (file in designs) {
      test("${file.name} can be drawn here") {
        assertEquals(emptyList(), CardDesignDocument.parse(file.readText()).validate())
      }
    }
  })
