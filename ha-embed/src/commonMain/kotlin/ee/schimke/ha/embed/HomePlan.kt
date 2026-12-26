package ee.schimke.ha.embed

import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The cards an app shows for one home. */
data class HomePlan(
  val title: String?,
  val style: String,
  val groups: List<PlannedGroup>,
  /** What to say when [groups] is empty. */
  val empty: String?,
) {
  val isEmpty: Boolean
    get() = groups.isEmpty()
}

data class PlannedGroup(val title: String?, val items: List<PlannedItem>)

/** One device, entity or list, and its cards. [key] is stable while the home's registry is. */
data class PlannedItem(val key: String, val cards: List<CardConfig>)

/**
 * The cards [template] asks for in the home [snapshot] shows, which has to be the scoped one
 * ([HomeScope.filter]). [deviceNames] are [ee.schimke.ha.client.HaClient.fetchDeviceNames].
 *
 * Pure: the same home gives the same plan, and a group nothing fits is left out.
 */
fun planHome(
  template: AppTemplate,
  snapshot: HaSnapshot,
  deviceNames: Map<String, String> = emptyMap(),
): HomePlan {
  val home = PlannedHome(snapshot, deviceNames)
  val groups =
    template.groups.mapIndexedNotNull { index, group ->
      val items = home.items(group, index)
      if (items.isEmpty()) null else PlannedGroup(group.title, items)
    }
  return HomePlan(template.title, template.style, groups, template.empty)
}

/** What an item's placeholders name. */
private class Bound(
  val key: String,
  /** The state `where` and `sort` read when they name none. */
  val main: EntityState?,
  val entities: Map<String, EntityState>,
  val all: List<String>? = null,
  val device: String? = null,
  val deviceId: String? = null,
  val area: String? = null,
)

private class PlannedHome(val snapshot: HaSnapshot, val deviceNames: Map<String, String>) {
  private val entities =
    snapshot.states.values.filter { it.entityId != HomeScope.SUN }.sortedBy { it.entityId }

  fun items(group: TemplateGroup, index: Int): List<PlannedItem> {
    val found =
      when (group.each) {
        Each.Device -> devices(group)
        Each.Entity -> entities.filter { matches(group.match, it) }.map(::entity)
        Each.All ->
          listOf(
              Bound(
                "all",
                null,
                emptyMap(),
                entities.filter { passes(group, it) }.map { it.entityId },
              ),
            )
            .filter { it.all.orEmpty().isNotEmpty() }
      }
    val shown =
      if (group.each == Each.All) found
      else found.filter { bound -> group.where.all { passes(it, bound) } }.sorted(group.sort)
    return shown
      .take(group.limit ?: Int.MAX_VALUE)
      .map { bound ->
        val cards = group.cards.mapNotNull { fill(it, bound) as? JsonObject }.map(::cardOf)
        PlannedItem("$index:${bound.key}", cards)
      }
      .filter { it.cards.isNotEmpty() }
  }

  /** For [Each.All]: the group's tests are of each entity in the list. */
  private fun passes(group: TemplateGroup, entity: EntityState): Boolean =
    matches(group.match, entity) && group.where.all { passes(it, entity(entity)) }

  private fun entity(state: EntityState) =
    Bound(
      state.entityId,
      state,
      mapOf(TemplateGroup.ENTITY to state),
      device = deviceName(state) ?: state.name,
      deviceId = snapshot.devices[state.entityId]?.deviceId,
      area = area(state),
    )

  private fun devices(group: TemplateGroup): List<Bound> =
    entities
      .filter { snapshot.devices[it.entityId]?.deviceId != null }
      .groupBy { snapshot.devices.getValue(it.entityId).deviceId!! }
      .mapNotNull { (id, all) ->
        val counted =
          all
            .filter { matches(group.match, it) }
            .ifEmpty {
              return@mapNotNull null
            }
        val named = mutableMapOf<String, EntityState>()
        for ((name, match) in group.entities) {
          val best = all.filter { matches(match, it) }.minWithOrNull(primaryFirst)
          if (best != null) named[name] = best else if (!match.optional) return@mapNotNull null
        }
        val main =
          group.entities.keys.firstNotNullOfOrNull { named[it] } ?: counted.minWith(primaryFirst)
        Bound(
          id,
          main,
          named,
          device = deviceNames[id] ?: main.name,
          deviceId = id,
          area = area(main),
        )
      }

  /** A device's own control before its settings and diagnostics. */
  private val primaryFirst: Comparator<EntityState> =
    compareBy(
      { snapshot.devices[it.entityId]?.entityCategory != null },
      { it.entityId.length },
      { it.entityId },
    )

  private fun matches(match: EntityMatch, entity: EntityState): Boolean {
    val device: DeviceInfo? = snapshot.devices[entity.entityId]
    return match.integration.fits(device?.integration) &&
      match.domain.fits(entity.domain) &&
      match.deviceClass.fits(entity.deviceClass) &&
      match.translationKey.fits(device?.translationKey) &&
      match.manufacturer.fits(device?.manufacturer) &&
      match.model.fits(device?.model) &&
      match.entityId.fits(entity.entityId)
  }

