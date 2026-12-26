package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.terrazzo.shared.RcSafeMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

/**
 * Safe mode (the run after a crash) only plays a document once it passes [RcSafeMode.check], so a
 * check that rejected a healthy document would disable a working card. Every card type the library
 * captures, in each of its variants and shapes, must pass it.
 */
val SafeModeCheckTest by
  testSuite(testConfig = CardDesignPart.checks) {
    robolectricTestSuite<SafeModeCheckTestContent>("API 35", testConfig = LibraryRobolectric)
  }

internal class SafeModeCheckTestContent :
  RobolectricTestSuiteContent({
    test("every library document passes the safe mode check") {
      val keys =
        CardDesignLibrary.librarySources()
          .flatMap { CardDesignLibrary.keysOf(it.card, it.snapshot) }
          .distinct()
          .distinctBy { Triple(it.cardType, it.variant, it.shape) }
      assertTrue(keys.size > 10, "the library has card keys to check")
      val failures = keys.mapNotNull { key ->
        RcSafeMode.check(CardDesignTemplates.capture(context, key).bytes)?.let {
          "${key.cardType} ${key.variant} ${key.theme}: $it"
        }
      }
      println("safe-mode check: ${keys.size} documents")
      assertEquals(emptyList(), failures)
    }
  })

private val context
  get() = RuntimeEnvironment.getApplication()
