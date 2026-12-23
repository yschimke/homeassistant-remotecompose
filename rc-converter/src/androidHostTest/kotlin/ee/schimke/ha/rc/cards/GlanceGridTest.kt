package ee.schimke.ha.rc.cards

import ee.schimke.ha.rc.components.HaGlanceCellForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** How many entities a glance shows in a launcher widget, and what it gives up for them. */
class GlanceGridTest {
  private fun grid(width: Int, height: Int, count: Int, titled: Boolean = true) =
    GlanceCardConverter.gridFor(width, height, titled, count)

  @Test
  fun aTitleGoesBeforeAnEntityDoes() {
    val square = grid(178, 202, count = 4)
    assertEquals(2 to 2, square.perRow to square.rows)
    assertFalse(square.showTitle)
    assertTrue(grid(178, 202, count = 2).showTitle)
  }

  @Test
  fun aWideWidgetShowsFourToARow() {
    val wide = grid(356, 202, count = 4)
    assertEquals(4 to 1, wide.perRow to wide.rows)
    assertTrue(wide.showTitle)
    assertEquals(HaGlanceCellForm.WidgetLarge, wide.form)
    assertEquals(HaGlanceCellForm.Widget, grid(356, 101, count = 4).form)
  }

  @Test
  fun fiveEntitiesAreThreeAndTwo() {
    val five = grid(356, 202, count = 5)
    assertEquals(3 to 2, five.perRow to five.rows)
  }

  @Test
  fun theSmallestWidgetStillShowsOne() {
    val tiny = grid(57, 57, count = 6)
    assertEquals(1 to 1, tiny.perRow to tiny.rows)
  }
}