  private fun deviceName(entity: EntityState): String? =
    snapshot.devices[entity.entityId]?.deviceId?.let { deviceNames[it] }

  private fun area(entity: EntityState): String? =
    snapshot.devices[entity.entityId]?.areaId?.let { snapshot.areas[it]?.name }

  private fun List<Bound>.sorted(sort: Sort?): List<Bound> {
    if (sort == null) return this
    fun of(bound: Bound) = sort.entity?.let { bound.entities[it] } ?: bound.main
    val order: Comparator<Bound> =
      when (sort.by) {
        Sort.By.Name -> compareBy { (it.device ?: of(it)?.name).orEmpty().lowercase() }
        Sort.By.Area -> compareBy(nullsLast()) { it.area?.lowercase() }
        Sort.By.Changed -> compareBy(nullsLast()) { of(it)?.lastChanged }
        // Numbers in order, then words.
        Sort.By.State ->
          compareBy<Bound, Double?>(nullsLast()) { of(it)?.state?.toDoubleOrNull() }
            .thenBy { of(it)?.state }
      }
    return sortedWith(if (sort.descending) order.reversed() else order)
  }

  private fun passes(test: StateTest, bound: Bound): Boolean {
    val state =
      (if (test.entity == null) bound.main else bound.entities[test.entity])?.state ?: return false
    val number = state.toDoubleOrNull()
    return (test.state == null || state in test.state) &&
      (test.not == null || state !in test.not) &&
      (test.above == null || (number != null && number > test.above)) &&
      (test.below == null || (number != null && number < test.below))
  }

  /**
   * [element] with its placeholders filled, or null when one names something this item lacks. A
   * list drops the entry that lacks it and goes on; an object is no use without one of its values,
   * so it goes whole, up to the list that holds it.
   */
  private fun fill(element: JsonElement, bound: Bound): JsonElement? =
    when (element) {
      is JsonObject ->
        JsonObject(
          element.mapValues { (_, value) -> fill(value, bound) ?: return null } -
            TemplateGroup.REQUIRE,
        )
      is JsonArray -> {
        val kept = element.mapNotNull { fill(it, bound) }
        // A list every entry of which is missing has nothing left to show.
        if (kept.isEmpty() && element.isNotEmpty()) null else JsonArray(kept)
      }
      JsonNull -> element
      is JsonPrimitive -> if (element.isString) fillText(element.content, bound) else element
    }

  private fun fillText(text: String, bound: Bound): JsonElement? {
    if (text == "{${TemplateGroup.ENTITIES}}") {
      return bound.all?.let { ids -> JsonArray(ids.map(::JsonPrimitive)) }
    }
    val out = StringBuilder()
    var end = 0
    for (found in PLACEHOLDER.findAll(text)) {
      val name = found.groups[2]?.value ?: continue
      out.append(text, end, found.range.first).append(value(name, bound) ?: return null)
      end = found.range.last + 1
    }
    return JsonPrimitive(out.append(text, end, text.length).toString())
  }

  private fun value(name: String, bound: Bound): String? {
    val owner = name.substringBefore('.')
    val part = name.substringAfter('.', "")
    bound.entities[owner]?.let { entity ->
      return when (part) {
        "",
        "id" -> entity.entityId
        "name" -> entity.name
        // Home Assistant's words for having no state, which no card should be titled with.
        "state" -> entity.state.takeUnless { it == "unknown" || it == "unavailable" }
        else -> entity.attribute(part)
      }
    }
    return when (owner) {
      TemplateGroup.DEVICE -> if (part == "id") bound.deviceId else bound.device
      TemplateGroup.AREA -> bound.area
      TemplateGroup.ENTITIES -> bound.all?.joinToString(",")
      else -> null
    }
  }
}

/**
 * Whether [value] is what this asks for: anything for null, `*` stands for any text, and a leading
 * `!` asks for anything else, nothing included.
 */
private fun String?.fits(value: String?): Boolean {
  if (this == null) return true
  if (startsWith('!')) return !drop(1).fits(value)
  if (value == null) return false
  if ('*' !in this) return equals(value, ignoreCase = true)
  val parts = split('*').map { it.lowercase() }
  val text = value.lowercase()
  if (!text.startsWith(parts.first())) return false
  var at = parts.first().length
  for (part in parts.subList(1, parts.size - 1)) {
    val found = text.indexOf(part, at)
    if (found < 0) return false
    at = found + part.length
  }
  return text.length - at >= parts.last().length && text.endsWith(parts.last())
}

internal fun cardOf(raw: JsonObject): CardConfig =
  CardConfig((raw["type"] as? JsonPrimitive)?.contentOrNull.orEmpty(), raw)
