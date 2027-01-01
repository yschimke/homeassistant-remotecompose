package ee.schimke.terrazzo.assistant

import androidx.appfunctions.metadata.AppFunctionAllOfTypeMetadata
import androidx.appfunctions.metadata.AppFunctionArrayTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBooleanTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBytesTypeMetadata
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionDataTypeMetadata
import androidx.appfunctions.metadata.AppFunctionDoubleTypeMetadata
import androidx.appfunctions.metadata.AppFunctionFloatTypeMetadata
import androidx.appfunctions.metadata.AppFunctionIntTypeMetadata
import androidx.appfunctions.metadata.AppFunctionLongTypeMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionOneOfTypeMetadata
import androidx.appfunctions.metadata.AppFunctionParameterMetadata
import androidx.appfunctions.metadata.AppFunctionReferenceTypeMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import androidx.appfunctions.metadata.AppFunctionUnitTypeMetadata
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Another app's function as a Home Assistant agent reads it (`PhoneAbilities`): its parameters in
 * plain words and shapes, and whether it only reads. Nothing here touches Android, so
 * `PhoneFunctionShapesTest` drives it on the JVM.
 */
internal object PhoneFunctionShapes {

  /**
   * Whether the function [id] only reads, going by its name: the metadata doesn't say. A function
   * whose name doesn't start like a read counts as a change, which the phone doesn't run for an
   * agent yet.
   */
  fun reads(id: String): Boolean {
    val name = id.substringAfterLast('#').substringAfterLast('.')
    return READS.any { verb ->
      name.startsWith(verb) && (name.length == verb.length || !name[verb.length].isLowerCase())
    }
  }

  private val READS =
    listOf(
      "get",
      "list",
      "find",
      "search",
      "is",
      "has",
      "query",
      "read",
      "fetch",
      "lookup",
      "count",
    )

  /** [parameters] as the report lists them: name, type, whether required, and what it is for. */
  fun parameters(
    parameters: List<AppFunctionParameterMetadata>,
    components: AppFunctionComponentsMetadata,
  ): JsonArray = buildJsonArray {
    for (parameter in parameters) {
      add(
        JsonObject(
          buildJsonObject {
            put("name", parameter.name)
            put("required", parameter.isRequired)
            parameter.description.takeIf { it.isNotBlank() }?.let { put("description", it) }
          } + shape(parameter.dataType, components, DEPTH),
        ),
      )
    }
  }

  /**
   * [type] as a small JSON-Schema-like object, objects opened [depth] levels down and named only
   * below that, so one function's parameters stay short.
   */
  fun shape(
    type: AppFunctionDataTypeMetadata,
    components: AppFunctionComponentsMetadata,
    depth: Int,
  ): JsonObject = buildJsonObject {
    when (val resolved = resolve(type, components)) {
      is AppFunctionBooleanTypeMetadata -> put("type", "boolean")
      is AppFunctionIntTypeMetadata,
      is AppFunctionLongTypeMetadata -> put("type", "integer")
      is AppFunctionFloatTypeMetadata,
      is AppFunctionDoubleTypeMetadata -> put("type", "number")
      is AppFunctionStringTypeMetadata -> {
        put("type", "string")
        resolved.enumValues
          ?.takeIf { it.isNotEmpty() }
          ?.let { values ->
            put(
              "enum",
              buildJsonArray {
                values.sorted().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
              },
            )
          }
      }
      is AppFunctionBytesTypeMetadata -> put("type", "bytes")
      is AppFunctionUnitTypeMetadata -> put("type", "nothing")
      is AppFunctionArrayTypeMetadata -> {
        put("type", "array")
        put("items", shape(resolved.itemType, components, depth))
      }
      is AppFunctionObjectTypeMetadata,
      is AppFunctionAllOfTypeMetadata -> {
        put("type", "object")
        val properties = properties(resolved, components)
        if (depth > 0) {
          put(
            "properties",
            buildJsonObject {
              for ((name, property) in properties) put(name, shape(property, components, depth - 1))
            },
          )
        } else {
          put(
            "fields",
            buildJsonArray {
              properties.keys.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            },
          )
        }
      }
      is AppFunctionOneOfTypeMetadata -> put("type", "one of several shapes")
      else -> put("type", "unsupported")
    }
  }

  /** [type], or the named type it refers to. */
  fun resolve(
    type: AppFunctionDataTypeMetadata,
    components: AppFunctionComponentsMetadata,
  ): AppFunctionDataTypeMetadata {
    var current = type
    repeat(8) {
      val reference = current as? AppFunctionReferenceTypeMetadata ?: return current
      current = components.dataTypes[reference.referenceDataType] ?: return current
    }
    return current
  }

  /** The fields of an object [type], an all-of's being its parts' together; empty for others. */
  fun properties(
    type: AppFunctionDataTypeMetadata,
    components: AppFunctionComponentsMetadata,
  ): Map<String, AppFunctionDataTypeMetadata> =
    when (val resolved = resolve(type, components)) {
      is AppFunctionObjectTypeMetadata -> resolved.properties
      is AppFunctionAllOfTypeMetadata ->
        resolved.matchAll.fold(emptyMap()) { all, part -> all + properties(part, components) }
      else -> emptyMap()
    }

  private const val DEPTH = 2
}
