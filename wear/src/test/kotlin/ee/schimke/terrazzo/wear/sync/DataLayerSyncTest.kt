package ee.schimke.terrazzo.wear.sync

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.wearsync.proto.EntityDelta
import ee.schimke.terrazzo.wearsync.proto.EntityValue
import ee.schimke.terrazzo.wearsync.proto.LiveValues
import ee.schimke.terrazzo.wearsync.proto.StreamUpdate
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The widgets' Data Layer read keeps whichever copy of a value is newer. */
val DataLayerSyncTest by testSuite {
  test("a newer data item replaces the stored copy") {
    val synced = values("on", at = 200)
    assertEquals(synced, newerThan(synced, values("off", at = 100), LiveValues::capturedAtMs))
  }

  test("a stream delta newer than the data item is kept") {
    // The running app merged a delta after the phone last wrote the DataItem.
    assertNull(newerThan(values("off", at = 100), values("on", at = 200), LiveValues::capturedAtMs))
  }

  test("anything synced beats nothing stored") {
    val synced = values("on", at = 1)
    assertEquals(synced, newerThan(synced, null, LiveValues::capturedAtMs))
    assertNull(newerThan(null, values("on", at = 1), LiveValues::capturedAtMs))
  }

  test("delayed stream does not roll back a persisted snapshot") {
    val stored = values("on", at = 200)
    val frame = StreamUpdate(listOf(EntityDelta("light.kitchen", EntityValue(state = "off"))), 100)
    assertNull(mergeStreamUpdate(stored, frame))
  }

  test("values from the same capture are taken so entities added to a cached snapshot arrive") {
    // The phone serves a cached snapshot, stamped with its fetch time, and resends it with the
    // entities a newly synced card reads.
    val stored = values("on", at = 200)
    val grown =
      LiveValues(
        values = stored.values + ("sensor.p2s_online" to EntityValue(state = "on")),
        capturedAtMs = 200,
      )
    assertEquals(grown, valuesNotOlder(grown, stored))
    assertNull(valuesNotOlder(values("off", at = 100), stored))
    val frame =
      StreamUpdate(listOf(EntityDelta("sensor.p2s_online", EntityValue(state = "on"))), 200)
    assertEquals("on", mergeStreamUpdate(stored, frame)!!.values["sensor.p2s_online"]?.state)
  }

  test("fresh stream preserves other entities and advances the persisted time") {
    val frame = StreamUpdate(listOf(EntityDelta("sensor.temp", EntityValue(state = "21.5"))), 300)
    val merged = mergeStreamUpdate(values("on", at = 200), frame)!!
    assertEquals("on", merged.values["light.kitchen"]?.state)
    assertEquals("21.5", merged.values["sensor.temp"]?.state)
    assertEquals(300L, merged.capturedAtMs)
    // A cold read after restarting must not restore the earlier batched DataItem.
    assertNull(newerThan(values("off", at = 250), merged, LiveValues::capturedAtMs))
  }

  test("first stream can start without a data item") {
    val frame = StreamUpdate(listOf(EntityDelta("light.kitchen", EntityValue(state = "on"))), 100)
    assertEquals(values("on", at = 100), mergeStreamUpdate(null, frame))
  }

  test("a stream frame decodes when its type is inferred") {
    // As the watch's message listener reads it: the type comes from the declaration, not an
    // explicit type argument. A nullable inference decodes every frame as null.
    val sent = StreamUpdate(listOf(EntityDelta("light.kitchen", EntityValue(state = "on"))), 100)
    val frame: StreamUpdate = decodeProto(encodeProto(sent)) ?: error("frame dropped")
    assertEquals(sent, frame)
  }
}

private fun values(state: String, at: Long) =
  LiveValues(values = mapOf("light.kitchen" to EntityValue(state = state)), capturedAtMs = at)
