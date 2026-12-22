package ee.schimke.terrazzo.core.capture

import ee.schimke.ha.model.HaSnapshot
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.JsonObject

/**
 * Where a live session reports what passes over its socket while a session capture runs. Reports
 * only: nothing a tap does can change or send a call.
 */
interface CaptureTap {
  /** [snapshot] just arrived from Home Assistant. */
  fun states(snapshot: HaSnapshot)

  /** A service call is about to be sent; the id for its [callResult]. */
  fun call(domain: String, service: String, entityId: String?, data: JsonObject): Int

  fun callResult(id: Int, error: Throwable?)

  companion object {
    /** The running capture's tap; null (nothing to do) when none runs. */
    @Volatile var active: CaptureTap? = null
  }
}

/** Runs [send], reporting it to the running capture if there is one. */
internal suspend fun <T> tappedCall(
  domain: String,
  service: String,
  entityId: String?,
  data: JsonObject,
  send: suspend () -> T,
): T {
  val tap = CaptureTap.active ?: return send()
  val id = tap.call(domain, service, entityId, data)
  return try {
    send().also { tap.callResult(id, null) }
  } catch (failure: Throwable) {
    tap.callResult(id, failure)
    throw failure
  }
}
