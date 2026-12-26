package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every curated library fixture must key to a design: a fixture with no shape publishes nothing.
 */
val LibraryFixturesTest by
  testSuite(testConfig = CardDesignPart.checks) {
    robolectricTestSuite<LibraryFixturesTestContent>("API 35", testConfig = LibraryRobolectric)
  }

internal class LibraryFixturesTestContent :
  RobolectricTestSuiteContent({
    test("every fixture yields a design") {
      val missing =
        LibraryFixtures.all
          .filter {
            CardDesignTemplates.keyFor(
              it.card,
              it.snapshot,
              ThemeStyle.entries.first(),
              dark = false,
            ) == null
          }
          .map { it.name }
      assertTrue(missing.isEmpty(), "fixtures yielding no design: $missing")
      println(
        "LibraryFixtures: ${LibraryFixtures.all.size} fixtures, card types " +
          LibraryFixtures.all.map { it.card.type }.distinct(),
      )
    }

    test("fixture names are unique") {
      val names = LibraryFixtures.all.map { it.name }
      assertEquals(names.toSet().size, names.size, "duplicate fixture names: $names")
    }
  })
