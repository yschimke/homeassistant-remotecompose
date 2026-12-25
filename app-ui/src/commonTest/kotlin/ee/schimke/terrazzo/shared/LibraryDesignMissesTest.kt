package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlinx.serialization.json.*

val LibraryDesignMissesTest by testSuite {
  test("describes what the server was asked and answered") {
    val inexact = buildJsonObject {
      put("exact", false)
      put("key", buildJsonObject { put("shape", "device_class=temperature;domain=sensor") })
    }
    assertEquals(
      """{"type":"tile","entity":"sensor.s0"} lcd/dark → inexact (shape device_class=temperature;domain=sensor)""",
      LibraryDesignMisses.describe(key, inexact),
    )
    assertEquals(
      """{"type":"tile","entity":"sensor.s0"} lcd/dark → inexact""",
      LibraryDesignMisses.describe(key, buildJsonObject { put("exact", false) }),
    )
    assertEquals(
      """{"type":"tile","entity":"sensor.s0"} classic/light → none""",
      LibraryDesignMisses.describe(key.copy(style = "classic", dark = false), null),
    )
  }

  test("counts each distinct miss") {
    val other = key.copy(style = "braun")
    LibraryDesignMisses.record(other, null)
    LibraryDesignMisses.record(other, null)
    assertEquals(2, LibraryDesignMisses.snapshot()[LibraryDesignMisses.describe(other, null)])
  }
}

private val card = buildJsonObject {
  put("type", "tile")
  put("entity", "sensor.s0")
}

private val key = LibraryDesignKey(card, "lcd", dark = true, requireExact = true)
