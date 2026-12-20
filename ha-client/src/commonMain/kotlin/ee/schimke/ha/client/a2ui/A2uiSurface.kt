package ee.schimke.ha.client.a2ui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * One A2UI component as the agent sent it: its [id], its [type] (`Column`, `Text`, `HaCard`, …) and
 * the rest of its properties, uninterpreted. Renderers read what they understand.
 */
data class A2uiComponent(val id: String, val type: String, val properties: JsonObject) {
  /** The ids of this component's children: `children` (a list, or `{explicitList}`) or `child`. */
  val childIds: List<String>
    get() {
      val listed =
        when (val children = properties["children"]) {
          is JsonArray -> children
          is JsonObject -> children["explicitList"] as? JsonArray
          else -> null
        }
      val ids = listed?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
      if (ids != null) return ids
      val child = (properties["child"] as? JsonPrimitive)?.takeIf { it.isString }?.content
      return listOfNotNull(child)
    }
}

/**
 * What a component's action sends back: an A2UI `action` with the agent's [name] and [context], and
 * the [label] the person saw on it (a button's text), which the chat sends as their words.
 */
data class A2uiEvent(
  val surfaceId: String,
  val sourceComponentId: String,
  val name: String,
  val context: JsonObject = JsonObject(emptyMap()),
  val label: String? = null,
)

/**
 * One A2UI surface (v0.9): its components, by id, and its data model, after every message the agent
 * sent for it. Plain data, so a renderer draws it and a test reads it without Compose.
 *
 * Terrazzo's chat (`terrazzo/assist`'s `ui`, docs/architecture/assist-rich-ui.md) sends one per
 * `show_controls` call: a `Column` of `HaCard`s on [HA_CATALOG_ID].
 */
