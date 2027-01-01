package ee.schimke.terrazzo.assistant

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionData
import androidx.appfunctions.ExecuteAppFunctionResponse
import androidx.appfunctions.metadata.AppFunctionAllOfTypeMetadata
import androidx.appfunctions.metadata.AppFunctionArrayTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBooleanTypeMetadata
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionDataTypeMetadata
import androidx.appfunctions.metadata.AppFunctionDoubleTypeMetadata
import androidx.appfunctions.metadata.AppFunctionFloatTypeMetadata
import androidx.appfunctions.metadata.AppFunctionIntTypeMetadata
import androidx.appfunctions.metadata.AppFunctionLongTypeMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import androidx.appfunctions.metadata.AppFunctionUnitTypeMetadata
import ee.schimke.terrazzo.assistant.PhoneFunctionShapes.properties
import ee.schimke.terrazzo.assistant.PhoneFunctionShapes.resolve
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * An agent's JSON arguments as the [AppFunctionData] a function takes, and its result back as JSON,
 * both read off the function's own metadata. A shape this doesn't carry (bytes, a parcelable, one
 * of several shapes) is refused by name rather than sent wrong.
 */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
internal object PhoneFunctionData {

  /** What the agent gave that the function can't take, in words for the agent. */
  class Mismatch(message: String) : Exception(message)

  fun arguments(function: AppFunctionMetadata, arguments: JsonObject): AppFunctionData {
    val known = function.parameters.associateBy { it.name }
    (arguments.keys - known.keys).firstOrNull()?.let {
      throw Mismatch("${function.id} has no parameter $it")
    }
    val builder = AppFunctionData.Builder(function.parameters, function.components)
    for (parameter in function.parameters) {
      val given = arguments[parameter.name]
      val value = given?.takeUnless { it is JsonNull }
      if (value == null) {
        // App function data has no null: a nullable value is one that isn't set. So an explicit
        // null for a nullable parameter is sent as unset, and is not a missing argument.
        val saidNull = given is JsonNull && parameter.dataType.isNullable
        if (parameter.isRequired && !saidNull) {
          throw Mismatch("${function.id} needs ${parameter.name}")
        }
        continue
      }
      builder.set(parameter.name, parameter.dataType, value, function.components)
    }
    return builder.build()
  }

  /** What [response] returned, by the function's declared return type; null for nothing. */
  fun result(
    function: AppFunctionMetadata,
    response: ExecuteAppFunctionResponse.Success,
  ): JsonElement =
    response.returnValue.get(
      ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE,
      function.response.valueType,
      function.components,
    )

  private fun objectData(
    type: AppFunctionDataTypeMetadata,
    value: JsonElement,
    components: AppFunctionComponentsMetadata,
    path: String,
  ): AppFunctionData {
    val json = value as? JsonObject ?: throw Mismatch("$path must be an object")
    val builder =
      when (val resolved = resolve(type, components)) {
        is AppFunctionObjectTypeMetadata -> AppFunctionData.Builder(resolved, components)
        is AppFunctionAllOfTypeMetadata -> AppFunctionData.Builder(resolved, components)
        else -> throw Mismatch("$path is of a type Terrazzo can't send")
      }
    val fields = properties(type, components)
    (json.keys - fields.keys).firstOrNull()?.let { throw Mismatch("$path has no field $it") }
    for ((name, field) in fields) {
      val one = json[name]?.takeUnless { it is JsonNull } ?: continue
      builder.set(name, field, one, components, "$path.$name")
    }
    return builder.build()
  }

