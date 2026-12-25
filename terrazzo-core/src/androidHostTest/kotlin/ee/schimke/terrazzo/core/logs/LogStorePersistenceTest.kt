package ee.schimke.terrazzo.core.logs

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val LogStorePersistenceTest by testSuite {
  test("a design outcome survives a restart") {
    val missed = LogEntry.Design(1_000, "user:garage-door", "user:garage-door isn't shared")
    val installed = LogEntry.Design(2_000, "pack:thermostat-controls-round")

    assertEquals(missed, missed.toPersisted().toModel())
    assertEquals(installed, installed.toPersisted().toModel())
  }
}
