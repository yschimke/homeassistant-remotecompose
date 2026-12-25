package ee.schimke.ha.client.a2ui

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.DashboardChatReply
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val A2uiSurfaceTest by testSuite {
  test("a reply carries its surfaces") {
    val surface = json.decodeFromString(DashboardChatReply.serializer(), reply).surfaces.single()
    assertEquals("controls-1", surface.surfaceId)
    assertEquals(A2uiSurface.HA_CATALOG_ID, surface.catalogId)
    val root = surface.root!!
    assertEquals("Column", root.type)
    val (title, card) = surface.children(root)
    assertEquals("Heating", surface.text(title.properties["text"]))
    assertEquals("HaCard", card.type)
    assertEquals(
      "climate.hall",
      card.properties["card"]!!.jsonObject["entity"]!!.jsonPrimitive.content,
    )
  }

  test("a reply from an older terrazzo has none") {
    val old = json.decodeFromString(DashboardChatReply.serializer(), """{"speech": "Hi"}""")
    assertTrue(old.surfaces.isEmpty())
  }

  test("data model updates bind and events resolve their context") {
    val messages =
      json.parseToJsonElement(
        """
        {"messages": [
          {"createSurface": {"surfaceId": "s"}},
          {"updateComponents": {"surfaceId": "s", "components": [
            {"id": "root", "component": "Button", "child": "label",
             "action": {"event": {"name": "apply", "context": {"draft": {"path": "/draft/id"}, "k": 1}}}},
            {"id": "label", "component": "Text", "text": {"path": "/draft/label"}}]}},
          {"updateDataModel": {"surfaceId": "s", "path": "/draft", "value": {"id": "d1", "label": "Apply"}}},
          {"updateComponents": {"surfaceId": "nowhere", "components": [{"id": "root", "component": "Text"}]}}
        ]}
        """,
      ) as JsonObject
    val surface = A2uiSurface.of(listOf(messages)).single()
    val button = surface.root!!
    assertEquals("Apply", surface.text(surface.children(button).single().properties["text"]))
    val event = surface.eventOf(button)!!
    assertEquals("apply", event.name)
    assertEquals("root", event.sourceComponentId)
    assertEquals(JsonPrimitive("d1"), event.context["draft"])
    assertEquals(JsonPrimitive(1), event.context["k"])
  }

  test("delete surface removes it and V08 components read") {
    val messages =
      json.parseToJsonElement(
        """
        {"messages": [
          {"createSurface": {"surfaceId": "a"}},
          {"updateComponents": {"surfaceId": "a", "components": [
            {"id": "root", "component": {"Text": {"text": {"literalString": "old"}}}}]}},
          {"createSurface": {"surfaceId": "b"}},
          {"deleteSurface": {"surfaceId": "b"}}
        ]}
        """,
      ) as JsonObject
    val surface = A2uiSurface.of(listOf(messages)).single()
    assertEquals("old", surface.text(surface.root!!.properties["text"]))
    assertNull(surface.eventOf(surface.root!!))
  }

  test("a template draws each item in its own scope") {
    val surface =
      surfaceOf(
        """
        {"messages": [
          {"createSurface": {"surfaceId": "s"}},
          {"updateComponents": {"surfaceId": "s", "components": [
            {"id": "root", "component": "List", "children": {"componentId": "row", "path": "/rooms"}},
            {"id": "row", "component": "Text", "text": {"path": "name"}}]}},
          {"updateDataModel": {"surfaceId": "s", "path": "/rooms",
            "value": [{"name": "Kitchen"}, {"name": "Hall"}]}}]}
        """,
      )
    val items = surface.childItems(surface.root!!)
    assertEquals(listOf("/rooms/0", "/rooms/1"), items.map { it.second })
    assertEquals(
      listOf("Kitchen", "Hall"),
      items.map { (row, scope) -> surface.text(row.properties["text"], scope) },
    )
  }

  test("inputs write their path and checks and formats read it") {
    val surface =
      surfaceOf(
        """
        {"messages": [
          {"createSurface": {"surfaceId": "s"}},
          {"updateComponents": {"surfaceId": "s", "components": [
            {"id": "root", "component": "Text",
             "text": {"call": "formatString", "args": {"value": "Hello, ${'$'}{/name}!"}}},
            {"id": "go", "component": "Button", "child": "root",
             "checks": [{"condition": {"call": "required", "args": {"value": {"path": "/name"}}},
                         "message": "Say your name"}],
             "action": {"event": {"name": "go", "context": {"who": {"path": "/name"}}}}}]}}]}
        """,
      )
    val go = surface.components.getValue("go")
    assertEquals("Say your name", surface.check(go))
    val named = surface.withValue("/name", JsonPrimitive("Ada"))
    assertNull(named.check(go))
    assertEquals("Hello, Ada!", named.text(named.root!!.properties["text"]))
    assertEquals(JsonPrimitive("Ada"), named.eventOf(go)!!.context["who"])
    assertEquals("/name", named.pathOf(json.parseToJsonElement("""{"@path": "name"}"""), ""))
  }
}

private val json = Json { ignoreUnknownKeys = true }

// What `terrazzo/assist` answers after a show_controls call
// (home-assistant/test/chat_ui_test.py).
private val reply =
  """
    {"speech": "The hall is heating.", "ui": [{"version": "v0.9", "surfaceId": "controls-1", "messages": [
      {"version": "v0.9", "createSurface": {"surfaceId": "controls-1",
        "catalogId": "https://ha.coo.ee/a2ui/catalog/ha-cards-v1"}},
      {"version": "v0.9", "updateComponents": {"surfaceId": "controls-1", "components": [
        {"id": "root", "component": "Column", "children": ["title", "card0"]},
        {"id": "title", "component": "Text", "text": "Heating", "variant": "h5"},
        {"id": "card0", "component": "HaCard", "card": {"type": "thermostat", "entity": "climate.hall"},
         "slots": ["climate.hall"]}]}}]}]}
    """

private fun surfaceOf(text: String): A2uiSurface =
  A2uiSurface.of(listOf(json.parseToJsonElement(text).jsonObject)).single()