data class A2uiSurface(
  val surfaceId: String,
  val catalogId: String? = null,
  val components: Map<String, A2uiComponent> = emptyMap(),
  val dataModel: JsonObject = JsonObject(emptyMap()),
) {
  /** The tree's root: the component with id `root`. */
  val root: A2uiComponent?
    get() = components[ROOT]

  /** [component]'s children, in order, skipping ids the surface doesn't have. */
  fun children(component: A2uiComponent): List<A2uiComponent> =
    component.childIds.mapNotNull { components[it] }

  /**
   * [value] as text: a literal string, a number or boolean, `{"literalString"}` (v0.8), or a
   * binding `{"path": "/a/b"}` into [dataModel]. Null for anything else.
   */
  fun text(value: JsonElement?): String? =
    when (value) {
      is JsonPrimitive -> if (value is JsonNull) null else value.content
      is JsonObject ->
        (value["literalString"] as? JsonPrimitive)?.content
          ?: (value["path"] as? JsonPrimitive)?.content?.let { text(at(it)) }
      else -> null
    }

  /** [value] as a boolean, literal or bound, as [text] reads it. */
  fun bool(value: JsonElement?): Boolean? =
    when (value) {
      is JsonPrimitive -> value.booleanOrNull
      is JsonObject -> (value["path"] as? JsonPrimitive)?.content?.let { bool(at(it)) }
      else -> null
    }

  /** [value] as a number, literal or bound. */
  fun number(value: JsonElement?): Double? =
    when (value) {
      is JsonPrimitive -> value.doubleOrNull
      is JsonObject -> (value["path"] as? JsonPrimitive)?.content?.let { number(at(it)) }
      else -> null
    }

  /** The data model's value at JSON pointer-like [path] (`/cart/qty`, `/items/0/name`). */
  fun at(path: String): JsonElement? {
    var node: JsonElement? = dataModel
    for (segment in segments(path)) {
      node =
        when (node) {
          is JsonObject -> node[segment]
          is JsonArray -> segment.toIntOrNull()?.let { node.getOrNull(it) }
          else -> return null
        }
    }
    return node
  }

  /**
   * The [A2uiEvent] [component]'s `action` sends, if it has one: `{"event": {"name", "context"}}`,
   * with each context value resolved against [dataModel]. Null for no action or a function call.
   */
  fun eventOf(component: A2uiComponent): A2uiEvent? {
    val event = (component.properties["action"] as? JsonObject)?.get("event") as? JsonObject
    val name = (event?.get("name") as? JsonPrimitive)?.content ?: return null
    val context =
      (event["context"] as? JsonObject)?.mapValues { (_, value) ->
        if (value is JsonObject && "path" in value)
          at(value["path"]!!.jsonPrimitive.content) ?: JsonNull
        else value
      }
    return A2uiEvent(surfaceId, component.id, name, JsonObject(context.orEmpty()))
  }

  companion object {
    const val ROOT = "root"

    /** Terrazzo's catalog: A2UI's basic components plus `HaCard` (`chat_ui.CATALOG_ID`). */
    const val HA_CATALOG_ID = "https://ha.coo.ee/a2ui/catalog/ha-cards-v1"

    /**
     * The surfaces [payloads] leave once applied in order: each payload is `{messages: [...]}` (as
     * `terrazzo/assist` sends them) or one message. `createSurface` starts a surface,
     * `updateComponents` adds or replaces components by id, `updateDataModel` sets a value, and
     * `deleteSurface` removes one. Messages for a surface never created are ignored, as A2UI does.
     */
    fun of(payloads: List<JsonObject>): List<A2uiSurface> {
      val surfaces = LinkedHashMap<String, A2uiSurface>()
      for (payload in payloads) {
        val messages =
          (payload["messages"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: listOf(payload)
        for (message in messages) apply(surfaces, message)
      }
      return surfaces.values.toList()
    }

    private fun apply(surfaces: MutableMap<String, A2uiSurface>, message: JsonObject) {
      (message["createSurface"] as? JsonObject)?.let { create ->
        val id = create.string("surfaceId") ?: return
        surfaces[id] = A2uiSurface(id, create.string("catalogId"))
        return
      }
      (message["updateComponents"] as? JsonObject)?.let { update ->
        val id = update.string("surfaceId") ?: return
        val surface = surfaces[id] ?: return
        val added =
          (update["components"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull {
            component(it)
          }
        surfaces[id] = surface.copy(components = surface.components + added.associateBy { it.id })
        return
      }
      (message["updateDataModel"] as? JsonObject)?.let { update ->
        val id = update.string("surfaceId") ?: return
        val surface = surfaces[id] ?: return
        val value = update["value"] ?: JsonNull
        val path = update.string("path") ?: "/"
        val model = set(surface.dataModel, segments(path), value) as? JsonObject ?: return
        surfaces[id] = surface.copy(dataModel = model)
        return
      }
      (message["deleteSurface"] as? JsonObject)?.let { delete ->
        delete.string("surfaceId")?.let { surfaces.remove(it) }
      }
    }

    /**
     * A v0.9 component (`{id, component: "Text", text}`), or v0.8's `{id, component: {Text: {…}}}`.
     */
    private fun component(json: JsonObject): A2uiComponent? {
      val id = json.string("id") ?: return null
      return when (val kind = json["component"]) {
        is JsonPrimitive -> A2uiComponent(id, kind.content, JsonObject(json - "id" - "component"))
        is JsonObject -> {
          val (type, properties) = kind.entries.singleOrNull() ?: return null
          A2uiComponent(id, type, properties as? JsonObject ?: JsonObject(emptyMap()))
        }
        else -> null
      }
    }

    private fun segments(path: String): List<String> =
      path.split('/').filter { it.isNotEmpty() }.map { it.replace("~1", "/").replace("~0", "~") }

    private fun set(node: JsonElement?, path: List<String>, value: JsonElement): JsonElement {
      if (path.isEmpty()) return value
      val head = path.first()
      val rest = path.drop(1)
      return when (node) {
        is JsonArray -> {
          val index = head.toIntOrNull() ?: return node
          val items = node.toMutableList()
          while (items.size <= index) items += JsonNull
          items[index] = set(items[index], rest, value)
          JsonArray(items)
        }
        is JsonObject -> JsonObject(node + (head to set(node[head], rest, value)))
        else -> JsonObject(mapOf(head to set(null, rest, value)))
      }
    }

    private fun JsonObject.string(key: String): String? =
      (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
  }
}
