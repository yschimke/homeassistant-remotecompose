package ee.schimke.ha.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// How to read a setting Home Assistant or its user wrote. `jsonPrimitive`, `jsonArray` and
// `jsonObject` throw on any other kind of value, and Home Assistant does add kinds: a card's `name`
// was text and can now be an object or a list.

/** This text, number or boolean, or null when it is JSON's null or another kind of value. */
val JsonElement.primitiveOrNull: JsonPrimitive?
  get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

/** This list, or null when it is another kind of value. */
val JsonElement.arrayOrNull: JsonArray?
  get() = this as? JsonArray

/** This object, or null when it is another kind of value. */
val JsonElement.objectOrNull: JsonObject?
  get() = this as? JsonObject
