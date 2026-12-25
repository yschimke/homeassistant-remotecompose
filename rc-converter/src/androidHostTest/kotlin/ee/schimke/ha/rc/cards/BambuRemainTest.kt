package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * How full an AMS tray's spool reads. The demo's P2S has two trays at `remain: -1` (spools the AMS
 * can't estimate), which drew "-1 %".
 */
val BambuRemainTest by testSuite {
  test("a known remain is its percentage") {
    assertEquals(100, remain("remain" to 100))
    assertEquals(0, remain("remain" to 0))
    assertEquals(35, remain("remain" to 35))
  }

  test("minus one means the ams cannot tell") {
    assertNull(remain("remain" to -1))
    assertNull(remain("remain" to -1, "remain_enabled" to true))
  }

  test("an out of range or disabled remain is unknown") {
    assertNull(remain("remain" to 101))
    assertNull(remain("remain" to 80, "remain_enabled" to false))
    assertNull(remain())
  }
}

private fun remain(vararg attrs: Pair<String, Any>) =
  bambuRemainPercent(
    attrs.associate { (k, v) ->
      k to if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v as Number)
    },
  )
