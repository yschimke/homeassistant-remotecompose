package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val PlayUpdatePolicyTest by testSuite {
  test("testers are prompted as soon as an update appears") {
    assertTrue(shouldStartPlayUpdate(available = true, inProgress = false, tester = true, null))
    assertTrue(shouldStartPlayUpdate(available = true, inProgress = false, tester = true, 0))
  }

  test("everyone else waits until the update is a week old") {
    assertFalse(shouldStartPlayUpdate(available = true, inProgress = false, tester = false, null))
    assertFalse(shouldStartPlayUpdate(available = true, inProgress = false, tester = false, 6))
    assertTrue(shouldStartPlayUpdate(available = true, inProgress = false, tester = false, 7))
    assertTrue(shouldStartPlayUpdate(available = true, inProgress = false, tester = false, 30))
  }

  test("no update means no prompt") {
    assertFalse(shouldStartPlayUpdate(available = false, inProgress = false, tester = true, 30))
  }

  test("an update already in progress always resumes") {
    assertTrue(shouldStartPlayUpdate(available = false, inProgress = true, tester = false, null))
  }
}
