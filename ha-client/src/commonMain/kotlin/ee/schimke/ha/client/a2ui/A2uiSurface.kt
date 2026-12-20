package ee.schimke.ha.client.a2ui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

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
   * [component]'s children with the data scope each is drawn in: listed ids in [scope], or a
   * template (`{"componentId", "path"}`) drawn once per item of the list at `path`, each in that
   * item's scope, so its relative paths (`name`) read `/items/2/name`.
   */
  fun childItems(component: A2uiComponent, scope: String = ""): List<Pair<A2uiComponent, String>> {
    val template = component.properties["children"] as? JsonObject
    val templateId = (template?.get("componentId") as? JsonPrimitive)?.content
    if (template != null && templateId != null) {
      val child = components[templateId] ?: return emptyList()
      val list = pathOf(template, scope)?.let { path -> path to (at(path) as? JsonArray) }
      val (path, items) = list ?: return emptyList()
      return items.orEmpty().indices.take(MAX_TEMPLATE_ITEMS).map { child to "$path/$it" }
    }
    return children(component).map { it to scope }
  }

  /**
   * [value] as text: a literal string, a number or boolean, `{"literalString"}` (v0.8), a binding
   * `{"path": "/a/b"}` into [dataModel] (relative paths read from [scope]), or a `formatString`
   * call, whose `${/path}` parts are filled in. Null for anything else.
   */
  fun text(value: JsonElement?, scope: String = ""): String? =
    when (value) {
      is JsonPrimitive -> if (value is JsonNull) null else value.content
      is JsonObject ->
        (value["literalString"] as? JsonPrimitive)?.content
          ?: pathOf(value, scope)?.let { text(at(it)) }
          ?: call(value, scope)?.let { text(it) }
      else -> null
    }

  /** [value] as a boolean, literal, bound or a check function's answer, as [text] reads it. */
  fun bool(value: JsonElement?, scope: String = ""): Boolean? =
    when (value) {
      is JsonPrimitive -> value.booleanOrNull
      is JsonObject ->
        pathOf(value, scope)?.let { bool(at(it)) }
          ?: (call(value, scope) as? JsonPrimitive)?.booleanOrNull
      else -> null
    }

  /** [value] as a number, literal or bound. */
  fun number(value: JsonElement?, scope: String = ""): Double? =
    when (value) {
      is JsonPrimitive -> value.doubleOrNull
      is JsonObject -> pathOf(value, scope)?.let { number(at(it)) }
      else -> null
    }

  /** [value] as a list of strings (a ChoicePicker's picks), literal or bound. */
  fun strings(value: JsonElement?, scope: String = ""): List<String> =
    when (value) {
      is JsonArray -> value.mapNotNull { text(it, scope) }
      is JsonObject -> pathOf(value, scope)?.let { strings(at(it)) }.orEmpty()
      is JsonPrimitive -> listOfNotNull(text(value))
      else -> emptyList()
    }

  /**
   * The absolute data-model path [value] binds to (`{"path"}`, or v1.0's `{"@path"}`), relative
   * ones read from [scope]; null for a literal. An input writes its value back there.
   */
  fun pathOf(value: JsonElement?, scope: String = ""): String? {
    val path =
      ((value as? JsonObject)?.let { it["path"] ?: it["@path"] } as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content ?: return null
    return if (path.startsWith("/")) path else "${scope.trimEnd('/')}/$path"
  }

  /** This surface with [value] at [path]: what an input does as the person types or picks. */
  fun withValue(path: String, value: JsonElement): A2uiSurface =
    (set(dataModel, segments(path), value) as? JsonObject)?.let { copy(dataModel = it) } ?: this

  /**
   * Whether [component]'s `checks` all pass, and the first failing one's message. A check this app
   * can't evaluate passes: the agent reads what was sent and can ask again.
   */
  fun check(component: A2uiComponent, scope: String = ""): String? {
    val checks = component.properties["checks"] as? JsonArray ?: return null
    return checks.filterIsInstance<JsonObject>().firstNotNullOfOrNull { rule ->
      val passes = bool(rule["condition"], scope) ?: true
      if (passes) null else text(rule["message"], scope) ?: "Check this"
    }
  }

  /**
   * A basic-catalog function call (`{"call", "args"}`, or v1.0's `{"@call"}`): `formatString`, and
   * the checks (`required`, `regex`, `length`, `numeric`, `email`, `and`, `or`, `not`). Null for
   * one this app doesn't run.
   */
  private fun call(value: JsonObject, scope: String): JsonElement? {
    val name = ((value["call"] ?: value["@call"]) as? JsonPrimitive)?.content ?: return null
    val args = value["args"] as? JsonObject ?: JsonObject(emptyMap())
    fun arg(key: String) = args[key]
    fun argText(key: String) = text(arg(key), scope)
    return when (name) {
      "formatString" ->
        argText("value")?.let { format ->
          JsonPrimitive(
            Regex("""\$\{([^}]*)}""").replace(format) { match ->
              text(
                  at(
                    pathOf(
                      JsonObject(mapOf("path" to JsonPrimitive(match.groupValues[1]))),
                      scope,
                    )!!,
                  ),
                )
                .orEmpty()
            },
          )
        }
      "required" -> {
        val bound = arg("value")
        // A bound value is what the model holds there (nothing yet, if unset), never the binding.
        val path = pathOf(bound, scope)
        val held = if (path != null) at(path) else bound
        val present =
          when (held) {
            null,
            JsonNull -> false
            is JsonArray -> held.isNotEmpty()
            is JsonPrimitive -> held.content.isNotBlank()
            else -> true
          }
        JsonPrimitive(present)
      }
      "regex" -> {
        val pattern = argText("pattern") ?: return null
        val text = argText("value").orEmpty()
        JsonPrimitive(runCatching { Regex(pattern).matches(text) }.getOrNull() ?: return null)
      }
      "length" -> {
        val length = argText("value").orEmpty().length
        val min = number(arg("min"), scope)?.toInt() ?: 0
        val max = number(arg("max"), scope)?.toInt() ?: Int.MAX_VALUE
        JsonPrimitive(length in min..max)
      }
      "numeric" -> {
        val n = argText("value")?.toDoubleOrNull() ?: return JsonPrimitive(false)
        val min = number(arg("min"), scope) ?: Double.NEGATIVE_INFINITY
        val max = number(arg("max"), scope) ?: Double.POSITIVE_INFINITY
        JsonPrimitive(n in min..max)
      }
      "email" ->
        JsonPrimitive(Regex("""[^@\s]+@[^@\s]+\.[^@\s]+""").matches(argText("value").orEmpty()))
      "and" ->
        JsonPrimitive((arg("values") as? JsonArray).orEmpty().all { bool(it, scope) == true })
      "or" -> JsonPrimitive((arg("values") as? JsonArray).orEmpty().any { bool(it, scope) == true })
      "not" -> bool(arg("value"), scope)?.let { JsonPrimitive(!it) }
      else -> null
    }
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
  fun eventOf(component: A2uiComponent, scope: String = ""): A2uiEvent? {
    val event = (component.properties["action"] as? JsonObject)?.get("event") as? JsonObject
    val name = (event?.get("name") as? JsonPrimitive)?.content ?: return null
    val context =
      (event["context"] as? JsonObject)?.mapValues { (_, value) ->
        pathOf(value, scope)?.let { at(it) ?: JsonNull }
          ?: (value as? JsonObject)?.let { call(it, scope) }
          ?: value
      }
    return A2uiEvent(surfaceId, component.id, name, JsonObject(context.orEmpty()))
  }

  companion object {
    const val ROOT = "root"

    /** A2UI's basic catalog, v0.9 (`chat_basic_ui.BASIC_CATALOG_ID`). */
    const val BASIC_CATALOG_ID = "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"

    /** A template draws at most this many items: a chat surface, not a page. */
    const val MAX_TEMPLATE_ITEMS = 50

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
