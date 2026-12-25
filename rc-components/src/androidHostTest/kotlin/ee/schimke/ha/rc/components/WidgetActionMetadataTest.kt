package ee.schimke.ha.rc.components

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val WidgetActionMetadataTest by testSuite {
  test("raw action payload remains compatible") {
    val raw = """{"type":"toggle"}"""

    assertEquals(WidgetActionMetadata(actionPayload = raw), decodeWidgetActionMetadata(raw))
  }

  test("enriched metadata separates current document context") {
    val raw =
      """{"type":"toggle"}""" +
        "\n--RC-METADATA-V1--\nlight.kitchen" +
        "\n--RC-VALUE--\nOn" +
        "\n--RC-TIME--\n21:44:02"

    assertEquals(
      WidgetActionMetadata(
        actionPayload = """{"type":"toggle"}""",
        entityId = "light.kitchen",
        currentValue = "On",
        documentTime = "21:44:02",
      ),
      decodeWidgetActionMetadata(raw),
    )
  }

  test("null metadata stays null") { assertNull(decodeWidgetActionMetadata(null)) }
}
