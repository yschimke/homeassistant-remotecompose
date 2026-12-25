package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val AppStorageTest by testSuite {
  test("local storage preserves existing values and writes through") {
    val values = mutableMapOf("terrazzo.usage.sharing" to "true")
    val storage =
      LocalAppStorage(values::get, { key, value -> values[key] = value }, { values.remove(it) })
    assertEquals(StorageLocation.BROWSER, storage.location)
    assertEquals("true", storage.get("terrazzo.usage.sharing"))
    storage.set("terrazzo.usage.ledger", "ledger")
    assertEquals("ledger", values["terrazzo.usage.ledger"])
    storage.set("terrazzo.usage.ledger", null)
    assertNull(storage.get("terrazzo.usage.ledger"))
  }

  test("denied browser storage does not break the app") {
    val storage =
      LocalAppStorage({ error("denied") }, { _, _ -> error("denied") }, { error("denied") })
    assertNull(storage.get("key"))
    storage.set("key", "value")
    storage.set("key", null)
  }
}
