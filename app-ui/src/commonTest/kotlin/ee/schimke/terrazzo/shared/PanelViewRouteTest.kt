package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.View
import kotlin.test.assertEquals
import kotlin.test.assertNull

val PanelViewRouteTest by testSuite {
  test("resolve view index matches named path and numeric index") {
    assertNull(resolveViewIndex(views, null))
    assertNull(resolveViewIndex(emptyList(), ""))
    assertEquals(0, resolveViewIndex(views, ""))
    assertEquals(1, resolveViewIndex(views, "kitchen"))
    assertEquals(1, resolveViewIndex(views, "KITCHEN"))
    assertEquals(2, resolveViewIndex(views, "climate-room"))
    assertEquals(0, resolveViewIndex(views, "0"))
    assertEquals(2, resolveViewIndex(views, "2"))
    assertNull(resolveViewIndex(views, "3"))
    assertNull(resolveViewIndex(views, "-1"))
    assertNull(resolveViewIndex(views, "unknown"))
  }

  test("view route segment uses explicit path else non zero index") {
    assertEquals("", viewRouteSegment(views, 0))
    assertEquals("kitchen", viewRouteSegment(views, 1))
    assertEquals("climate-room", viewRouteSegment(views, 2))
    assertEquals("1", viewRouteSegment(listOf(View(title = "A"), View(title = "B")), 1))
    assertEquals("", viewRouteSegment(views, 99))
  }
}

private val views =
  listOf(
    View(title = "Home"),
    View(title = "Kitchen", path = "kitchen"),
    View(title = "Climate", path = "climate-room"),
  )
