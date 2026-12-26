package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.rc.androidXExperimentalWrap
import kotlin.test.assertEquals

/** A capture without Android writes what the app's own capture profile allows: no more, no less. */
val LibraryCaptureProfileTest by
  testSuite(testConfig = CardDesignPart.checks) {
    test("operations are the app profiles") {
      assertEquals(
        androidXExperimentalWrap.supportedOperations.sorted(),
        LibraryCaptureProfile.OPERATIONS.sorted(),
      )
    }
  }
