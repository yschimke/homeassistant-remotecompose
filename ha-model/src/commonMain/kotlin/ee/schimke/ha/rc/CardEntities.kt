package ee.schimke.ha.rc

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Recursively walks a Lovelace card's raw config to discover the `entity_id`s the card consumes, so
 * a host can push named-binding updates only for what the card actually reads.
 *
 * Recognises the two HA-standard fields:
 * - `entity:` — string value, single entity.
 * - `entities:` — array of strings, or array of objects each with an `entity:` key.
 *
 * Walks into nested `JsonObject` / `JsonArray` so stack / grid / conditional / picture-elements /
 * entity-filter cards expose the entities of every nested card. Conservative: an unknown key with
 * an entity-id-shaped value is NOT picked up; only the documented Lovelace shape. Values without a
 * `domain.id` dot are skipped to avoid catching `name:`-shaped strings that happen to be in an
 * `entity` field.
 */
fun cardEntityIds(card: CardConfig): Set<String> {
  val out = LinkedHashSet<String>()
  collectEntityIds(card.raw, out)
  return out
}

private fun collectEntityIds(element: JsonElement, out: MutableSet<String>) {
  when (element) {
    is JsonObject -> {
      for ((key, value) in element) {
        when {
          key == "entity" && value is JsonPrimitive -> addEntityId(value, out)
          key == "entities" && value is JsonArray -> {
            for (entry in value) {
              when (entry) {
                is JsonPrimitive -> addEntityId(entry, out)
                is JsonObject -> collectEntityIds(entry, out)
                else -> {}
              }
            }
          }
          else -> collectEntityIds(value, out)
        }
      }
    }
    is JsonArray -> element.forEach { collectEntityIds(it, out) }
    else -> {}
  }
}

private fun addEntityId(value: JsonPrimitive, out: MutableSet<String>) {
  val id = value.contentOrNull ?: return
  if (id.contains('.')) out.add(id)
}

/**
 * Named bindings for one card's [entityIds] under the current [snapshot]. Mirrors the
 * `addon-server` `/v1/stream` push shape (see `StreamRoute.kt`) and the names `LiveValues` bakes
 * into the document at capture time. For each entity id present in the snapshot:
 * - `<id>.state` (string) — the **formatted** display string, matching `formatState` (what the
 *   converters bake), not the raw HA state. Pushing the raw state would replace e.g. `"21.5 °C"`
 *   with `"21.5"` on the first update.
 * - `<id>.is_on` (bool) — active flag.
 * - `<id>.is_available` (bool) — false while the entity is `unavailable` / `unknown`
 *   ([HaLiveBindings.isAvailable]); cards dim it.
 * - `<id>.state_int` (int) — domain-keyed state variant, where one exists
 *   ([HaLiveBindings.stateInt]); used by alarm-panel chrome.
 * - `<id>.numeric_state` (float) — parsed numeric state ([HaLiveBindings.numericState]); used by
 *   gauges / arcs that derive their sweep in-document.
 * - `<id>.<suffix>` (float) — a domain's numeric attributes ([HaLiveBindings.attributeFloats]): a
 *   climate entity's `current_temperature` and `target_temperature`, for thermostat dials.
 *
 * This is the value side of the live-binding contract: every binding here is host-reproducible from
 * the snapshot alone. Bindings whose value is formatted per-card, derived, or structural (forecast
 * strips, history sparklines, list contents, arc fill fractions) can't be reproduced here — those
 * cards opt into a document re-encode instead (see `CardConverter.dataSignature`).
 *
 * Used by `CachedCardPreview` to push live updates into the running player without re-encoding.
 * Entities missing from the snapshot are skipped: there's no defined "absent" value, and the
 * document keeps its initial bake until the entity reappears.
 */
data class CardSnapshotBindings(
  val strings: Map<String, String>,
  val booleans: Map<String, Boolean>,
  val ints: Map<String, Int>,
  val floats: Map<String, Float>,
) {
  /** These bindings with [other]'s on top: a name in both takes [other]'s value. */
  operator fun plus(other: CardSnapshotBindings): CardSnapshotBindings =
    CardSnapshotBindings(
      strings + other.strings,
      booleans + other.booleans,
      ints + other.ints,
      floats + other.floats,
    )
}

