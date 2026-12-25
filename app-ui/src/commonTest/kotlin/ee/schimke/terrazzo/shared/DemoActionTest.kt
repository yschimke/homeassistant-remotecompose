package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import kotlin.test.*
import kotlinx.serialization.json.*

val DemoActionTest by testSuite {
  test("template toggle resolves only card local controllable slots") {
    assertEquals(
      "light.demo_lamp",
      demoToggleEntity(card, """{"type":"Toggle","entityId":"light.s1"}"""),
    )
    assertEquals(
      "switch.demo_coffee",
      demoToggleEntity(
        card,
        """{"type":"ee.schimke.ha.rc.components.HaAction.Toggle","entityId":"switch.s2"}""",
      ),
    )
    for (entity in
      listOf("sensor.s0", "light.s0", "light.s99", "light.private", "light.demo_lamp")) {
      assertNull(demoToggleEntity(card, """{"type":"Toggle","entityId":"$entity"}"""))
    }
  }

  testSuite("administrative and malformed template actions are ignored") {
    for (payload in
      listOf(
        null,
        "null",
        "[]",
        "{broken",
        "{}",
        """{"type":"CallService","domain":"homeassistant","service":"restart","entityId":"light.s1"}""",
        """{"type":[],"entityId":{}}""",
      )) {
      test("'$payload'") {
        assertNull(demoToggleEntity(card, payload))
      }
    }
  }
}

private val card =
  CardConfig(
    "entities",
    raw =
      Json.parseToJsonElement(
          """{"entities":["sensor.demo_temperature","light.demo_lamp","switch.demo_coffee"]}""",
        )
        .jsonObject,
  )
