package ee.schimke.terrazzo.core.logs

import kotlin.test.Test
import kotlin.test.assertEquals

class LogStorePersistenceTest {
  @Test
  fun aDesignOutcomeSurvivesARestart() {
    val missed = LogEntry.Design(1_000, "user:garage-door", "user:garage-door isn't shared")
    val installed = LogEntry.Design(2_000, "pack:thermostat-controls-round")

    assertEquals(missed, missed.toPersisted().toModel())
    assertEquals(installed, installed.toPersisted().toModel())
  }
}
