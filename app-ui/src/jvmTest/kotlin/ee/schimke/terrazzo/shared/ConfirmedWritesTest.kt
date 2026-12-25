package ee.schimke.terrazzo.shared

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The page asks a card's `confirmation:` before any of its writes reach the host. */
@OptIn(ExperimentalTestApi::class)
val ConfirmedWritesTest by testSuite {
  testFixture {
    object {
      val ran = mutableListOf<String>()

      fun writes(confirmed: Boolean) =
        ConfirmedWrites(
          CardConfig(
            "tile",
            buildJsonObject {
              put("entity", "cover.garage")
              putJsonObject("tap_action") {
                put("action", "toggle")
                if (confirmed) putJsonObject("confirmation") { put("text", "Open it?") }
              }
            },
          ),
          onAction = { ran += it },
          onToggle = { ran += "toggle $it" },
          onService = { domain, service, _ -> ran += "$domain.$service" },
        )
    }
  } asContextForEach
    {
      test("a card without one runs at once") {
        writes(confirmed = false).apply {
          toggle("cover.garage")
          service("cover", "open_cover", JsonObject(emptyMap()))
        }
        assertEquals(listOf("toggle cover.garage", "cover.open_cover"), ran)
      }

      test("a control asked about for its card is not asked about again") {
        runComposeUiTest {
          val writes = writes(confirmed = true)
          setContent { writes.Prompt() }
          val open = HaAction.CallService("cover", "open_cover", "cover.garage")
          runOnIdle { writes.action(cardActionPayload(open)) }
          onNodeWithText("Yes").performClick()
          waitForIdle()
          val asked = open.copy(confirmation = ActionConfirmation("Open it?"))
          assertEquals(listOf(cardActionPayload(asked)), ran)
        }
      }

      test("a write waits for yes") {
        runComposeUiTest {
          val writes = writes(confirmed = true)
          setContent { writes.Prompt() }
          runOnIdle { writes.toggle("cover.garage") }
          onNodeWithText("Open it?").assertExists()
          onNodeWithText("Cancel").performClick()
          waitForIdle()
          assertEquals(emptyList(), ran)

          runOnIdle { writes.toggle("cover.garage") }
          onNodeWithText("Yes").performClick()
          waitForIdle()
          val asked = HaAction.Toggle("cover.garage", ActionConfirmation("Open it?"))
          assertEquals(listOf(cardActionPayload(asked)), ran)
        }
      }
    }
}
