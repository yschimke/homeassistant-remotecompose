package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** The integration's `terrazzo/phone/subscribe` events as the calls a phone answers. */
val PhoneCallTest by testSuite {
  test("a function call carries its app, function and arguments") {
    assertEquals(
      PhoneCall.Function(
        "c1",
        "com.android.settings",
        "getBatteryDeviceState",
        JsonObject(mapOf("verbose" to JsonPrimitive(true))),
      ),
      PhoneCall.parse(
        event(
          """
          |{"type":"call","call_id":"c1","kind":"function","package":"com.android.settings",
          |"function":"getBatteryDeviceState","arguments":{"verbose":true}}
          """
            .trimMargin(),
        ),
      ),
    )
  }

  test("a function call without arguments has none") {
    val call =
      PhoneCall.parse(
        event(
          """{"type":"call","call_id":"c1","kind":"function","package":"a.b","function":"f"}""",
        ),
      )
    assertEquals(PhoneCall.Function("c1", "a.b", "f", JsonObject(emptyMap())), call)
  }

  test("a search carries its query") {
    assertEquals(
      PhoneCall.Search("c2", "keynote"),
      PhoneCall.parse(
        event("""{"type":"call","call_id":"c2","kind":"search","query":"keynote"}"""),
      ),
    )
  }

  for ((what, json) in
    mapOf(
      "another event" to """{"type":"hello","call_id":"c1","kind":"search","query":"x"}""",
      "a kind this client doesn't know" to """{"type":"call","call_id":"c1","kind":"dial"}""",
      "a call with no id" to """{"type":"call","kind":"search","query":"x"}""",
      "a function with no name" to
        """{"type":"call","call_id":"c1","kind":"function","package":"a.b"}""",
      "a call id that isn't text" to """{"type":"call","call_id":{},"kind":"search","query":"x"}""",
    )) {
    test("$what is left alone") { assertNull(PhoneCall.parse(event(json))) }
  }
}

private fun event(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject
