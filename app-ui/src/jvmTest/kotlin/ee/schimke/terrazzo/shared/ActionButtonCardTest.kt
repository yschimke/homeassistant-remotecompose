@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaConfig
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Buttons that name no entity, only what a tap does: a service call or an address to open. */
val ActionButtonCardTest by testSuite {
  test("a button that only runs an action is drawn as a card, and its tap runs the action") {
    dashboard { home, _ ->
      awaitCards()
      onNode(hasText("Candle")).performClick()
      waitUntil(timeoutMillis = 10_000) { "call_service" in home.sent }
      val call = home.commands.single { it["type"]?.jsonPrimitive?.content == "call_service" }
      assertEquals("light", call.getValue("domain").jsonPrimitive.content)
      assertEquals("turn_on", call.getValue("service").jsonPrimitive.content)
      assertEquals(
        "Candle Multi",
        call.getValue("service_data").jsonObject.getValue("effect").jsonPrimitive.content,
      )
    }
  }

  for ((name, address) in
    listOf(
      "WLED web controls" to { _: String -> "http://wled2d.kodu" },
      "Areas" to { base: String -> "$base/config/areas" },
    )) test("$name opens its address in the browser") {
    dashboard { home, opened ->
      awaitCards()
      onNode(hasText(name)).performClick()
      waitUntil(timeoutMillis = 10_000) { opened.isNotEmpty() }
      assertEquals(listOf(address(home.baseUrl)), opened.toList())
      assertFalse("call_service" in home.sent)
    }
  }
}

private fun ComposeUiTest.awaitCards() {
  waitUntil("the cards are drawn", timeoutMillis = 20_000) {
    onAllNodes(hasText("WLED web controls")).fetchSemanticsNodes().size == 1 &&
      onAllNodes(hasText("full view", substring = true)).fetchSemanticsNodes().isEmpty()
  }
  waitForIdle()
}

private fun dashboard(block: ComposeUiTest.(FakeHomeAssistant, List<String>) -> Unit) {
  FakeHomeAssistant(mapOf("lovelace/config" to DASHBOARD, "get_states" to STATES)).use { home ->
    val opened = CopyOnWriteArrayList<String>()
    val browser =
      object : UriHandler {
        override fun openUri(uri: String) {
          opened += uri
        }
      }
    runComposeUiTest {
      setContent {
        CompositionLocalProvider(LocalUriHandler provides browser) {
          TerrazzoMultiplatformApp(
            hostedConfig = HaConfig(home.baseUrl, ""),
            hostedAccessToken = { "token" },
          )
        }
      }
      block(home, opened)
    }
  }
}

private const val STATES =
  """[{"entity_id":"light.strip","state":"on","attributes":{"friendly_name":"LED strip"}}]"""

private const val DASHBOARD =
  """{"title":"WLED","views":[{"title":"Driveway","type":"sections","sections":[
    {"type":"grid","cards":[
      {"type":"heading","heading":"Looks"},
      {"type":"button","name":"White","icon":"mdi:lightbulb","grid_options":{"columns":4,"rows":2},
       "tap_action":{"action":"perform-action","perform_action":"light.turn_on",
         "target":{"entity_id":"light.strip"},"data":{"effect":"Solid"}}},
      {"type":"button","name":"Candle","icon":"mdi:candle","grid_options":{"columns":4,"rows":2},
       "tap_action":{"action":"perform-action","perform_action":"light.turn_on",
         "target":{"entity_id":"light.strip"},"data":{"effect":"Candle Multi"}}}]},
    {"type":"grid","cards":[
      {"type":"heading","heading":"Controller"},
      {"type":"button","name":"WLED web controls","icon":"mdi:web","show_state":false,
       "grid_options":{"columns":"full","rows":1},
       "tap_action":{"action":"url","url_path":"http://wled2d.kodu"}},
      {"type":"button","name":"Areas","icon":"mdi:sofa",
       "tap_action":{"action":"url","url_path":"/config/areas"}}]}]}]}"""
