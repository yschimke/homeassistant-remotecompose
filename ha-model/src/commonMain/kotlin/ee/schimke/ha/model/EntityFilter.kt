package ee.schimke.ha.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The `entities:` of an `entity-filter` card that it shows under [snapshot], each as configured (an
 * id, or an object with its own `name:` or `icon:`), by Home Assistant's rules: an entity's own
 * `conditions:` or `state_filter:` stands in for the card's, and one Home Assistant doesn't have is
 * left out. A condition this host can't check doesn't hide its entity ([lovelaceConditions]).
 *
 * A card with neither filter, which Home Assistant refuses, shows the active entities, by the same
 * [HaLiveBindings.isOn] rule tiles use for their accent.
 */
fun entityFilterRows(card: CardConfig, snapshot: HaSnapshot): List<JsonElement> =
  (card.raw["entities"] as? JsonArray).orEmpty().filter { row ->
    val id = entityFilterRowId(row) ?: return@filter false
    val entity = snapshot.states[id] ?: return@filter false
    val own = row as? JsonObject
    val ownFilter = own?.get("state_filter") as? JsonArray
    val conditions = (own?.get("conditions") ?: card.raw["conditions"]) as? JsonArray
    val filter = ownFilter ?: card.raw["state_filter"] as? JsonArray
    when {
      conditions != null && ownFilter == null ->
        lovelaceConditions(aboutEntity(conditions, id), snapshot, "unavailable") != false
      !filter.isNullOrEmpty() -> filter.any { stateFilterMatches(entity, it) }
      else -> HaLiveBindings.isOn(id, entity.state)
    }
  }

/** The entity id of one of [entityFilterRows]. */
fun entityFilterRowId(row: JsonElement): String? =
  when (row) {
    is JsonPrimitive -> row.contentOrNull
    is JsonObject -> (row["entity"] as? JsonPrimitive)?.contentOrNull
    else -> null
  }

/**
 * Whether [card] is an entity filter that hides itself (`show_empty: false`) with nothing to show.
 */
internal fun entityFilterHidden(card: CardConfig, snapshot: HaSnapshot): Boolean =
  card.type == CardTypes.ENTITY_FILTER &&
    (card.raw["show_empty"] as? JsonPrimitive)?.contentOrNull == "false" &&
    entityFilterRows(card, snapshot).isEmpty()

/** [conditions] with [entityId] as the entity of each state condition that names none. */
private fun aboutEntity(conditions: JsonArray, entityId: String): JsonArray =
  JsonArray(
    conditions.map { condition ->
      val fields = condition as? JsonObject ?: return@map condition
      val children = fields["conditions"] as? JsonArray
      val kind = (fields["condition"] as? JsonPrimitive)?.contentOrNull
      when {
        children != null -> JsonObject(fields + ("conditions" to aboutEntity(children, entityId)))
        kind != null && kind != "state" && kind != "numeric_state" -> fields
        "entity" in fields || "entity_id" in fields -> fields
        else -> JsonObject(fields + ("entity" to JsonPrimitive(entityId)))
      }
    },
  )

private fun stateFilterMatches(entity: EntityState, filter: JsonElement): Boolean {
  if (filter is JsonPrimitive) return filter.content == entity.state
  val fields = filter as? JsonObject ?: return false
  fun text(key: String) = (fields[key] as? JsonPrimitive)?.contentOrNull
  val state =
    text("attribute")?.let {
      (entity.attributes[it] as? JsonPrimitive)?.contentOrNull ?: return false
    } ?: entity.state
  val operator = text("operator") ?: "=="
  if (operator == "in" || operator == "not in") {
    val listed =
      when (val value = fields["value"]) {
        is JsonArray -> value.any { (it as? JsonPrimitive)?.contentOrNull == state }
        is JsonPrimitive -> state in value.content
        else -> return false
      }
    return listed == (operator == "in")
  }
  val value = text("value") ?: return false
  fun compare(holds: (Double, Double) -> Boolean): Boolean {
    return holds(state.toDoubleOrNull() ?: return false, value.toDoubleOrNull() ?: return false)
  }
  return when (operator) {
    "==" -> state == value
    "!=" -> state != value
    ">" -> compare { a, b -> a > b }
    "<" -> compare { a, b -> a < b }
    ">=" -> compare { a, b -> a >= b }
    "<=" -> compare { a, b -> a <= b }
    // Home Assistant tests the pattern with JavaScript's `RegExp(value).test(state)`, a search
    // anywhere in the state rather than a whole-string match; anchor with ^…$ for the latter. A
    // pattern the user mistyped matches nothing rather than failing the whole card.
    "regex" -> runCatching { Regex(value) }.getOrNull()?.containsMatchIn(state) == true
    else -> false
  }
}