/**
 * The named bindings for [entityIds] in [snapshot]; times read in [zone], the host's display zone
 * (`<id>.last_changed_offset`).
 */
fun cardSnapshotBindings(
  entityIds: Set<String>,
  snapshot: HaSnapshot,
  zone: TimeZone = TimeZone.currentSystemDefault(),
): CardSnapshotBindings {
  if (entityIds.isEmpty()) {
    return CardSnapshotBindings(emptyMap(), emptyMap(), emptyMap(), emptyMap())
  }
  val strings = LinkedHashMap<String, String>(entityIds.size)
  val booleans = LinkedHashMap<String, Boolean>(entityIds.size)
  val ints = LinkedHashMap<String, Int>(entityIds.size)
  val floats = LinkedHashMap<String, Float>(entityIds.size)
  for (id in entityIds) {
    val state = snapshot.states[id] ?: continue
    strings["$id.state"] = formatState(state, snapshot)
    strings["$id.name"] = HaLiveBindings.name(state)
    booleans["$id.is_on"] = HaLiveBindings.isOn(id, state.state)
    booleans["$id.is_available"] = HaLiveBindings.isAvailable(state.state)
    HaLiveBindings.stateInt(id, state.state)?.let { ints["$id.state_int"] = it }
    ints["$id.${HaLiveBindings.LAST_CHANGED}"] = HaLiveBindings.lastChanged(state)
    ints["$id.${HaLiveBindings.LAST_CHANGED_OFFSET}"] =
      HaLiveBindings.lastChangedOffset(state, zone)
    HaLiveBindings.numericState(state.state)?.let { floats["$id.numeric_state"] = it }
    HaLiveBindings.attributeFloats(id, state.attributes).forEach { (suffix, value) ->
      floats["$id.$suffix"] = value
    }
  }
  return CardSnapshotBindings(strings, booleans, ints, floats)
}

/**
 * A coarse fingerprint of the snapshot-derived content a card *bakes* into its document, for cards
 * that can't express their live data as host-pushable named bindings (see [cardSnapshotBindings]).
 * Folded into the card's render cache key by the dashboard, so the document re-encodes whenever the
 * baked content moves — the only update path for structural / derived / per-card-formatted cards.
 *
 * Covers everything a converter might read for [entityIds]: primary state, last-updated,
 * attributes, the history / statistics / forecast / list slices of the snapshot, and — for an
 * entity shown as a relative time ([isRelativeTimeState]) — the current label, which changes as the
 * clock moves (`3 h ago` → `4 h ago`) though the entity doesn't. Over-inclusion only costs a
 * redundant (identical) re-encode, so this stays deliberately broad rather than trying to know
 * which slice each card reads.
 */
fun cardDataSignature(entityIds: Set<String>, snapshot: HaSnapshot): String {
  if (entityIds.isEmpty()) return ""
  return buildString {
    for (id in entityIds) {
      val s = snapshot.states[id]
      append(id).append('=').append(s?.state)
      append('@').append(s?.lastUpdated)
      append('#').append(s?.attributes?.hashCode())
      append("~h").append(snapshot.history[id]?.hashCode())
      append("~s").append(snapshot.statistics[id]?.hashCode())
      append("~f").append(snapshot.forecasts[id]?.hashCode())
      append("~l").append(snapshot.listItems[id]?.hashCode())
      // A relative time ("3 h ago") moves with the clock, not the entity: fold the label itself
      // in, so the next signature read after it rolls over re-encodes the card.
      if (isRelativeTimeState(s)) append("~t").append(formatState(s, snapshot))
      append(';')
    }
  }
}

/**
 * Recursively walks [card] for `type: picture-entity` nodes (including picture-entity cards nested
 * in stack / grid / conditional / horizontal / vertical layouts) and returns the `entity:`
 * referenced by each, and its `camera_image:` when it names one (the picture it draws); a
 * `picture-glance`'s `camera_image:` too. Used by `CachedCardPreview` to discover which slots need
 * a live bitmap override when `entity_picture` rotates, and by [cardPictureSignature].
 *
 * The set is ordered by first appearance for stable iteration. Entries without a `domain.id`-shaped
 * value are skipped (mirrors [cardEntityIds]).
 */
