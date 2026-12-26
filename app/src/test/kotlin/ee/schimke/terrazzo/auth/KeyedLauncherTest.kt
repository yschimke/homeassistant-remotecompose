package ee.schimke.terrazzo.auth

import android.app.Activity
import android.app.Application
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Sign-in leaves the app for a Custom Tab; the system may recreate the Activity before the tab
 * returns. These tests replay that order against a registry we control: launch, the UI goes away
 * (its saved state kept), the result lands while nothing is registered, then the UI comes back.
 */
val KeyedLauncherTest by testSuite {
  robolectricTestSuite<KeyedLauncherTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class KeyedLauncherTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val registry = RecordingRegistry()

        val received = mutableListOf<Pair<String, Int>>()

        var shown by mutableStateOf(true)

        var launch: ((String, Intent) -> Unit)? = null

        fun showLauncher() {
          val owner =
            object : ActivityResultRegistryOwner {
              override val activityResultRegistry: ActivityResultRegistry = registry
            }
          compose.setContent {
            val savedState = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
              if (shown) {
                savedState.SaveableStateProvider("login") {
                  launch = rememberKeyedLauncher { key, result ->
                    received += key to result.resultCode
                  }
                }
              }
            }
          }
        }
      }
    } asContextForEach
      {
        test("result after recreation reaches the handler with its key") {
          showLauncher()
          compose.runOnIdle { launch!!("https://ha.example", Intent()) }

          compose.runOnIdle { shown = false }
          compose.runOnIdle {
            assertTrue(
              registry.dispatchResult(registry.launched.single(), Activity.RESULT_OK, Intent()),
            )
          }
          compose.runOnIdle { shown = true }

          compose.runOnIdle {
            assertEquals(listOf("https://ha.example" to Activity.RESULT_OK), received)
          }
        }

        test("result without recreation is delivered once") {
          showLauncher()
          compose.runOnIdle { launch!!("https://ha.example", Intent()) }
          compose.runOnIdle {
            registry.dispatchResult(registry.launched.single(), Activity.RESULT_CANCELED, null)
          }

          compose.runOnIdle {
            assertEquals(listOf("https://ha.example" to Activity.RESULT_CANCELED), received)
          }
        }
      }
  })

private class RecordingRegistry : ActivityResultRegistry() {
  val launched = mutableListOf<Int>()

  override fun <I, O> onLaunch(
    requestCode: Int,
    contract: ActivityResultContract<I, O>,
    input: I,
    options: ActivityOptionsCompat?,
  ) {
    launched += requestCode
  }
}
