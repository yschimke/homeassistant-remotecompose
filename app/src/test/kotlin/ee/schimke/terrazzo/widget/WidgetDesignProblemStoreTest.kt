package ee.schimke.terrazzo.widget

import android.app.Application
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.core.widget.WidgetStore.DesignProblem
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.robolectric.RuntimeEnvironment

/** Why a widget shows its plain card is kept with it, for Manage widgets and the menu. */
val WidgetDesignProblemStoreTest by testSuite {
  robolectricTestSuite<WidgetDesignProblemStoreTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class WidgetDesignProblemStoreTestContent :
  RobolectricTestSuiteContent({
    test("a widget's design problem is kept until its design draws and goes with its row") {
      runBlocking {
        val store = WidgetStore(RuntimeEnvironment.getApplication())
        val problem = DesignProblem(DesignProblem.Kind.Missing, "isn't installed")
        store.put(7, "http://ha", CardConfig("tile", JsonObject(emptyMap())))
        store.setDesignProblem(7, problem)
        assertEquals(problem, store.get(7)?.designProblem)
        store.remap(intArrayOf(7), intArrayOf(8))
        assertEquals(problem, store.get(8)?.designProblem)
        store.setDesignProblem(8, null)
        assertEquals(null, store.get(8)?.designProblem)
        // A widget with no row gets none.
        store.setDesignProblem(9, problem)
        store.remove(8)
        assertEquals(emptyList(), store.installed.first())
      }
    }
  })
