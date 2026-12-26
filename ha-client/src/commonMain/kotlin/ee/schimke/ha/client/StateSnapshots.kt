package ee.schimke.ha.client

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Fetch once, then apply state_changed deltas; the caller owns reconnect/resubscription. */
fun stateSnapshots(events: Flow<JsonObject>, initial: suspend () -> HaSnapshot): Flow<HaSnapshot> =
  channelFlow {
    val mutex = Mutex()
    var snapshot = HaSnapshot()
    // Start collection before fetching initial state, and hold deltas until that fetch lands.
    mutex.withLock {
      launch(start = CoroutineStart.UNDISPATCHED) {
        events.collect { event ->
          mutex.withLock {
            val next = snapshot.withStateEvent(event)
            if (next != snapshot) {
              snapshot = next
              send(next)
            }
          }
        }
      }
      snapshot = initial()
      send(snapshot)
    }
  }

private val stateJson = Json {
  ignoreUnknownKeys = true
  isLenient = true
}

internal fun HaSnapshot.withStateEvent(event: JsonObject): HaSnapshot {
  val data = event["data"] as? JsonObject ?: return this
  val id = (data["entity_id"] as? JsonPrimitive)?.contentOrNull ?: return this
  if (!data.containsKey("new_state")) return this
  val raw = data["new_state"]
  // A state that can't be read is no news of this entity: it keeps the one it had.
  val next = if (raw == JsonNull) null else raw?.let(::entityStateOf) ?: return this
  return copy(states = if (next == null) states - id else states + (id to next))
}

/** Home Assistant's own state object as an [EntityState], or null when it is not one. */
internal fun entityStateOf(element: JsonElement): EntityState? {
  val state = element as? JsonObject ?: return null
  return try {
    stateJson.decodeFromJsonElement<EntityState>(camelizeState(state))
  } catch (_: IllegalArgumentException) {
    null
  }
}
