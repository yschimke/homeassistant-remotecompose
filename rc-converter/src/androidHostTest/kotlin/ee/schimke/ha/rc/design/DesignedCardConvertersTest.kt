package ee.schimke.ha.rc.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.CardDesignFiles
import ee.schimke.ha.rc.cards.defaultRegistry
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Holds the checked-in card designs and the converters of migrated card types to each other
 * (server-owned-card-designs.md, "Migrating a card type"): a card type has a
 * `card-designs/ui-builder/designs/<cardType>.uid` exactly when its converter is a
 * [DesignedCardConverter], whose final `Render` draws it. A migrated type can't keep or regain a
 * layout of its own in its converter, and a design can't be checked in for a type that doesn't draw
 * it.
 */
val DesignedCardConvertersTest by testSuite {
  testFixture {
    object {
      val registry = defaultRegistry()
    }
  } asContextForEach
    {
      test("every checked in design is drawn by its types converter") {
        assertTrue(checkedIn.isNotEmpty(), "card designs are checked in")
        val notDesigned = checkedIn.filter { registry.get(it) !is DesignedCardConverter }
        assertEquals(
          emptyList(),
          notDesigned.sorted(),
          "these types' converters don't draw their .uid",
        )
      }

      test("every designed converter has its design packaged") {
        val designed = registry.supported().filter { registry.get(it) is DesignedCardConverter }
        assertEquals(checkedIn.sorted(), designed.sorted())
        for (cardType in designed) {
          val design = assertNotNull(CardDesigns.design(cardType), "$cardType.uid isn't packaged")
          assertEquals(emptyList(), design.validate(), cardType)
        }
      }
    }
}

/** The card types with a checked-in design, relative to this module (the test's directory). */
private val checkedIn: Set<String> by lazy {
  File("../card-designs/ui-builder/designs")
    .listFiles { file -> file.extension == CardDesignFiles.EXTENSION }
    .orEmpty()
    .map { CardDesignFiles.cardType(it.nameWithoutExtension) }
    .toSet()
}
