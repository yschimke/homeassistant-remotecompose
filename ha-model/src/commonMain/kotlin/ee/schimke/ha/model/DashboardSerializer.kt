package ee.schimke.ha.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Reads a dashboard so that a part written wrongly costs only itself, as it does in Home
 * Assistant's frontend: a field of the wrong kind reads as absent, and a view, section or card that
 * is not one keeps its place, because edits address cards by position.
 */
@OptIn(ExperimentalSerializationApi::class)
internal object DashboardSerializer :
  JsonTransformingSerializer<Dashboard>(Dashboard.generatedSerializer()) {

  override fun transformDeserialize(element: JsonElement): JsonElement {
    // Not a dashboard at all: a failure the caller should hear of, not a dashboard with no views.
    val config = element as? JsonObject ?: return element
    val views = config["views"]
    if (views != null && views !is JsonNull && views !is JsonArray) return element
    return config.fields {
      when (it) {
        "title" -> ::text
        "views" -> { value ->
          value.items(::view)
        }
        else -> null
      }
    }
  }

  private fun view(element: JsonElement): JsonElement =
    element.objectOrEmpty().fields {
      when (it) {
        "title",
        "path",
        "icon",
        "theme",
        "type" -> ::text
        "max_columns",
        "maxColumns" -> ::int
        "dense_section_placement" -> ::boolean
        "header" -> ::header
        "sections" -> { value ->
          value.items(::section)
        }
        "cards" -> { value ->
          value.items { it.objectOrEmpty() }
        }
        "badges" -> { value ->
          value.items(::badge)
        }
        else -> null
      }
    }

  private fun header(element: JsonElement): JsonElement? =
    (element as? JsonObject)?.fields {
      when (it) {
        "layout",
        "badges_position",
        "badges_wrap" -> ::text
        else -> null
      }
    }

  private fun section(element: JsonElement): JsonElement =
    element.objectOrEmpty().fields {
      when (it) {
        "type",
        "title" -> ::text
        "column_span",
        "columnSpan",
        "row_span",
        "rowSpan" -> ::int
        "cards" -> { value ->
          value.items { it.objectOrEmpty() }
        }
        else -> null
      }
    }

  /** Home Assistant still takes a badge written as just its entity id. */
  private fun badge(element: JsonElement): JsonElement =
    if (element.isText()) {
      JsonObject(mapOf("type" to JsonPrimitive("entity"), "entity" to element))
    } else {
      element.objectOrEmpty()
    }

  private fun text(element: JsonElement): JsonElement? =
    (element as? JsonPrimitive)?.contentOrNull?.let(::JsonPrimitive)

  private fun int(element: JsonElement): JsonElement? =
    (element as? JsonPrimitive)?.takeIf { it.intOrNull != null }

  private fun boolean(element: JsonElement): JsonElement? =
    (element as? JsonPrimitive)?.takeIf { it.booleanOrNull != null }

  private fun JsonElement?.isText(): Boolean = this is JsonPrimitive && isString

  private fun JsonElement.objectOrEmpty(): JsonObject =
    this as? JsonObject ?: JsonObject(emptyMap())

  private fun JsonElement.items(read: (JsonElement) -> JsonElement): JsonElement? =
    (this as? JsonArray)?.let { JsonArray(it.map(read)) }

  /**
   * This object with each field read by what [reader] gives for its name: left out when that
   * answers null, and as it is when there is none.
   */
  private fun JsonObject.fields(
    reader: (String) -> ((JsonElement) -> JsonElement?)?,
  ): JsonObject =
    JsonObject(
      buildMap {
        for ((name, value) in this@fields) {
          val read = reader(name)
          val kept = if (read == null) value else read(value)
          if (kept != null) put(name, kept)
        }
      },
    )
}
