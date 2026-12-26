package ee.schimke.ha.client

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * [this] with one [HaClient.subscribeEntities] event folded in: entities added (`a`), changed (`c`,
 * the difference from the state before) and removed (`r`). A part that can't be read leaves its
 * entity as it was.
 */
fun HaSnapshot.withEntityChanges(event: JsonObject): HaSnapshot {
  val next = states.toMutableMap()
  (event["a"] as? JsonObject)?.forEach { (id, state) ->
    (state as? JsonObject)?.let { next[id] = EntityState(id, "").patched(it, whole = true) }
  }
  (event["c"] as? JsonObject)?.forEach { (id, change) ->
    val before = next[id] ?: return@forEach
    val diff = change as? JsonObject ?: return@forEach
    val gone =
      ((diff["-"] as? JsonObject)?.get("a") as? JsonArray).orEmpty().mapNotNull {
        (it as? JsonPrimitive)?.contentOrNull
      }
    val kept = before.copy(attributes = JsonObject(before.attributes - gone.toSet()))
    next[id] = (diff["+"] as? JsonObject)?.let { kept.patched(it, whole = false) } ?: kept
  }
  (event["r"] as? JsonArray)?.forEach { id ->
    (id as? JsonPrimitive)?.contentOrNull?.let(next::remove)
  }
  return if (next == states) this else copy(states = next)
}

private fun EntityState.patched(patch: JsonObject, whole: Boolean): EntityState {
  val attributes = patch["a"] as? JsonObject
  val changed = patch["lc"].instant()
  return copy(
    state = (patch["s"] as? JsonPrimitive)?.contentOrNull ?: state,
    attributes =
      when {
        attributes == null -> this.attributes
        whole -> attributes
        else -> JsonObject(this.attributes + attributes)
      },
    lastChanged = changed ?: lastChanged,
    // A state change is an update too, so Home Assistant sends only the first of the two times.
    lastUpdated = patch["lu"].instant() ?: changed ?: lastUpdated,
  )
}

private fun kotlinx.serialization.json.JsonElement?.instant(): Instant? =
  (this as? JsonPrimitive)?.doubleOrNull?.let {
    Instant.fromEpochMilliseconds((it * 1000).toLong())
  }
