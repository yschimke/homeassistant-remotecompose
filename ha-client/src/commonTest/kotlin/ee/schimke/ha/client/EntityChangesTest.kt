package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

private fun event(text: String) = Json.parseToJsonElement(text).jsonObject

private val first =
  HaSnapshot()
    .withEntityChanges(
      event(
        """{"a":{"light.a":{"s":"on","a":{"brightness":10,"effect":"x"},"c":"1","lc":100.5},
          "light.b":{"s":"off","a":{},"c":"2","lc":50,"lu":60}}}""",
      ),
    )

val EntityChangesTest by testSuite {
  test("added entities arrive whole") {
    assertEquals("on", first.states.getValue("light.a").state)
    val changed = Instant.fromEpochMilliseconds(100_500)
    assertEquals(changed, first.states.getValue("light.a").lastChanged)
    assertEquals(changed, first.states.getValue("light.a").lastUpdated)
    assertEquals(
      Instant.fromEpochSeconds(60),
      first.states.getValue("light.b").lastUpdated,
    )
  }

  test("a change keeps what it doesn't name") {
    val next =
      first.withEntityChanges(
        event(
          """{"c":{"light.a":{"+":{"a":{"brightness":20},"lu":200},"-":{"a":["effect"]}}}}""",
        ),
      )
    val light = next.states.getValue("light.a")
    assertEquals("on", light.state)
    assertEquals(event("""{"brightness":20}"""), light.attributes)
    assertEquals(Instant.fromEpochMilliseconds(100_500), light.lastChanged)
    assertEquals(Instant.fromEpochSeconds(200), light.lastUpdated)
  }

  test("a removed entity goes") {
    assertEquals(
      setOf("light.b"),
      first.withEntityChanges(event("""{"r":["light.a"]}""")).states.keys,
    )
  }

  test("a change to an entity that was never added is nothing") {
    assertSame(first, first.withEntityChanges(event("""{"c":{"light.z":{"+":{"s":"on"}}}}""")))
  }
}
