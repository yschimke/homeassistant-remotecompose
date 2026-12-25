package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

val HaPushNotificationTest by testSuite {
  test("parses the companion app keys") {
    val n =
      parse(
        """{"message":"Door open","title":"Front","hass_confirm_id":"c1",
          "data":{"tag":"door","group":"security","clickAction":"/lovelace/security",
          "entity_id":"binary_sensor.front_door",
          "actions":[{"action":"CLOSE","title":"Close it"},{"action":"URI","title":"Camera","uri":"/cam"}]}}""",
      )!!
    assertEquals("Door open", n.message)
    assertEquals("Front", n.title)
    assertEquals("door", n.tag)
    assertEquals("security", n.group)
    assertEquals("/lovelace/security", n.url)
    assertEquals("binary_sensor.front_door", n.entityId)
    assertEquals("c1", n.confirmId)
    assertEquals(
      listOf(
        HaPushNotification.Action("CLOSE", "Close it"),
        HaPushNotification.Action("URI", "Camera", "/cam"),
      ),
      n.actions,
    )
  }

  test("a message is required") {
    assertNull(parse("""{"title":"No body"}"""))
  }

  test("the tag is the dedupe key so a resend replaces the first") {
    val a = parse("""{"message":"one","data":{"tag":"t"}}""")!!
    val b = parse("""{"message":"two","data":{"tag":"t"}}""")!!
    assertEquals(a.dedupeKey, b.dedupeKey)
  }

  test("untagged messages dedupe on their content") {
    val a = parse("""{"message":"same","title":"x","hass_confirm_id":"1"}""")!!
    val b = parse("""{"message":"same","title":"x","hass_confirm_id":"2"}""")!!
    val c = parse("""{"message":"other","title":"x"}""")!!
    assertEquals(a.dedupeKey, b.dedupeKey)
    assertNotEquals(a.dedupeKey, c.dedupeKey)
  }

  test("clear notification is recognised") {
    assertTrue(parse("""{"message":"clear_notification","data":{"tag":"t"}}""")!!.isClear)
  }
}

private fun parse(json: String) = HaPushNotification.parse(Json.parseToJsonElement(json).jsonObject)
