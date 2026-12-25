package ee.schimke.terrazzo.wear.widget

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val WearWidgetCardStyleTest by testSuite {
  test("explicit phone style wins over the watch style") {
    assertEquals("lcd", wearWidgetCardStyle("lcd", "braun").id)
    assertEquals("classic", wearWidgetCardStyle("classic", "console").id)
  }

  test("absent cleared and unknown overrides follow the watch style") {
    for (override in listOf(null, "", "future-style")) {
      assertEquals("braun", wearWidgetCardStyle(override, "braun").id)
    }
    assertEquals("classic", wearWidgetCardStyle("future-style", "future-watch-style").id)
  }
}
