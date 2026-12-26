package ee.schimke.terrazzo.dashboard

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.client.HaInstanceConfig
import ee.schimke.ha.client.dashboard.CardAddress
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardDraft
import ee.schimke.ha.client.dashboard.DashboardEditSession
import ee.schimke.terrazzo.core.session.DemoHaSession
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

val DashboardEditorTest by testSuite {
  robolectricTestSuite<DashboardEditorTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
        qualifiers = "w360dp-h800dp-mdpi"
      },
  )
}

internal class DashboardEditorTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        fun setUp(
          onAskAgent: (() -> Unit)? = null,
        ): Pair<DashboardEditSession, MutableList<Pair<JsonObject, JsonObject>>> {
          val writes = mutableListOf<Pair<JsonObject, JsonObject>>()
          val session = DemoHaSession(clock = { 0L })
          val edits =
            DashboardEditSession(original) { expected, replacement ->
              writes += expected to replacement
            }
          compose.setContent {
            val scope = rememberCoroutineScope()
            val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
            val graph =
              androidx.compose.runtime.remember(context) {
                dev.zacsweers.metro
                  .createGraphFactory<ee.schimke.terrazzo.previews.PreviewAppGraph.Factory>()
                  .create(context)
              }
            androidx.compose.runtime.CompositionLocalProvider(
              ee.schimke.terrazzo.LocalTerrazzoGraph provides graph,
            ) {
              MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                  DashboardEditor(
                    session = session,
                    edits = edits,
                    title = "Climate",
                    snapshot = session.dashboardNow("climate").second,
                    snackbars = SnackbarHostState(),
                    onBack = {},
                    onSaved = {},
                    launch = { block -> scope.launch { block() } },
                    integration = IntegrationStatus.Installed,
                    agent = DashboardAgent(enabled = onAskAgent != null),
                    onAskAgent = onAskAgent,
                  )
                }
              }
            }
          }
          return edits to writes
        }
      }
    } asContextForEach
      {
        test("setup distinguishes unavailable unsupported missing and installed") {
          assertEquals(IntegrationStatus.Unknown, integrationStatus(null))
          assertEquals(
            IntegrationStatus.Unsupported,
            integrationStatus(HaInstanceConfig(version = "2026.9.1")),
          )
          assertEquals(
            IntegrationStatus.Missing,
            integrationStatus(HaInstanceConfig(version = "2026.11.0")),
          )
          assertEquals(
            IntegrationStatus.Installed,
            integrationStatus(HaInstanceConfig(components = setOf("terrazzo"))),
          )
        }

        test("external order is an undoable local draft") {
          val (edits, writes) = setUp()
          compose.onNodeWithText("Improve card order").performClick()
          compose.onNodeWithText("New order, e.g. 2, 1").performScrollTo().performTextInput("2,1")
          compose.onNodeWithText("Preview order").performScrollTo().performClick()
          compose.waitForIdle()
          assertEquals(
            DashboardDraft.card(original, second),
            DashboardDraft.card(edits.draft, CardAddress(0, 0, 0)),
          )
          compose.onNodeWithContentDescription("Undo edit").performClick()
          compose.waitForIdle()
          assertEquals(original, edits.draft)
          assertTrue(writes.isEmpty())
        }

        test("dragging the handle resizes across several columns in one gesture") {
          val (edits, _) = setUp()
          compose.onNodeWithContentDescription("Card 2: tile").performClick()
          // Each step of the drag rewrites the card; a gesture cancelled by that would stop after
          // one column instead of reaching the tile's minimum. One move per frame, recomposing in
          // between, as on a device: the card is rewritten while the finger is still down. The
          // handle is found once; later moves follow the same pointer.
          val handle = compose.onNodeWithContentDescription("Drag to resize")
          handle.performTouchInput { down(center) }
          repeat(20) {
            handle.performTouchInput { moveBy(Offset(-20f, 0f)) }
            compose.waitForIdle()
          }
          handle.performTouchInput { up() }
          compose.waitForIdle()
          val min = DashboardDraft.size(DashboardDraft.card(original, second)!!).minColumns
          // Several one-column steps from 9, so only a drag that kept going gets there.
          assertTrue(min <= 7, "tile minimum $min")
          assertEquals(min, DashboardDraft.size(DashboardDraft.card(edits.draft, second)!!).columns)
        }

        test("toolbar resizes and save is a conditional write of the whole config") {
          val (edits, writes) = setUp()
          compose.onNodeWithContentDescription("Card 2: tile").performClick()
          compose.onNodeWithContentDescription("Wider").performClick()
          compose.onNodeWithText("12/12 wide").assertExists()
          compose.onNodeWithText("Save").performClick()
          compose.waitForIdle()

          assertEquals(1, writes.size)
          val (expected, saved) = writes.single()
          assertEquals(original, expected)
          assertEquals(original["custom"], saved["custom"])
          assertEquals(12, DashboardDraft.size(DashboardDraft.card(saved, second)!!).columns)
          assertEquals(saved, edits.draft)
        }

        test("deleting a selected card leaves the rest") {
          val (edits, writes) = setUp()
          compose.onNodeWithContentDescription("Card 1: tile").performClick()
          compose.onNodeWithContentDescription("Delete card").performClick()
          compose.waitForIdle()
          assertEquals(1, DashboardDraft.cards(edits.draft, 0, 0).size)
          assertNull(DashboardDraft.card(edits.draft, second))
          assertEquals(emptyList(), writes)
        }

        test("a card swaps its template keeping its entity and size") {
          val (edits, writes) = setUp()
          compose.onNodeWithContentDescription("Card 2: tile").performClick()
          compose.onNodeWithText("Template…").performClick()
          compose.onNodeWithText("Gauge").performClick()
          compose.waitForIdle()
          val card = DashboardDraft.card(edits.draft, second)!!
          assertEquals("gauge", card["type"]!!.jsonPrimitive.content)
          assertEquals("sensor.upstairs_temperature", card["entity"]!!.jsonPrimitive.content)
          assertEquals(original["custom"], edits.draft["custom"])
          // A swap is a draft edit like any other: nothing is written until Save.
          assertEquals(emptyList(), writes)
        }

        test("the integration card offers an agent only with the integration") {
          var asked = 0
          val ask: () -> Unit = { asked += 1 }
          var status by mutableStateOf(IntegrationStatus.Installed)
          compose.setContent {
            MaterialTheme {
              IntegrationCard(
                status,
                onOpenHomeAssistant = {},
                agent = DashboardAgent(enabled = true),
                onAskAgent = ask.takeIf { status == IntegrationStatus.Installed },
              ) {}
            }
          }
          compose.onNodeWithText("Ask your agent").performClick()
          assertEquals(1, asked)
          compose.onNodeWithText("Install from the Marketplace").assertDoesNotExist()
          status = IntegrationStatus.Missing
          compose.onNodeWithText("Ask your agent").assertDoesNotExist()
          compose.onNodeWithText("Install from the Marketplace").assertExists()
        }

        test("unsaved edits are discarded only when the person says so before asking an agent") {
          var asked = 0
          val (edits, _) = setUp(onAskAgent = { asked += 1 })
          compose.onNodeWithContentDescription("Card 1: tile").performClick()
          compose.onNodeWithContentDescription("Delete card").performClick()
          compose.onNodeWithText("Ask your agent").performScrollTo().performClick()
          compose.onNodeWithText("Keep editing").performClick()
          assertEquals(0, asked)
          assertEquals(1, DashboardDraft.cards(edits.draft, 0, 0).size)

          compose.onNodeWithText("Ask your agent").performScrollTo().performClick()
          compose.onNodeWithText("Discard and ask").performClick()
          assertEquals(1, asked)
          assertEquals(original, edits.draft)
        }
      }
  })

private val original by lazy {
  Json.parseToJsonElement(
    """
      {"title":"Climate","custom":{"kept":true},"views":[{"type":"sections","sections":[
        {"type":"grid","cards":[
          {"type":"tile","entity":"sensor.downstairs_temperature"},
          {"type":"tile","entity":"sensor.upstairs_temperature","grid_options":{"columns":9}}
        ]}
      ]}]}
      """,
  ) as JsonObject
}

private val second by lazy { CardAddress(0, 0, 1) }
