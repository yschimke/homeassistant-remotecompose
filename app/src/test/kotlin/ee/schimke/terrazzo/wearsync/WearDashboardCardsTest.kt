package ee.schimke.terrazzo.wearsync

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.Dashboard
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

/** Which of a dashboard's cards the phone sends its watch. */
val WearDashboardCardsTest by testSuite {
  test("another users cards stay off the watch") {
    // The watch follows the lock itself, so that card is sent.
    assertEquals(listOf("light.mine", "light.open"), sent("me"))
    assertEquals(listOf("light.theirs", "light.open", "light.section"), sent("b"))
  }

  test("without a known user every card is sent") { assertEquals(4, sent(null).size) }
}

private val dashboard =
  Json.decodeFromString<Dashboard>(
    """{"views":[{
        "cards":[
          {"type":"tile","entity":"light.mine","visibility":[{"condition":"user","users":["me"]}]},
          {"type":"tile","entity":"light.theirs","visibility":[{"condition":"user","users":["b"]}]},
          {"type":"tile","entity":"light.open",
           "visibility":[{"condition":"state","entity":"lock.front","state":"unlocked"}]}],
        "sections":[
          {"cards":[{"type":"tile","entity":"light.section"}],
           "visibility":[{"condition":"user","users":["b"]}]}]}]}""",
  )

private fun sent(user: String?) =
  wearDashboardCards(dashboard, user).map { it.raw.getValue("entity").jsonPrimitive.content }
