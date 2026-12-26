package ee.schimke.ha.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Whether every one of Lovelace's [conditions] (a `conditional` card's `conditions:`, a card's or
 * section's `visibility:`) holds: `state`, `numeric_state`, `user`, `screen`, and `and` / `or` /
 * `not` of them.
 *
 * Null means this host can't tell: a condition it doesn't know, or one about the viewer
 * ([HaSnapshot.userId], [HaSnapshot.windowWidthDp]) where the snapshot doesn't say who or what that
 * is. The caller decides what to do then.
 *
 * [missingState] is the state of an entity the snapshot doesn't have; with null, a condition on one
 * doesn't hold.
 */
fun lovelaceConditions(
  conditions: JsonElement?,
  snapshot: HaSnapshot,
  missingState: String? = null,
): Boolean? {
  val list = conditions as? JsonArray ?: return null
  val results = list.map {
    lovelaceCondition(it as? JsonObject ?: return null, snapshot, missingState)
  }
  return when {
    false in results -> false
    null in results -> null
    else -> true
  }
}

/**
 * Whether a `visibility:` list shows its card or section now. As in Home Assistant, an entity it
 * doesn't have reads `unavailable`. A condition this host can't check never hides anything:
 * visibility arranges a dashboard, it isn't what keeps a card from someone.
 */
fun visibilityShows(visibility: JsonElement?, snapshot: HaSnapshot): Boolean =
  visibility == null || lovelaceConditions(visibility, snapshot, "unavailable") != false

/**
 * The `visibility:` lists that decide whether [card] shows: its own and, for a Remote Compose card,
 * the wrapped card's, since a card given a design keeps its config.
 */
fun cardVisibilities(card: CardConfig): List<JsonElement> =
  listOfNotNull(card.raw["visibility"], remoteComposeInnerCard(card)?.raw?.get("visibility"))

/**
 * Whether [card] shows now: its own `visibility:` ([cardVisibilities], [visibilityShows]), and an
 * entity filter's `show_empty: false`.
 */
fun cardVisible(card: CardConfig, snapshot: HaSnapshot): Boolean =
  cardVisibilities(card).all { visibilityShows(it, snapshot) } &&
    !entityFilterHidden(card, snapshot)

private fun lovelaceCondition(
  condition: JsonObject,
  snapshot: HaSnapshot,
  missingState: String?,
): Boolean? {
  fun text(key: String) = (condition[key] as? JsonPrimitive)?.contentOrNull
  val kind =
    text("condition")
      ?: if ("above" in condition || "below" in condition) "numeric_state" else "state"
  when (kind) {
    "and",
    "or",
    "not" -> {
      if (condition.keys.any { it !in setOf("condition", "conditions") }) return null
      val children = condition["conditions"] as? JsonArray ?: return null
      if (kind != "or") {
        val result = lovelaceConditions(children, snapshot, missingState)
        return if (kind == "not") result?.not() else result
      }
      val results = children.map {
        lovelaceCondition(it as? JsonObject ?: return null, snapshot, missingState)
      }
      return when {
        true in results -> true
        null in results -> null
        else -> false
      }
    }
    "user" -> {
      if (condition.keys.any { it !in setOf("condition", "users") }) return null
      val users = condition["users"] as? JsonArray ?: return null
      val user = snapshot.userId ?: return null
      return users.any { (it as? JsonPrimitive)?.contentOrNull == user }
    }
    "screen" -> {
      if (condition.keys.any { it !in setOf("condition", "media_query") }) return null
      return mediaQueryMatches(text("media_query") ?: return null, snapshot.windowWidthDp)
    }
  }
  // Automation-only options (duration, templates, attributes, etc.) need HA's evaluator.
  val supported = setOf("condition", "entity", "entity_id", "state", "state_not", "above", "below")
  if (condition.keys.any { it !in supported }) return null
  val id = text("entity") ?: text("entity_id") ?: return null
  val state = snapshot.states[id]?.state ?: missingState ?: return false
  // What a state is compared with may be another entity's state (`state: input_select.mode`).
  fun same(expected: JsonPrimitive) =
    state == expected.content || state == snapshot.states[expected.content]?.state
  fun matches(expected: JsonElement): Boolean? =
    when (expected) {
      is JsonPrimitive -> same(expected)
      is JsonArray ->
        if (expected.all { it is JsonPrimitive }) expected.any { same(it.jsonPrimitive) } else null
      else -> null
    }
  return when (kind) {
    "state" -> {
      if ("state" !in condition && "state_not" !in condition) return null
      val equal = condition["state"]?.let { matches(it) ?: return null } ?: true
      val unequal = condition["state_not"]?.let { !(matches(it) ?: return null) } ?: true
      equal && unequal
    }
    "numeric_state" -> {
      if ("above" !in condition && "below" !in condition) return null
      val value = state.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return false
      fun threshold(key: String): Double? {
        val raw = text(key) ?: return null
        return (raw.toDoubleOrNull() ?: snapshot.states[raw]?.state?.toDoubleOrNull())?.takeIf {
          it.isFinite()
        }
      }
      val above = if ("above" in condition) threshold("above") ?: return false else null
      val below = if ("below" in condition) threshold("below") ?: return false else null
      (above == null || value > above) && (below == null || value < below)
    }
    else -> null
  }
}

private val WIDTH_FEATURE = Regex("""\(\s*(min|max)-width\s*:\s*(\d+(?:\.\d+)?)px\s*\)""")
private val QUERY_AND = Regex("""\s+and\s+""")

/**
 * A `screen` condition's media query against a window [width] dp (a CSS pixel) wide: the
 * `min-width` / `max-width` ranges Home Assistant's editor writes, joined by `and` and commas. Null
 * for any other query, or an unknown width.
 */
internal fun mediaQueryMatches(query: String, width: Float?): Boolean? {
  if (width == null) return null
  val alternatives =
    query.trim().lowercase().split(',').map { alternative ->
      alternative
        .trim()
        .split(QUERY_AND)
        .filterNot { it == "all" || it == "screen" }
        .map { feature ->
          val (bound, px) = (WIDTH_FEATURE.matchEntire(feature) ?: return null).destructured
          if (bound == "min") width >= px.toFloat() else width <= px.toFloat()
        }
        .all { it }
    }
  return alternatives.any { it }
}

/**
 * Whether [visibility] hides its card from user [userId] whatever the states and the screen: for a
 * host that sends cards on (the phone to its watch), where only the states can still be checked.
 */
fun visibilityExcludesUser(visibility: JsonElement?, userId: String?): Boolean {
  fun aboutUser(condition: JsonElement): Boolean {
    val fields = condition as? JsonObject ?: return false
    return when ((fields["condition"] as? JsonPrimitive)?.contentOrNull) {
      "user" -> true
      "and",
      "or",
      "not" -> (fields["conditions"] as? JsonArray)?.all(::aboutUser) == true
      else -> false
    }
  }
  val conditions = (visibility as? JsonArray)?.filter(::aboutUser) ?: return false
  return lovelaceConditions(JsonArray(conditions), HaSnapshot(userId = userId)) == false
}
