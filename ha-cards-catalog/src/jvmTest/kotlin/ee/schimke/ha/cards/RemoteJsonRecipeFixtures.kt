package ee.schimke.ha.cards

import ee.schimke.composeai.uibuilder.export.UiBuilderDocument
import ee.schimke.composeai.uibuilder.export.UiBuilderNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The canvas every fixture is captured and exported at, in dp. */
internal const val FIXTURE_WIDTH_DP = 320
internal const val FIXTURE_HEIGHT_DP = 160

/** The entity the bound fixtures follow, as `HaCardStatusChip(entityId = …)` binds it. */
internal const val FIXTURE_ENTITY = "media_player.kitchen"

internal fun literal(type: String, value: Any) = buildJsonObject {
  put("type", type)
  when (value) {
    is String -> put("value", value)
    is Boolean -> put("value", value)
    is Number -> put("value", value)
    else -> error("$value")
  }
}

internal fun stateRead(variable: String) = buildJsonObject {
  put("type", "state")
  put("variable", variable)
}

private fun document(
  id: String,
  density: Int,
  stateVariables: JsonObject,
  vararg nodes: UiBuilderNode,
) =
  UiBuilderDocument(
    schema = "ui-builder-design-v1",
    id = id,
    title = id,
    revision = 1,
    catalogPin = buildJsonObject { put("systemId", "ha-cards") },
    environment =
      buildJsonObject {
        put("widthDp", FIXTURE_WIDTH_DP)
        put("heightDp", FIXTURE_HEIGHT_DP)
        put("density", density)
      },
    stateVariables = stateVariables,
    roots = listOf(nodes.first().id),
    nodes = nodes.associateBy { it.id },
  )

/**
 * One `ha-cards/status-chip`, as `HaCardStatusChip(status, isOn = isOn)` draws it; with [bound],
 * its status and on/off read the states `HaCardStatusChip(entityId = FIXTURE_ENTITY)` binds.
 */
internal fun statusChipFixture(
  status: String = "Playing",
  isOn: Boolean = true,
  bound: Boolean = false,
  density: Int = 1,
) =
  document(
    "status-chip",
    density,
    buildJsonObject {
      if (bound) {
        putJsonObject("$FIXTURE_ENTITY.is_on") {
          put("valueType", "bool")
          put("initialValue", isOn)
          put("persistence", "host")
        }
        putJsonObject("$FIXTURE_ENTITY.state") {
          put("valueType", "string")
          put("initialValue", status)
          put("persistence", "host")
        }
      }
    },
    UiBuilderNode(
      "chip",
      "ha-cards/status-chip",
      properties =
        buildJsonObject {
          put(
            "status",
            if (bound) stateRead("$FIXTURE_ENTITY.state") else literal("string", status),
          )
          put("isOn", if (bound) stateRead("$FIXTURE_ENTITY.is_on") else literal("bool", isOn))
        },
    ),
  )

/** One `ha-cards/remote-text`, with [maxLines] held as an integer literal. */
internal fun remoteTextFixture(text: String = "Sonos Era 100", maxLines: Int? = null) =
  document(
    "remote-text",
    1,
    JsonObject(emptyMap()),
    UiBuilderNode(
      "text",
      "ha-cards/remote-text",
      properties =
        buildJsonObject {
          put("text", literal("string", text))
          if (maxLines != null) put("maxLines", literal("int", maxLines))
        },
    ),
  )

/** A width, height or size modifier as a design writes it. */
internal fun sized(type: String, vararg dps: Pair<String, Number>): JsonObject = buildJsonObject {
  put("type", type)
  for ((key, value) in dps) put(key, value)
}

/**
 * One [componentId] node with [properties] (each a literal or a state read) and [modifiers], at the
 * fixtures' canvas and [density].
 */
internal fun componentFixture(
  componentId: String,
  vararg properties: Pair<String, JsonElement>,
  modifiers: List<JsonObject> = emptyList(),
  density: Int = 1,
) =
  document(
    componentId.substringAfter('/'),
    density,
    JsonObject(emptyMap()),
    UiBuilderNode(
      "node",
      componentId,
      properties = JsonObject(properties.toMap()),
      modifiers = JsonArray(modifiers),
    ),
  )

private val lenient = Json { ignoreUnknownKeys = true }

/**
 * A real `ha-cards` design (`eval-sonos-era100-opus55-v2`, a Sonos Era 100 media card drafted in UI
 * Builder), as the server stores it.
 */
internal fun sonosDesign(): UiBuilderDocument {
  val text =
    requireNotNull(RemoteJsonRecipeProofTest::class.java.getResource("/sonos-era100-card.json"))
      .readText()
  return lenient.decodeFromJsonElement(
    UiBuilderDocument.serializer(),
    Json.parseToJsonElement(text).jsonObject,
  )
}

/** A node of [componentId] with literal [properties] and [content] in its `content` slot. */
internal fun cardNode(
  id: String,
  componentId: String,
  vararg properties: Pair<String, JsonElement>,
  content: List<String> = emptyList(),
) =
  UiBuilderNode(
    id,
    componentId,
    properties = JsonObject(properties.toMap()),
    slots = if (content.isEmpty()) emptyMap() else mapOf("content" to content),
  )

/** [root] and the nodes under it, at the fixtures' canvas. */
internal fun treeFixture(root: UiBuilderNode, vararg nodes: UiBuilderNode, density: Int = 1) =
  UiBuilderDocument(
    schema = "ui-builder-design-v1",
    id = root.id,
    title = root.id,
    revision = 1,
    catalogPin = buildJsonObject { put("systemId", "ha-cards") },
    environment =
      buildJsonObject {
        put("widthDp", FIXTURE_WIDTH_DP)
        put("heightDp", FIXTURE_HEIGHT_DP)
        put("density", density)
      },
    stateVariables = JsonObject(emptyMap()),
    roots = listOf(root.id),
    nodes = (listOf(root) + nodes).associateBy { it.id },
  )
