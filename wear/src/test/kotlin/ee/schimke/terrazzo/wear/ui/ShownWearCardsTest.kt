package ee.schimke.terrazzo.wear.ui

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.EntityValue
import kotlin.test.assertEquals

/** A dashboard on the watch hides a card while its `visibility:` does. */
val ShownWearCardsTest by testSuite {
  test("a card comes and goes with its conditions") {
    assertEquals(listOf(plain), shown("locked"))
    assertEquals(listOf(plain, whenOpen), shown("unlocked"))
  }
}

private val plain = CardSummary(type = "tile", rawJson = """{"type":"tile"}""")

private val whenOpen =
  CardSummary(
    type = "tile",
    rawJson =
      """{"type":"tile",
          "visibility":[{"condition":"state","entity":"lock.front","state":"unlocked"}]}""",
  )

private fun shown(lock: String) =
  shownWearCards(
    listOf(plain, whenOpen),
    mapOf(whenOpen to checkNotNull(decodeWearCard(whenOpen.rawJson))),
  ) {
    mapOf("lock.front" to EntityValue(state = lock))
  }
