@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.dashboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.EntityState
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

val CardSettingsDialogTest by testSuite {
  test("outside developer mode a known type offers only its form") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"tile","entity":"sensor.soil"}"""), saved, developerMode = false)
      onNode(hasSetTextAction() and hasText("Name")).assertExists()
      onNodeWithText("JSON").assertDoesNotExist()
      onNodeWithText("Form").assertDoesNotExist()
    }
  }

  test("outside developer mode an unknown type still opens on json") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"custom:thing","x":1}"""), saved, developerMode = false)
      onNode(hasSetTextAction() and hasText("custom:thing", substring = true)).assertExists()
    }
  }

  test("a tiles form sets name layout and tap action") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"tile","entity":"sensor.soil","grid_options":{"columns":6}}"""), saved)
      onNode(hasSetTextAction() and hasText("Name")).performTextInput("Soil")
      onNodeWithContentDescription("Vertical").performClick()
      onNodeWithText("Default").performClick()
      onNodeWithText("Toggle").performClick()
      onNodeWithText("Change").performClick()
      onNodeWithText("Search entities").performTextInput("pump")
      onNodeWithText("Garden pump · switch.pump").performClick()
      onNodeWithText("Apply").performClick()
      assertEquals(
        card(
          """{"type":"tile","entity":"switch.pump","grid_options":{"columns":6},"name":"Soil",
          "vertical":true,"tap_action":{"action":"toggle"}}""",
        ),
        saved.single(),
      )
    }
  }

  test("a number that isnt one holds apply") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"gauge","entity":"sensor.soil"}"""), saved)
      val max = onNode(hasSetTextAction() and hasText("Maximum"))
      max.performTextInput("lots")
      onNodeWithText("Not a number.").assertExists()
      onNodeWithText("Apply").assertIsNotEnabled()
      onNodeWithText("JSON").assertIsNotEnabled()
      max.performTextReplacement("120")
      onNodeWithText("Apply").performClick()
      assertEquals(card("""{"type":"gauge","entity":"sensor.soil","max":120}"""), saved.single())
    }
  }

  test("entity rows are added and removed") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(
        card("""{"type":"entities","entities":[{"entity":"sensor.soil","name":"Soil"}]}"""),
        saved,
      )
      onNodeWithText("Add entity").performScrollTo().performClick()
      onNodeWithText("Garden pump · switch.pump").performClick()
      onNodeWithContentDescription("Remove sensor.soil").performClick()
      onNodeWithText("Apply").performClick()
      assertEquals(card("""{"type":"entities","entities":["switch.pump"]}"""), saved.single())
    }
  }

  test("form and json edit the same card") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"heading","heading":"Garden"}"""), saved)
      onNode(hasSetTextAction() and hasText("Garden")).performTextReplacement("Greenhouse")
      onNodeWithText("JSON").performClick()
      val json = onNode(hasSetTextAction() and hasText("Greenhouse", substring = true))
      json.performTextReplacement(
        """{"type":"heading","heading":"Shed","heading_style":"subtitle"}""",
      )
      onNodeWithText("Form").performClick()
      onNode(hasSetTextAction() and hasText("Shed")).assertExists()
      onNodeWithText("Subtitle").assertExists()
      onNodeWithText("Apply").performClick()
      assertEquals(
        card("""{"type":"heading","heading":"Shed","heading_style":"subtitle"}"""),
        saved.single(),
      )
    }
  }

  test("a type the form doesnt know opens on json") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"custom:mushroom-card","entity":"sensor.soil"}"""), saved)
      onNodeWithText("Form").assertDoesNotExist()
      onNode(hasSetTextAction() and hasText("mushroom", substring = true)).assertExists()
      onNodeWithText("Apply").performClick()
      assertNull(saved.single()["name"])
    }
  }

  test("the form follows a type changed in json") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"tile","entity":"sensor.soil"}"""), saved)
      onNodeWithText("JSON").performClick()
      onNode(hasSetTextAction() and hasText("tile", substring = true))
        .performTextReplacement("""{"type":"gauge","entity":"sensor.soil"}""")
      onNodeWithText("Form").performClick()
      onNodeWithContentDescription("Vertical").assertDoesNotExist()
      onNode(hasSetTextAction() and hasText("Maximum")).performTextInput("50")
      onNodeWithText("Apply").performClick()
      assertEquals(card("""{"type":"gauge","entity":"sensor.soil","max":50}"""), saved.single())
    }
  }

  test("a custom type in json leaves only json") {
    runComposeUiTest {
      show(card("""{"type":"tile","entity":"sensor.soil"}"""), mutableListOf())
      onNodeWithText("JSON").performClick()
      onNode(hasSetTextAction() and hasText("tile", substring = true))
        .performTextReplacement("""{"type":"custom:mushroom-card"}""")
      onNodeWithText("Form").assertDoesNotExist()
    }
  }

  test("form edits after json survive the form tab") {
    runComposeUiTest {
      val saved = mutableListOf<JsonObject>()
      show(card("""{"type":"tile","entity":"sensor.soil"}"""), saved)
      onNodeWithText("JSON").performClick()
      onNodeWithText("Form").performClick()
      onNode(hasSetTextAction() and hasText("Name")).performTextInput("Soil")
      // Selecting the tab already shown changes nothing.
      onNodeWithText("Form").performClick()
      onNodeWithText("Apply").performClick()
      assertEquals(
        card("""{"type":"tile","entity":"sensor.soil","name":"Soil"}"""),
        saved.single(),
      )
    }
  }
}

private val entities =
  listOf(
    EntityState(
      "switch.pump",
      "off",
      attributes = buildJsonObject { put("friendly_name", JsonPrimitive("Garden pump")) },
    ),
    EntityState("sensor.soil", "41"),
  )

private fun card(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

private fun ComposeUiTest.show(
  card: JsonObject,
  saved: MutableList<JsonObject>,
  developerMode: Boolean = true,
) = setContent {
  MaterialTheme {
    CardSettingsDialog(
      card,
      entities,
      onDismiss = {},
      onSave = { saved += it },
      offerJson = developerMode,
    )
  }
}