  private fun AppFunctionData.Builder.set(
    name: String,
    type: AppFunctionDataTypeMetadata,
    value: JsonElement,
    components: AppFunctionComponentsMetadata,
    path: String = name,
  ) {
    fun primitive() = value as? JsonPrimitive ?: throw Mismatch("$path must be a single value")
    try {
      when (val resolved = resolve(type, components)) {
        is AppFunctionBooleanTypeMetadata -> setBoolean(name, primitive().boolean)
        is AppFunctionIntTypeMetadata -> setInt(name, primitive().int)
        is AppFunctionLongTypeMetadata -> setLong(name, primitive().long)
        is AppFunctionFloatTypeMetadata -> setFloat(name, primitive().float)
        is AppFunctionDoubleTypeMetadata -> setDouble(name, primitive().double)
        is AppFunctionStringTypeMetadata -> setString(name, primitive().content)
        is AppFunctionObjectTypeMetadata,
        is AppFunctionAllOfTypeMetadata ->
          setAppFunctionData(name, objectData(resolved, value, components, path))
        is AppFunctionArrayTypeMetadata -> {
          val items = value as? JsonArray ?: throw Mismatch("$path must be a list")
          when (val item = resolve(resolved.itemType, components)) {
            is AppFunctionBooleanTypeMetadata ->
              setBooleanArray(name, items.map { it.jsonPrimitive.boolean }.toBooleanArray())
            is AppFunctionIntTypeMetadata ->
              setIntArray(name, items.map { it.jsonPrimitive.int }.toIntArray())
            is AppFunctionLongTypeMetadata ->
              setLongArray(name, items.map { it.jsonPrimitive.long }.toLongArray())
            is AppFunctionFloatTypeMetadata ->
              setFloatArray(name, items.map { it.jsonPrimitive.float }.toFloatArray())
            is AppFunctionDoubleTypeMetadata ->
              setDoubleArray(name, items.map { it.jsonPrimitive.double }.toDoubleArray())
            is AppFunctionStringTypeMetadata ->
              setStringList(name, items.map { it.jsonPrimitive.content })
            is AppFunctionObjectTypeMetadata,
            is AppFunctionAllOfTypeMetadata ->
              setAppFunctionDataList(
                name,
                items.mapIndexed { i, one -> objectData(item, one, components, "$path[$i]") },
              )
            else -> throw Mismatch("$path is a list of a type Terrazzo can't send")
          }
        }
        else -> throw Mismatch("$path is of a type Terrazzo can't send")
      }
    } catch (wrong: IllegalArgumentException) {
      // kotlinx's `.int`, `.boolean` and the rest, on a value of another kind.
      throw Mismatch("$path has the wrong kind of value")
    }
  }

  private fun AppFunctionData.get(
    name: String,
    type: AppFunctionDataTypeMetadata,
    components: AppFunctionComponentsMetadata,
  ): JsonElement {
    if (!containsKey(name)) return JsonNull
    return when (val resolved = resolve(type, components)) {
      is AppFunctionUnitTypeMetadata -> JsonNull
      is AppFunctionBooleanTypeMetadata -> JsonPrimitive(getBooleanOrNull(name))
      is AppFunctionIntTypeMetadata -> JsonPrimitive(getIntOrNull(name))
      is AppFunctionLongTypeMetadata -> JsonPrimitive(getLongOrNull(name))
      is AppFunctionFloatTypeMetadata -> JsonPrimitive(getFloatOrNull(name))
      is AppFunctionDoubleTypeMetadata -> JsonPrimitive(getDoubleOrNull(name))
      is AppFunctionStringTypeMetadata -> JsonPrimitive(getStringOrNull(name))
      is AppFunctionObjectTypeMetadata,
      is AppFunctionAllOfTypeMetadata ->
        getAppFunctionData(name)?.toJson(resolved, components) ?: JsonNull
      is AppFunctionArrayTypeMetadata ->
        when (val item = resolve(resolved.itemType, components)) {
          is AppFunctionBooleanTypeMetadata ->
            list(getBooleanArray(name)?.map { JsonPrimitive(it) })
          is AppFunctionIntTypeMetadata -> list(getIntArray(name)?.map { JsonPrimitive(it) })
          is AppFunctionLongTypeMetadata -> list(getLongArray(name)?.map { JsonPrimitive(it) })
          is AppFunctionFloatTypeMetadata -> list(getFloatArray(name)?.map { JsonPrimitive(it) })
          is AppFunctionDoubleTypeMetadata -> list(getDoubleArray(name)?.map { JsonPrimitive(it) })
          is AppFunctionStringTypeMetadata -> list(getStringList(name)?.map { JsonPrimitive(it) })
          is AppFunctionObjectTypeMetadata,
          is AppFunctionAllOfTypeMetadata ->
            list(getAppFunctionDataList(name)?.map { it.toJson(item, components) })
          else -> JsonPrimitive("(a list Terrazzo can't pass on)")
        }
      else -> JsonPrimitive("(a value Terrazzo can't pass on)")
    }
  }

  private fun list(items: List<JsonElement>?): JsonElement =
    if (items == null) JsonNull else buildJsonArray { items.forEach { add(it) } }

  private fun AppFunctionData.toJson(
    type: AppFunctionDataTypeMetadata,
    components: AppFunctionComponentsMetadata,
  ): JsonObject = buildJsonObject {
    for ((name, field) in properties(type, components)) {
      val value = get(name, field, components)
      if (value !is JsonNull) put(name, value)
    }
  }
}
