package ee.schimke.terrazzo.shared

import ee.schimke.ha.model.EntityState

/** What the home chat offers to ask before anything was said. */
val HOME_CHAT_STARTERS =
  listOf("What's on right now?", "Is everything closed?", "How warm is it inside?")

/** What the dashboard chat, which is for changing the dashboard, offers. */
internal val DASHBOARD_CHAT_STARTERS =
  listOf("Suggest a better layout", "Group these cards by room", "What's missing here?")

/** As many as one row or a half-height window has room for. */
private const val MAX_PROMPTS = 4

private val SWITCHED =
  setOf("light", "switch", "fan", "media_player", "input_boolean", "humidifier")
private val OPENS = setOf("cover", "lock", "valve")
private val OPENING_CLASSES = setOf("door", "window", "garage_door", "opening", "lock")

/**
 * Prompts to tap when the home chat is opened over a dashboard whose cards show [onScreen]: about
 * what is there now, the ones that change something first and only while [unlocked].
 */
fun quickPrompts(onScreen: List<EntityState>, unlocked: Boolean): List<String> {
  fun domain(it: EntityState) = it.entityId.substringBefore('.')
  fun deviceClass(it: EntityState) = it.attributes.text("device_class")
  return buildList {
      if (unlocked) {
        if (onScreen.any { domain(it) == "light" && it.state == "on" })
          add("Turn off the lights here")
        if (onScreen.any { domain(it) == "media_player" && it.state == "playing" })
          add("Pause what's playing")
      }
      if (onScreen.any { domain(it) in SWITCHED }) add("What's on here?")
      if (
        onScreen.any {
          domain(it) in OPENS || domain(it) == "binary_sensor" && deviceClass(it) in OPENING_CLASSES
        }
      )
        add("Is everything here closed?")
      if (onScreen.any { domain(it) == "climate" || deviceClass(it) == "temperature" })
        add("How warm is it?")
      if (onScreen.any { deviceClass(it) == "battery" }) add("Any low batteries?")
      if (onScreen.isNotEmpty()) add("Sum this up for me")
    }
    .take(MAX_PROMPTS)
    .ifEmpty { HOME_CHAT_STARTERS }
}

private fun kotlinx.serialization.json.JsonObject.text(key: String): String? =
  (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
