package ee.schimke.terrazzo.shared

import ee.schimke.ha.model.CardConfig
import kotlinx.serialization.json.*

internal data class CardServiceAction(val domain: String, val service: String, val data: JsonObject)

/** Only declared HA service actions; templates and arbitrary JavaScript are never executed. */
internal fun cardServiceAction(card: CardConfig): CardServiceAction? {
  val tap = card.raw["tap_action"] as? JsonObject
  val kind = (tap?.get("action") as? JsonPrimitive)?.contentOrNull
  val entity = (card.raw["entity"] as? JsonPrimitive)?.contentOrNull
  val target = tap?.get("target") as? JsonObject
  if (target != null && target.keys.any { it != "entity_id" }) return null
  val declared =
    when (kind) {
      "perform-action" -> (tap?.get("perform_action") as? JsonPrimitive)?.contentOrNull
      "call-service" -> (tap?.get("service") as? JsonPrimitive)?.contentOrNull
      null ->
        when (entity?.substringBefore('.')) {
          "button",
          "input_button" -> entity!!.substringBefore('.') + ".press"
          "script",
          "scene" -> entity!!.substringBefore('.') + ".turn_on"
          else -> null
        }
      else -> null
    } ?: return null
  if (!Regex("[a-z_]+\\.[a-z_]+").matches(declared)) return null
  return CardServiceAction(
    declared.substringBefore('.'),
    declared.substringAfter('.'),
    buildJsonObject {
      val source = tap?.get("data") as? JsonObject ?: tap?.get("service_data") as? JsonObject
      source?.forEach { (k, v) -> put(k, v) }
      val target = tap?.get("target") as? JsonObject
      val targetEntity =
        target?.get("entity_id") ?: source?.get("entity_id") ?: entity?.let(::JsonPrimitive)
      targetEntity?.let { put("entity_id", it) }
    },
  )
}

/**
 * One button of a tile's `cover-open-close` feature, as the built-in card draws it: HA's
 * `hui-cover-open-close-card-feature`. [service] is a `cover` service run on the card's entity.
 */
internal data class CoverCommand(val label: String, val service: String, val enabled: Boolean)

private const val COVER_OPEN = 1
private const val COVER_CLOSE = 2
private const val COVER_STOP = 8

/**
 * The open, stop and close buttons a tile's `features: [{type: cover-open-close}]` asks for on
 * [entity], so the built-in card a design falls back to keeps the cover's controls. The same rules
 * as the shared tile converter's (`TileContent.coverOpenClose`) on the current state: a command
 * shows while the cover supports it (open, close and stop when it reports no `supported_features`);
 * open is off fully open or opening, close fully closed or closing, stop while the cover isn't
 * moving, and every one while it is unavailable. An `assumed_state` cover keeps every supported
 * command on while available. Empty for any other card, feature or domain.
 */
internal fun coverOpenCloseCommands(
  card: CardConfig,
  entity: ee.schimke.ha.model.EntityState?,
): List<CoverCommand> {
  if (entity == null || entity.entityId.substringBefore('.') != "cover") return emptyList()
  val features = card.raw["features"] as? JsonArray ?: return emptyList()
  if (
    features.none {
      ((it as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull == "cover-open-close"
    }
  )
    return emptyList()
  fun number(name: String) = (entity.attributes[name] as? JsonPrimitive)?.doubleOrNull
  val supported = number("supported_features")?.toInt() ?: (COVER_OPEN or COVER_CLOSE or COVER_STOP)
  val usable = entity.state !in setOf("unavailable", "unknown")
  val assumed = (entity.attributes["assumed_state"] as? JsonPrimitive)?.booleanOrNull == true
  val position = number("current_position")?.coerceIn(0.0, 100.0)
  val fullyOpen = if (position != null) position >= 100.0 else entity.state == "open"
  val fullyClosed = if (position != null) position < 1.0 else entity.state == "closed"
  val moving = entity.state == "opening" || entity.state == "closing"
  fun command(feature: Int, label: String, service: String, live: Boolean) =
    CoverCommand(label, service, usable && (assumed || live)).takeIf { supported and feature != 0 }
  return listOfNotNull(
    command(COVER_OPEN, "Open", "open_cover", !fullyOpen && entity.state != "opening"),
    command(COVER_STOP, "Stop", "stop_cover", moving),
    command(COVER_CLOSE, "Close", "close_cover", !fullyClosed && entity.state != "closing"),
  )
}
