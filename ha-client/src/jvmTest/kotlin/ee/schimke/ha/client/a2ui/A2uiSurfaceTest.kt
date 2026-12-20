package ee.schimke.ha.client.a2ui

import ee.schimke.ha.client.dashboard.DashboardChatReply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class A2uiSurfaceTest {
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

  @Test
  fun aReplyCarriesItsSurfaces() {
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

  @Test
  fun aReplyFromAnOlderTerrazzoHasNone() {
    val old = json.decodeFromString(DashboardChatReply.serializer(), """{"speech": "Hi"}""")
    assertTrue(old.surfaces.isEmpty())
  }

  @Test
  fun dataModelUpdatesBindAndEventsResolveTheirContext() {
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

  @Test
  fun deleteSurfaceRemovesItAndV08ComponentsRead() {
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
}
