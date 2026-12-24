package ee.schimke.terrazzo.tv.dashboard

import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cardEntityIds
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun JsonObject.text(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/** [entityId] as the home names it. */
internal fun HaSnapshot.nameOf(entityId: String): String =
  states[entityId]?.attributes?.text("friendly_name") ?: entityId

internal val EntityState.domain: String
  get() = entityId.substringBefore('.')

/** What [card] is called: its own title, else its one entity's name; null when it has neither. */
internal fun cardTitle(card: CardConfig, snapshot: HaSnapshot): String? =
  card.raw.text("title")
    ?: card.raw.text("name")
    ?: card.raw.text("heading")
    ?: cardEntityIds(card).singleOrNull()?.let(snapshot::nameOf)
    ?: (card.raw["card"] as? JsonObject)?.let { inner ->
      inner.text("type")?.let { cardTitle(CardConfig(it, inner), snapshot) }
    }

/** What a screen reader calls [card]: its title, else the first few things on it. */
internal fun cardSpokenName(card: CardConfig, snapshot: HaSnapshot): String =
  cardTitle(card, snapshot)
    ?: card.raw.text("content")?.let(::firstWords)
    ?: cardEntityIds(card)
      .take(SPOKEN_ENTITIES)
      .joinToString { snapshot.nameOf(it) }
      .ifEmpty { "${card.type} card" }

private const val SPOKEN_ENTITIES = 3

/** The first line of a markdown card that is plain words, without its marks. */
private fun firstWords(markdown: String): String? =
  markdown
    .lineSequence()
    .filter { "{{" !in it && "{%" !in it }
    .map { it.replace(LINK, "$1").replace(MARKS, "").trim() }
    .firstOrNull { line -> line.any(Char::isLetter) }

private val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
private val MARKS = Regex("<[^>]*>|[#*_`>|→]")

/** A dashboard, and one of its views by path or position. */
internal data class Place(val dashboard: String?, val view: String?)

/**
 * Where [card] leads: the dashboard and view its `tap_action` navigates to, when that is one of
 * [dashboards]; null for any other card. [from] is the dashboard it is on, for a bare view path.
 */
internal fun cardDestination(
  card: CardConfig,
  from: String?,
  dashboards: List<DashboardSummary>,
): Place? {
  val action = card.raw["tap_action"] as? JsonObject ?: return null
  if (action.text("action") != "navigate") return null
  val path =
    action.text("navigation_path")?.substringBefore('?')?.substringBefore('#') ?: return null
  val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
  if (!path.startsWith("/")) return parts.firstOrNull()?.let { Place(from, it) }
  val first = parts.firstOrNull() ?: return null
  val view = parts.getOrNull(1)
  val found =
    dashboards.firstOrNull { it.urlPath == first }
      // Home Assistant's own dashboard is `/lovelace` whichever way this home lists it.
      ?: dashboards.firstOrNull { first == "lovelace" && it.urlPath == null }
      ?: return null
  return Place(found.urlPath, view)
}
