package ee.schimke.terrazzo.dashboard

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import dev.zacsweers.metro.createGraphFactory
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.HaActionDispatcher
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.previews.PreviewAppGraph
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The taps of a card the agent showed in the chat follow the app's controls lock. Nothing here
 * talks to a Home Assistant: the session records the calls it would have made.
 */
val ChatCardDispatcherTest by testSuite {
  robolectricTestSuite<ChatCardDispatcherTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class ChatCardDispatcherTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val snackbars = SnackbarHostState()

        val calls = mutableListOf<String>()

        val session =
          object : HaSession by DemoHaSession() {
            override suspend fun callService(
              domain: String,
              service: String,
              entityId: String?,
              serviceData: JsonObject,
            ) {
              calls += "$domain.$service $entityId"
            }
          }

        var readOnly by mutableStateOf(true)

        var unlocks = 0

        lateinit var dispatcher: HaActionDispatcher

        lateinit var second: HaActionDispatcher

        fun show(chatReadOnly: Boolean = false) {
          compose.setContent {
            val context = LocalContext.current.applicationContext
            val graph =
              remember(context) { createGraphFactory<PreviewAppGraph.Factory>().create(context) }
            CompositionLocalProvider(LocalTerrazzoGraph provides graph) {
              val prompts = rememberChatCardPrompts(snackbars, readOnly)
              val onUnlock = {
                unlocks++
                readOnly = false
              }
              dispatcher =
                rememberChatCardDispatcher(
                  session,
                  readOnly = readOnly,
                  chatReadOnly = chatReadOnly,
                  snapshot = snapshot,
                  setPoints = remember { PendingSetPoints() },
                  prompts = prompts,
                  onUnlock = onUnlock,
                )
              // Another card in the same chat.
              second =
                rememberChatCardDispatcher(
                  session,
                  readOnly = readOnly,
                  chatReadOnly = false,
                  snapshot = snapshot,
                  setPoints = remember { PendingSetPoints() },
                  prompts = prompts,
                  onUnlock = onUnlock,
                )
            }
          }
          compose.waitForIdle()
        }

        fun tap(action: HaAction) {
          compose.runOnIdle { dispatcher.dispatch(action) }
          compose.waitForIdle()
        }
      }
    } asContextForEach
      {
        test("a locked chat cards tap dispatches nothing and offers unlock") {
          show()
          tap(HaAction.Toggle("light.kitchen"))
          assertEquals(emptyList(), calls)
          assertEquals(CONTROLS_LOCKED, snackbars.currentSnackbarData?.visuals?.message)
          assertEquals(UNLOCK, snackbars.currentSnackbarData?.visuals?.actionLabel)
        }

        test("unlocking from the chat unlocks the session and runs the tap") {
          show()
          tap(HaAction.Toggle("light.kitchen"))
          compose.runOnIdle { snackbars.currentSnackbarData!!.performAction() }
          compose.waitForIdle()
          assertEquals(1, unlocks)
          assertEquals(listOf("homeassistant.toggle light.kitchen"), calls)
        }

        test("an unlocked tap runs as on the dashboard") {
          readOnly = false
          show()
          tap(HaAction.Toggle("light.kitchen"))
          assertEquals(listOf("homeassistant.toggle light.kitchen"), calls)
          assertNull(snackbars.currentSnackbarData)
        }

        test("an actions confirmation is asked once and runs only on yes") {
          readOnly = false
          show()
          // High risk too: its own question stands in for the chat's.
          val open = HaAction.Toggle("cover.garage", ActionConfirmation("Open the garage door?"))
          tap(open)
          assertNull(snackbars.currentSnackbarData)
          compose.onNodeWithText("Open the garage door?").assertExists()
          assertEquals(emptyList(), calls)
          compose.onNodeWithText("Cancel").performClick()
          compose.waitForIdle()
          compose.onNodeWithText("Open the garage door?").assertDoesNotExist()
          assertEquals(emptyList(), calls)

          tap(open)
          compose.onNodeWithText("Yes").performClick()
          compose.waitForIdle()
          assertEquals(listOf("homeassistant.toggle cover.garage"), calls)
        }

        test("unlocking still asks the confirmation") {
          show()
          tap(HaAction.Toggle("light.kitchen", ActionConfirmation()))
          compose.runOnIdle { snackbars.currentSnackbarData!!.performAction() }
          compose.waitForIdle()
          assertEquals(emptyList(), calls)
          compose.onNodeWithText("Yes").performClick()
          compose.waitForIdle()
          assertEquals(listOf("homeassistant.toggle light.kitchen"), calls)
        }

        test("a lock card stays read only when unlocked and offers no unlock") {
          readOnly = false
          show(chatReadOnly = true)
          tap(HaAction.Toggle("lock.front_door"))
          assertEquals(emptyList(), calls)
          assertNull(snackbars.currentSnackbarData)
        }

        test("a garage door waits for its own confirmation when unlocked") {
          readOnly = false
          show()
          tap(HaAction.Toggle("cover.garage"))
          assertEquals(emptyList(), calls, "a high-risk tap never runs without its confirmation")
          assertEquals("Run this on Garage door?", snackbars.currentSnackbarData?.visuals?.message)
          compose.runOnIdle { snackbars.currentSnackbarData!!.performAction() }
          compose.waitForIdle()
          assertEquals(listOf("homeassistant.toggle cover.garage"), calls)
        }

        test("relocking drops a garage door confirmation still showing") {
          readOnly = false
          show()
          tap(HaAction.Toggle("cover.garage"))
          compose.runOnIdle { readOnly = true }
          compose.waitForIdle()
          assertNull(snackbars.currentSnackbarData)
          assertEquals(emptyList(), calls)
        }

        test("a newer high risk tap on another card replaces the question") {
          readOnly = false
          show()
          tap(HaAction.Toggle("cover.garage"))
          compose.runOnIdle { second.dispatch(HaAction.Toggle("cover.side_gate")) }
          compose.waitForIdle()
          assertEquals("Run this on Side gate?", snackbars.currentSnackbarData?.visuals?.message)
          compose.runOnIdle { snackbars.currentSnackbarData!!.performAction() }
          compose.waitForIdle()
          assertEquals(
            listOf("homeassistant.toggle cover.side_gate"),
            calls,
            "Run acts on the latest tap",
          )
          assertNull(
            snackbars.currentSnackbarData,
            "the garage door's question isn't queued behind it",
          )
        }
      }
  })

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        "light.kitchen" to EntityState("light.kitchen", "off"),
        "lock.front_door" to EntityState("lock.front_door", "locked"),
        "cover.garage" to
          EntityState(
            "cover.garage",
            "closed",
            attributes =
              JsonObject(
                mapOf(
                  "device_class" to JsonPrimitive("garage"),
                  "friendly_name" to JsonPrimitive("Garage door"),
                ),
              ),
          ),
        "cover.side_gate" to
          EntityState(
            "cover.side_gate",
            "closed",
            attributes =
              JsonObject(
                mapOf(
                  "device_class" to JsonPrimitive("gate"),
                  "friendly_name" to JsonPrimitive("Side gate"),
                ),
              ),
          ),
      ),
  )
}
