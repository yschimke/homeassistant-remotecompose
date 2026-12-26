package ee.schimke.terrazzo.crash

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import dev.zacsweers.metro.createGraphFactory
import ee.schimke.terrazzo.BuildConfig
import ee.schimke.terrazzo.di.RealAppGraph
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import org.robolectric.RuntimeEnvironment

val CrashReporterTest by testSuite {
  robolectricTestSuite<CrashReporterTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class CrashReporterTestContent :
  RobolectricTestSuiteContent({
    test("build backend resolves through app graph") {
      // Holds for whichever backend this build selected (none by default, firebase when a key is
      // present): Metro binds the compiled backend into AppScope at compile time.
      val graph =
        createGraphFactory<RealAppGraph.Factory>().create(RuntimeEnvironment.getApplication())
      val reporter = graph.crashReporter
      assertSame(reporter, graph.crashReporter)
      if (BuildConfig.CRASH_REPORTER == "none") {
        assertIs<NoopCrashReporter>(reporter)
      } else {
        assertFalse(reporter is NoopCrashReporter)
      }
    }
  })
