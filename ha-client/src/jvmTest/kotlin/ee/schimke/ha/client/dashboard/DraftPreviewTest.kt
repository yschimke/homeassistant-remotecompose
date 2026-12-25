package ee.schimke.ha.client.dashboard

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

val DraftPreviewTest by testSuite {
  test("the first changed section is drawn by its name") {
    val draft =
      json(
        """{"views":[{"sections":[
          {"cards":[{"type":"heading","heading":"Kitchen"},{"type":"tile","entity":"light.a"}]},
          {"title":"Garage","cards":[{"type":"tile","entity":"cover.door"},{"type":"tile","entity":"light.b"}]}]}]}""",
      )
    val preview = session(draft).draftPreview("d1")!!
    assertEquals(0, preview.view)
    assertEquals(1, preview.section)
    assertEquals("Garage", preview.title)
    assertEquals(2, preview.cards.size)
    assertEquals(1, session(draft).changedSectionCount("d1"))
    assertNull(session(draft).draftPreview("unknown"))
  }

  test("a section session shows its own section and masonry views their cards") {
    val scoped = session(baseline, EditScope.section(0, 0, "Kitchen")).draftPreview("d1")!!
    assertEquals("Kitchen", scoped.title)
    val masonry = json("""{"views":[{"cards":[{"type":"tile","entity":"light.c"}]}]}""")
    val preview = session(masonry).draftPreview("d1")!!
    assertNull(preview.section)
    assertEquals(1, preview.cards.size)
    assertNull(session(baseline).draftPreview("d1"))
  }
}

private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private val baseline =
  json(
    """{"views":[{"sections":[
        {"cards":[{"type":"heading","heading":"Kitchen"},{"type":"tile","entity":"light.a"}]},
        {"title":"Garage","cards":[{"type":"tile","entity":"cover.door"}]}]}]}""",
  )

private fun session(config: JsonObject, scope: EditScope? = null) =
  AgentEditSession(
    id = "s1",
    baseline = baseline,
    scope = scope,
    drafts = listOf(AgentEditSession.Draft("d1", config = config)),
  )
