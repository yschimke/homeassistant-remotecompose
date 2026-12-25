package ee.schimke.ha.rc.components

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

val HaGridLayoutTest by testSuite {
  test("columns is the most per row") {
    // Plenty of room: capped at columns.
    assertEquals(3, HaGridLayout.perRow(widthDp = 900f, minCellDp = 100, columns = 3))
    assertEquals(5, HaGridLayout.perRow(widthDp = 900f, minCellDp = 100, columns = 5))
  }

  test("per row counts cells and gaps that fit") {
    // 2 × 140 + 8 = 288 fits in 300; 3 × 140 + 16 = 436 doesn't.
    assertEquals(2, HaGridLayout.perRow(widthDp = 300f, minCellDp = 140, columns = 4))
    // Exactly the width of n cells and their gaps still fits n.
    assertEquals(2, HaGridLayout.perRow(widthDp = 288f, minCellDp = 140, columns = 4))
    assertEquals(1, HaGridLayout.perRow(widthDp = 287f, minCellDp = 140, columns = 4))
    // 4 buttons of 80 dp need 344 dp.
    assertEquals(4, HaGridLayout.perRow(widthDp = 344f, minCellDp = 80, columns = 4))
    assertEquals(3, HaGridLayout.perRow(widthDp = 343f, minCellDp = 80, columns = 4))
  }

  test("too narrow for one cell is still one per row") {
    assertEquals(1, HaGridLayout.perRow(widthDp = 60f, minCellDp = 140, columns = 3))
    assertEquals(1, HaGridLayout.perRow(widthDp = 0f, minCellDp = 140, columns = 3))
  }

  test("degenerate inputs stay positive") {
    assertEquals(1, HaGridLayout.perRow(widthDp = 500f, minCellDp = 100, columns = 0))
    assertEquals(3, HaGridLayout.perRow(widthDp = 10f, minCellDp = 0, columns = 3))
  }

  test("width for is the inverse of per row") {
    assertEquals(140, HaGridLayout.widthFor(1, 140))
    assertEquals(288, HaGridLayout.widthFor(2, 140))
    assertEquals(344, HaGridLayout.widthFor(4, 80))
  }

  test("plan of two square pictures switches between two and one") {
    val plan = HaGridLayout.plan(cellCount = 2, columns = 2, minCellDp = 140)
    assertEquals(HaGridLayout.Plan(widePerRow = 2, narrowPerRow = 1, thresholdDp = 288), plan)
  }

  test("plan caps wide tier at the card count") {
    // Two cards in a three-column grid share the row rather than leave a third empty.
    val plan = HaGridLayout.plan(cellCount = 2, columns = 3, minCellDp = 100)
    assertEquals(2, plan.widePerRow)
  }

  test("plan narrow tier fits a phone") {
    // Tiles: three need 436 dp; a 320 dp phone takes two.
    assertEquals(
      HaGridLayout.Plan(widePerRow = 3, narrowPerRow = 2, thresholdDp = 436),
      HaGridLayout.plan(cellCount = 6, columns = 3, minCellDp = 140),
    )
    // Buttons: four need 344 dp; below that, three.
    assertEquals(
      HaGridLayout.Plan(widePerRow = 4, narrowPerRow = 3, thresholdDp = 344),
      HaGridLayout.plan(cellCount = 8, columns = 4, minCellDp = 80),
    )
    // Five tiles: the narrow tier is what fits the phone, not columns - 1.
    assertEquals(2, HaGridLayout.plan(cellCount = 10, columns = 5, minCellDp = 140).narrowPerRow)
  }

  test("a widget plan keeps shrinking below a phone") {
    // Four 80 dp buttons in a widget: two need 168 dp, so the narrow tier is one per row, and a
    // 160 dp slot gets 160 dp cells rather than three 48 dp ones.
    assertEquals(
      HaGridLayout.Plan(widePerRow = 4, narrowPerRow = 1, thresholdDp = 344),
      HaGridLayout.plan(
        cellCount = 4,
        columns = 4,
        minCellDp = 80,
        narrowReferenceDp = HaGridLayout.FIXED_NARROW_REFERENCE_DP,
      ),
    )
    // Tiles: not even two fit at the floor.
    assertEquals(
      1,
      HaGridLayout.plan(
          cellCount = 6,
          columns = 3,
          minCellDp = 140,
          narrowReferenceDp = HaGridLayout.FIXED_NARROW_REFERENCE_DP,
        )
        .narrowPerRow,
    )
  }

  test("a capture of known width lays out what fits that width") {
    // The review's example: four-column buttons at 160 dp are one per row, at 200 dp two.
    assertEquals(
      1,
      HaGridLayout.perRowAt(widthDp = 160f, cellCount = 4, columns = 4, minCellDp = 80),
    )
    assertEquals(
      2,
      HaGridLayout.perRowAt(widthDp = 200f, cellCount = 4, columns = 4, minCellDp = 80),
    )
    assertEquals(
      4,
      HaGridLayout.perRowAt(widthDp = 344f, cellCount = 4, columns = 4, minCellDp = 80),
    )
    // Tiles at 200 dp: one.
    assertEquals(
      1,
      HaGridLayout.perRowAt(widthDp = 200f, cellCount = 6, columns = 3, minCellDp = 140),
    )
    // Never more per row than there are cards.
    assertEquals(
      2,
      HaGridLayout.perRowAt(widthDp = 900f, cellCount = 2, columns = 4, minCellDp = 80),
    )
  }

  test("no tier cell is narrower than its minimum from the floor up") {
    val floors = listOf(HaGridLayout.NARROW_REFERENCE_DP, HaGridLayout.FIXED_NARROW_REFERENCE_DP)
    for (floor in floors) for (minCell in listOf(60, 80, 100, 120, 140, 160, 240)) {
      for (columns in 1..6) {
        val plan = HaGridLayout.plan(cellCount = 12, columns, minCell, narrowReferenceDp = floor)
        // From the floor (or one cell's minimum, if wider) up, whichever tier plays fits.
        for (width in maxOf(floor, minCell)..1200) {
          val threshold = plan.thresholdDp
          val perRow =
            if (threshold == null || width >= threshold) plan.widePerRow else plan.narrowPerRow
          val cell = (width - HaGridLayout.GAP_DP * (perRow - 1)) / perRow.toFloat()
          assertTrue(
            cell >= minCell,
            "floor $floor, min $minCell, columns $columns: $perRow per row at $width dp " +
              "gives $cell dp cells",
          )
        }
      }
    }
  }

  test("single column plan has no gate") {
    assertNull(HaGridLayout.plan(cellCount = 4, columns = 1, minCellDp = 140).thresholdDp)
    assertNull(HaGridLayout.plan(cellCount = 1, columns = 3, minCellDp = 140).thresholdDp)
    assertNull(HaGridLayout.plan(cellCount = 0, columns = 3, minCellDp = 140).thresholdDp)
  }

  test("aspect ratios in every form ha accepts") {
    assertEquals(1f, parseHaAspectRatio("1:1"))
    assertEquals(16f / 9f, parseHaAspectRatio("16:9"))
    assertEquals(4f / 3f, parseHaAspectRatio("4x3"))
    assertEquals(4f / 3f, parseHaAspectRatio("4X3"))
    assertEquals(16f / 9f, parseHaAspectRatio(" 16 : 9 "))
    assertEquals(1.78f, parseHaAspectRatio("1.78"))
    // A percentage is the height as a share of the width.
    assertEquals(2f, parseHaAspectRatio("50%"))
    assertEquals(1f, parseHaAspectRatio("100%"))
  }

  test("malformed aspect ratios are null") {
    assertNull(parseHaAspectRatio(null))
    assertNull(parseHaAspectRatio(""))
    assertNull(parseHaAspectRatio("wide"))
    assertNull(parseHaAspectRatio("16:0"))
    assertNull(parseHaAspectRatio("0:9"))
    assertNull(parseHaAspectRatio("-1"))
    assertNull(parseHaAspectRatio("0%"))
    assertNull(parseHaAspectRatio("1:2:3"))
  }

  test("launcher fit keeps the width count when the rows fit") {
    // A 2 × 2 launcher widget (130 × 220): two 48 dp rows of two hold all four cards.
    assertEquals(
      HaGridLayout.Fit(perRow = 2, shown = 4),
      HaGridLayout.fit(widthDp = 130, heightDp = 220, cellCount = 4, perRow = 2),
    )
  }

  test("launcher fit puts more to a row when the height is short") {
    // One row tall (276 × 102): four cards go in one row rather than stacking off the bottom.
    assertEquals(
      HaGridLayout.Fit(perRow = 4, shown = 4),
      HaGridLayout.fit(widthDp = 276, heightDp = 102, cellCount = 4, perRow = 1),
    )
  }

  test("launcher fit shows only the cards that fit") {
    // A 1 × 1 widget (57 × 102) holds one 48 dp cell.
    assertEquals(
      HaGridLayout.Fit(perRow = 1, shown = 1),
      HaGridLayout.fit(widthDp = 57, heightDp = 102, cellCount = 4, perRow = 1),
    )
    // Two rows of two in a 2 × 1 widget's 130 dp don't fit its 102 dp height: one row of two.
    assertEquals(
      HaGridLayout.Fit(perRow = 2, shown = 2),
      HaGridLayout.fit(widthDp = 130, heightDp = 102, cellCount = 4, perRow = 1),
    )
  }

  test("launcher fit prefers full rows") {
    // Square cells in a 4 × 2 widget (276 × 220): three to a row would fit (3 + 1), four to a row
    // fits as well and leaves no hole.
    assertEquals(
      HaGridLayout.Fit(perRow = 4, shown = 4),
      HaGridLayout.fit(widthDp = 276, heightDp = 220, cellCount = 4, perRow = 2, square = true),
    )
  }
}
