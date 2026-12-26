@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.dashboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.DashboardDraft
import ee.schimke.ha.client.dashboard.DashboardEditSession
import ee.schimke.ha.model.EntityState
import ee.schimke.terrazzo.shared.LocalDeveloperMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val DashboardDraftEditorTest by testSuite {
  test("frequent control requires clear evidence and previews on request") {
    runComposeUiTest {
      val cards =
        listOf("switch.a", "switch.b", "switch.c").map { id ->
          buildJsonObject { put("entity", JsonPrimitive(id)) }
        }
      val recent = List(3) { "switch.b" }
      assertEquals(null, frequentCard(cards, recent.take(2)))
      assertEquals(null, frequentCard(cards, recent + List(3) { "switch.a" }))
      assertEquals(null, frequentCard(cards + cards[1], recent))
      assertEquals(null, frequentCard(cards, List(3) { "switch.a" }))
      var preview = emptyList<Int>()
      setContent {
        androidx.compose.foundation.layout.Column {
          ImproveOrder(cards, null, recent) { preview = it }
        }
      }
      onNodeWithText("Move it up?", substring = true).assertExists()
      onNodeWithText("Improve card order").performClick()
      assertTrue(preview.isEmpty())
      onNodeWithText("Move frequently used card 2 to the top").performClick()
      assertEquals(listOf(2, 1, 3), preview)
    }
  }

  test("the light scope offers no adding") {
    runComposeUiTest {
      show(EditorScope.Light)
      onNodeWithText("card:tile").assertExists()
      onNodeWithText("Add card to section 1").assertDoesNotExist()
      onNodeWithText("Add section").assertDoesNotExist()
      onNodeWithContentDescription("View options").assertDoesNotExist()
      onNodeWithContentDescription("Card 1: tile").performClick()
      onNodeWithText("Settings…").assertDoesNotExist()
    }
  }

  test("a card is added from an entity and a type that suits it") {
    runComposeUiTest {
      val writes = mutableListOf<JsonObject>()
      val edits = show(EditorScope.Full, writes)
      onNodeWithText("Add card to section 1").performClick()
      onNodeWithText("Search entities").performTextInput("pump")
      onNodeWithText("sensor.soil").assertDoesNotExist()
      onNodeWithText("Garden pump · switch.pump").performClick()
      onNodeWithText("Button").performClick()
      waitForIdle()
      val added = DashboardDraft.cards(edits.draft, 0, 0).last()
      assertEquals("button", added["type"]!!.jsonPrimitive.content)
      assertEquals("switch.pump", added["entity"]!!.jsonPrimitive.content)
      // Nothing reaches Home Assistant until Save, which writes the whole draft.
      assertTrue(writes.isEmpty())
      onNodeWithText("Save").performClick()
      waitUntil { writes.isNotEmpty() }
      assertEquals(edits.draft, writes.single())
    }
  }

  test("a cards settings are edited as json") {
    runComposeUiTest {
      val edits = show(EditorScope.Full)
      onNodeWithContentDescription("Card 1: tile").performClick()
      onNodeWithText("Settings…").performClick()
      onNodeWithText("JSON").performClick()
      val field = onNode(hasSetTextAction() and hasText("sensor.soil", substring = true))
      field.performTextReplacement("""{"entity":"sensor.soil"}""")
      onNodeWithText("A card needs a \"type\".").assertExists()
      onNodeWithText("Apply").assertIsNotEnabled()
      field.performTextReplacement("""{"type":"gauge","entity":"sensor.soil","max":100}""")
      onNodeWithText("Apply").performClick()
      waitForIdle()
      val card = DashboardDraft.cards(edits.draft, 0, 0).single()
      assertEquals("gauge", card["type"]!!.jsonPrimitive.content)
      assertEquals(100, card["max"]!!.jsonPrimitive.content.toInt())
    }
  }

  test("sections and views are added renamed and removed") {
    runComposeUiTest {
      val edits = show(EditorScope.Full)
      onNodeWithText("Add section").performScrollTo().performClick()
      waitForIdle()
      assertEquals(2, DashboardDraft.sections(edits.draft, 0).size)
      onNodeWithContentDescription("Delete section 2").performScrollTo().performClick()
      waitForIdle()
      assertEquals(1, DashboardDraft.sections(edits.draft, 0).size)

      onNodeWithContentDescription("View options").performClick()
      onNodeWithText("Add view").performClick()
      onNode(hasSetTextAction()).performTextInput("Greenhouse")
      onNodeWithText("Add").performClick()
      waitForIdle()
      assertEquals(
        listOf("Home", "Greenhouse"),
        DashboardDraft.views(edits.draft).map { it["title"]!!.jsonPrimitive.content },
      )

      // The new view is shown; rename it, then delete it.
      onNodeWithContentDescription("View options").performClick()
      onNodeWithText("Rename view").performClick()
      onNode(hasSetTextAction()).performTextReplacement("Glasshouse")
      onNodeWithText("Rename").performClick()
      waitForIdle()
      assertEquals(
        "Glasshouse",
        DashboardDraft.views(edits.draft)[1]["title"]!!.jsonPrimitive.content,
      )
      onNodeWithContentDescription("View options").performClick()
      onNodeWithText("Delete view").performClick()
      waitForIdle()
      assertEquals(original, edits.draft)
    }
  }

  test("entities match every word in their name or id") {
    assertEquals(listOf("switch.pump"), entityMatches(entities, "garden PUMP").map { it.entityId })
    assertEquals(listOf("switch.pump"), entityMatches(entities, "switch.").map { it.entityId })
    assertEquals(2, entityMatches(entities, "").size)
  }

  test("card settings must be an object with a type") {
    assertTrue(parseCardSettings("""{"type":"tile"}""").isSuccess)
    assertEquals("Not valid JSON.", parseCardSettings("{").exceptionOrNull()?.message)
    assertEquals("A card is a JSON object.", parseCardSettings("[]").exceptionOrNull()?.message)
  }
}

private val original =
  Json.parseToJsonElement(
      """{"title":"Garden","views":[{"title":"Home","path":"home","type":"sections",
          "sections":[{"type":"grid","cards":[{"type":"tile","entity":"sensor.soil"}]}]}]}""",
    )
    .jsonObject

private val entities =
  listOf(
    EntityState(
      "switch.pump",
      "off",
      attributes = buildJsonObject { put("friendly_name", JsonPrimitive("Garden pump")) },
    ),
    EntityState("sensor.soil", "41"),
  )

private fun ComposeUiTest.show(
  scope: EditorScope,
  writes: MutableList<JsonObject> = mutableListOf(),
): DashboardEditSession {
  val edits = DashboardEditSession(original) { _, replacement -> writes += replacement }
  setContent {
    val coroutines = rememberCoroutineScope()
    // Developer mode, so a card's settings also offer its JSON.
    MaterialTheme {
      CompositionLocalProvider(LocalDeveloperMode provides true) {
        DashboardDraftEditor(
          edits = edits,
          title = "Garden",
          snackbars = SnackbarHostState(),
          onBack = {},
          onSaved = {},
          launch = { block -> coroutines.launch { block() } },
          scope = scope,
          entities = entities,
        ) { card ->
          Text("card:${card["type"]?.jsonPrimitive?.content}")
        }
      }
    }
  }
  return edits
}