fun cardPictureEntityIds(card: CardConfig): Set<String> {
  val out = LinkedHashSet<String>()
  collectPictureEntities(card.raw, out)
  return out
}

/**
 * The current `entity_picture` of every picture-entity slot in [card] ([cardPictureEntityIds]), or
 * "" when it has none. A picture is fetched by URL once per document, not pushed as a binding, so a
 * new URL — a real camera's rotating `camera_proxy` token, a demo camera's next frame — must reach
 * the player as a new document: the card host folds this into the document's key.
 *
 * Only the picture URLs count; the slots' state and other attributes still arrive as bindings, so
 * unrelated attribute churn doesn't re-encode.
 */
fun cardPictureSignature(card: CardConfig, snapshot: HaSnapshot): String {
  val ids = cardPictureEntityIds(card)
  if (ids.isEmpty()) return ""
  return ids.joinToString(";") { id ->
    val picture = snapshot.states[id]?.attributes?.get("entity_picture") as? JsonPrimitive
    "$id=${picture?.contentOrNull.orEmpty()}"
  }
}

/**
 * The address of every picture [card] draws now: its picture entities' ([cardPictureEntityIds]),
 * and the static `image:` of its picture cards. For a host that fetches them before it draws.
 */
fun cardPictureUrls(card: CardConfig, snapshot: HaSnapshot): Set<String> = buildSet {
  for (id in cardPictureEntityIds(card)) {
    val picture = snapshot.states[id]?.attributes?.get("entity_picture") as? JsonPrimitive
    picture?.contentOrNull?.takeIf { it.isNotBlank() }?.let(::add)
  }
  fun visit(element: JsonElement) {
    when (element) {
      is JsonObject -> {
        val type = (element["type"] as? JsonPrimitive)?.contentOrNull
        if (type in STATIC_PICTURE_TYPES)
          (element["image"] as? JsonPrimitive)
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?.let(::add)
        element.values.forEach(::visit)
      }
      is JsonArray -> element.forEach(::visit)
      else -> {}
    }
  }
  visit(card.raw)
}

private val STATIC_PICTURE_TYPES =
  setOf(CardTypes.PICTURE, CardTypes.PICTURE_GLANCE, CardTypes.PICTURE_ELEMENTS)

private fun collectPictureEntities(element: JsonElement, out: MutableSet<String>) {
  when (element) {
    is JsonObject -> {
      val type = element["type"]?.let { it as? JsonPrimitive }?.contentOrNull
      if (type == "picture-entity") {
        val entity = element["entity"]?.let { it as? JsonPrimitive }?.contentOrNull
        if (entity != null && entity.contains('.')) out.add(entity)
      }
      if (type == "picture-entity" || type == "picture-glance") {
        // The camera whose picture the card draws instead of the entity's own.
        val camera = element["camera_image"]?.let { it as? JsonPrimitive }?.contentOrNull
        if (camera != null && camera.contains('.')) out.add(camera)
      }
      for ((_, value) in element) collectPictureEntities(value, out)
    }
    is JsonArray -> element.forEach { collectPictureEntities(it, out) }
    else -> {}
  }
}

/**
 * The cameras [card] asks to show live: those of each picture card in it with Lovelace's
 * `camera_view: live`. The default, `auto`, is a still that refreshes, as on the web.
 */
fun liveViewCameras(card: CardConfig): Set<String> {
  val cameras = mutableSetOf<String>()
  fun visit(element: JsonElement) {
    when (element) {
      is JsonObject -> {
        liveCameraOf(element)?.let(cameras::add)
        element.values.forEach(::visit)
      }
      is JsonArray -> element.forEach(::visit)
      else -> Unit
    }
  }
  visit(card.raw)
  return cameras
}

/** The camera the one card config [card] asks to show live, not those of cards inside it. */
fun liveCameraOf(card: JsonObject): String? {
  fun text(key: String) = (card[key] as? JsonPrimitive)?.contentOrNull
  if (text("camera_view") != "live") return null
  // As Lovelace picks it: the camera named for the picture, else the card's own entity.
  return (text("camera_image") ?: text("entity"))?.takeIf { it.startsWith("camera.") }
}
