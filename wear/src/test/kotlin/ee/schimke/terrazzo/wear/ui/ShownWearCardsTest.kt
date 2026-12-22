package ee.schimke.terrazzo.wear.ui

import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.EntityValue
import kotlin.test.Test
import kotlin.test.assertEquals

/** A dashboard on the watch hides a card while its `visibility:` does. */
class ShownWearCardsTest {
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

  @Test
  fun aCardComesAndGoesWithItsConditions() {
    assertEquals(listOf(plain), shown("locked"))
    assertEquals(listOf(plain, whenOpen), shown("unlocked"))
  }
}
