package ee.schimke.terrazzo.core.session

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent

val LatestWinsTest by testSuite {
  test("older load finishing last is dropped") {
    testScope.run {
      val guard = LatestWins()
      var shown = "seed"
      val poll = CompletableDeferred<String>()
      val tapRefetch = CompletableDeferred<String>()

      // A poll starts, then a tap's refetch starts while the poll is still in flight.
      launch { guard.load({ poll.await() }) { shown = it } }
      runCurrent()
      launch { guard.load({ tapRefetch.await() }) { shown = it } }
      runCurrent()

      // The refetch lands first, then the older poll result arrives late.
      tapRefetch.complete("after tap")
      runCurrent()
      poll.complete("before tap")
      runCurrent()

      assertEquals("after tap", shown)
    }
  }

  test("loads in order all apply") {
    val guard = LatestWins()
    val shown = mutableListOf<Int>()
    assertTrue(guard.load({ 1 }) { shown += it })
    assertTrue(guard.load({ 2 }) { shown += it })
    assertEquals(listOf(1, 2), shown)
  }

  test("begin supersedes earlier generations") {
    val guard = LatestWins()
    val first = guard.begin()
    assertTrue(guard.isLatest(first))
    val second = guard.begin()
    assertFalse(guard.isLatest(first))
    assertTrue(guard.isLatest(second))
  }
}
