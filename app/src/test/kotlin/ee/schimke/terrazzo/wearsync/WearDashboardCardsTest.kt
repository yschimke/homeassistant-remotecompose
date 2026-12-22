package ee.schimke.terrazzo.wearsync

import ee.schimke.ha.model.Dashboard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

/** Which of a dashboard's cards the phone sends its watch. */
class WearDashboardCardsTest {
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

  @Test
  fun anotherUsersCardsStayOffTheWatch() {
    // The watch follows the lock itself, so that card is sent.
    assertEquals(listOf("light.mine", "light.open"), sent("me"))
    assertEquals(listOf("light.theirs", "light.open", "light.section"), sent("b"))
  }

  @Test
  fun withoutAKnownUserEveryCardIsSent() {
    assertEquals(4, sent(null).size)
  }
}
