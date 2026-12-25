package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

/** A grid in a Wear slot: one row up to three cells, then two rows, never four to a row. */
val WearGridPerRowTest by testSuite {
  test("a wear grid keeps at most three cells to a row") {
    assertEquals(
      listOf(1, 1, 2, 3, 2, 3, 3, 3, 3),
      (0..8).map { wearGridPerRow(it) },
    )
    assertEquals(6, WEAR_GRID_MAX_CELLS)
  }
}
