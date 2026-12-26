package ee.schimke.ha.model

import kotlinx.serialization.json.contentOrNull

/**
 * What to call this entity where it is shown alone: Home Assistant's name for it, or its id without
 * one. Home Assistant puts the device's name before the entity's, so an entity named after its
 * device arrives as "Garage Door Garage Door"; that repeat is said once.
 */
val EntityState.displayName: String
  get() =
    attributes["friendly_name"]
      ?.primitiveOrNull
      ?.contentOrNull
      ?.takeIf { it.isNotBlank() }
      ?.let(::withoutRepeat) ?: entityId

private fun withoutRepeat(name: String): String {
  val words = name.trim().split(Regex("\\s+"))
  val half = words.size / 2
  // One repeated word can be a name: "Bora Bora".
  if (half < 2 || words.size % 2 != 0) return name
  val (first, second) = words.take(half) to words.drop(half)
  return if (first.map { it.lowercase() } == second.map { it.lowercase() }) first.joinToString(" ")
  else name
}
