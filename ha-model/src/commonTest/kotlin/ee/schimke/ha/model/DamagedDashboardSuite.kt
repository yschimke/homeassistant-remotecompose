package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A dashboard with one value left out or of the wrong kind, as a hand-written config can have: it
 * still opens, and the view the mistake is not in is untouched. One test per value in the config.
 */
val DamagedDashboardSuite by testSuite {
  val config = Json.parseToJsonElement(CONFIG) as JsonObject
  val sound by lazy { decode(config) }

  for (path in config.paths().filter { it.isNotEmpty() && it != listOf("views") }) {
    test(path.joinToString(" ")) {
      for (replacement in REPLACEMENTS) {
        val damaged = decode(config.replaced(path, replacement))
        val views = config.getValue("views") as JsonArray
        assertEquals(
          views.size - if (path.size == 2 && replacement == null) 1 else 0,
          damaged.views.size,
        )
        assertEquals(sound.views.last(), damaged.views.last(), "with $replacement")
      }
    }
  }

  test("no views, as a dashboard made by a strategy has, is a dashboard") {
    for (text in listOf("""{"strategy":{"type":"map"}}""", """{"views":null}""")) {
      assertEquals(emptyList(), decode(Json.parseToJsonElement(text)).views, text)
    }
  }

  // Read as a dashboard with nothing on it, a draft like this would look fine to apply.
  for (text in listOf("""{"views":7}""", """{"views":{}}""", "[]", "null")) {
    test("$text is not a dashboard") {
      assertFailsWith<SerializationException> { decode(Json.parseToJsonElement(text)) }
    }
  }

  test("a card without a type keeps its place and is written back as it was") {
    val text =
      """{"views":[{"cards":[{"entity":"light.a"},null,{"type":"tile","entity":"light.b"}]}]}"""
    val dashboard = decode(Json.parseToJsonElement(text))
    assertEquals(listOf("", "", "tile"), dashboard.views.single().cards.map { it.type })
    assertEquals(
      """{"entity":"light.a"}""",
      json.encodeToString(CardConfig.serializer(), dashboard.views.single().cards.first()),
    )
  }

  test("a badge written as its entity id is an entity badge") {
    val dashboard = decode(Json.parseToJsonElement("""{"views":[{"badges":["sensor.a"]}]}"""))
    assertEquals(
      Json.parseToJsonElement("""[{"type":"entity","entity":"sensor.a"}]"""),
      JsonArray(dashboard.views.single().badges),
    )
  }
}

private const val CONFIG =
  """
  {
    "title": "Home",
    "views": [
      {
        "title": "Main",
        "path": "main",
        "icon": "mdi:home",
        "theme": "dark",
        "type": "sections",
        "max_columns": 3,
        "dense_section_placement": true,
        "header": {
          "card": { "type": "markdown", "content": "Hello" },
          "layout": "start",
          "badges_position": "top",
          "badges_wrap": "scroll"
        },
        "sections": [
          {
            "type": "grid",
            "title": "Lights",
            "column_span": 2,
            "row_span": 1,
            "visibility": [{ "condition": "user", "users": ["a"] }],
            "cards": [{ "type": "tile", "entity": "light.kitchen" }, { "type": "clock" }]
          }
        ],
        "cards": [{ "type": "button", "tap_action": { "action": "toggle" } }],
        "badges": [{ "type": "entity", "entity": "sensor.a" }, "sensor.b"]
      },
      { "title": "Last", "cards": [{ "type": "tile", "entity": "light.hall" }] }
    ]
  }
  """

/** What takes a value's place: null leaves it out. */
private val REPLACEMENTS: List<JsonElement?> =
  listOf(
    null,
    JsonNull,
    JsonPrimitive(true),
    JsonPrimitive(-7.5),
    JsonPrimitive("text"),
    JsonArray(emptyList()),
    JsonArray(listOf(JsonNull)),
    JsonObject(emptyMap()),
  )

/** Where each value is, except those of the last view. */
private fun JsonElement.paths(path: List<String> = emptyList()): List<List<String>> =
  if (path == listOf("views", "1")) emptyList()
  else
    listOf(path) +
      when (this) {
        is JsonObject -> flatMap { (key, value) -> value.paths(path + key) }
        is JsonArray -> flatMapIndexed { index, value -> value.paths(path + "$index") }
        is JsonPrimitive -> emptyList()
      }

private fun JsonElement.replaced(path: List<String>, replacement: JsonElement?): JsonElement {
  val key = path.first()
  fun child(value: JsonElement) =
    if (path.size == 1) replacement else value.replaced(path.drop(1), replacement)
  return when (this) {
    is JsonObject ->
      JsonObject(
        buildMap {
          for ((name, value) in this@replaced) {
            (if (name == key) child(value) else value)?.let { put(name, it) }
          }
        },
      )
    is JsonArray ->
      JsonArray(mapIndexedNotNull { index, value -> if ("$index" == key) child(value) else value })
    is JsonPrimitive -> error("No $path in $this")
  }
}

/** Not lenient: the callers that are not lenient read the same configs. */
private val json = Json { ignoreUnknownKeys = true }

private fun decode(config: JsonElement): Dashboard =
  json.decodeFromJsonElement(Dashboard.serializer(), config)
