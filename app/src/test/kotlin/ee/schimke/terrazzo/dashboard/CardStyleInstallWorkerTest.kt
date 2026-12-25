package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async

val CardStyleInstallWorkerTest by testSuite {
  test("selection waits for a complete install then refreshes widgets") {
    testScope.run {
      val download = CompletableDeferred<Boolean>()
      val events = mutableListOf<String>()
      val result = async {
        installAndSelect(
          install = {
            events += "download"
            download.await()
          },
          select = { events += "select" },
          refresh = { events += "refresh" },
        )
      }
      testScheduler.runCurrent()
      assertEquals(listOf("download"), events)
      download.complete(true)
      assertTrue(result.await())
      assertEquals(listOf("download", "select", "refresh"), events)
    }
  }

  test("failed install keeps the existing selection") {
    assertFalse(
      installAndSelect(
        install = { false },
        select = { error("A failed install must not be selected") },
        refresh = { error("A failed install must not refresh widgets") },
      ),
    )
  }
}
