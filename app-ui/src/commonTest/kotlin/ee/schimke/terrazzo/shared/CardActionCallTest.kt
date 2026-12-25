package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.*
import kotlinx.serialization.json.*

val CardActionCallTest by testSuite {
  testSuite("toggle sends home assistant toggle like android") {
    for (type in listOf("Toggle", "ee.schimke.ha.rc.components.HaAction.Toggle")) {
      for (entity in listOf("light.kitchen", "switch.coffee", "input_boolean.guest", "fan.attic")) {
        test("$type $entity") {
          assertEquals(
            CardActionCall("homeassistant", "toggle", entity),
            cardActionCall("""{"type":"$type","entityId":"$entity"}"""),
          )
        }
      }
    }
  }

  test("call service keeps declared domain service and data") {
    assertEquals(
      CardActionCall(
        "light",
        "turn_on",
        "light.kitchen",
        buildJsonObject { put("brightness", 128) },
      ),
      cardActionCall(
        """{"type":"CallService","domain":"light","service":"turn_on","entityId":"light.kitchen","serviceData":{"brightness":128}}""",
      ),
    )
  }

  test("none is no call and unknown actions fail") {
    assertNull(cardActionCall("""{"type":"None"}"""))
    assertFailsWith<IllegalStateException> { cardActionCall("""{"type":"Navigate","path":"/x"}""") }
    assertFailsWith<IllegalArgumentException> { cardActionCall("""{"type":"Toggle"}""") }
  }
}
