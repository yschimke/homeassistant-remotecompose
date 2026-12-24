package ee.schimke.terrazzo.capture

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import ee.schimke.terrazzo.core.capture.CaptureArchive
import ee.schimke.terrazzo.core.capture.CaptureEvent
import java.io.File
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.pluginapi.config.GlobalConfigProvider

/**
 * Replays the session capture `scripts/session-capture.py replay` names, and writes its report.
 * Skipped in any other run.
 */
@RunWith(SessionReplayRun.Runner::class)
@Config(application = Application::class, shadows = [ReplayClock::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionReplayRun {
  /**
   * On the Android version the session came from: a widget's document is for one version's player,
   * and Android 16's doesn't know what an app writes for 17's.
   */
  class Runner(testClass: Class<*>) :
    RobolectricTestRunner(
      testClass,
      defaultInjector()
        // Robolectric 4.19 takes every provider, as an array: one bound on its own is ignored.
        .bind(
          Array<GlobalConfigProvider>::class.java,
          arrayOf(GlobalConfigProvider { recordedOn() }),
        )
        .build(),
    )

  private val given = capture()

  /** The recorded phone's density and text size, set before the rule below starts its activity. */
  @get:Rule(order = 0)
  val display =
    object : ExternalResource() {
      override fun before() {
        val look =
          given?.events?.filterIsInstance<CaptureEvent.Card>()?.firstOrNull()?.look ?: return
        val width = maxOf(look.widthDp + 32, 411)
        RuntimeEnvironment.setQualifiers("w${width}dp-h1200dp-${look.densityDpi}dpi")
        RuntimeEnvironment.setFontScale(look.fontScale)
      }
    }

  @get:Rule(order = 1) val compose = createComposeRule()

  @Test
  fun replay() {
    assumeTrue("No -PsessionReplay=<capture>", given != null)
    val rows =
      System.getProperty("sessionReplayRows")?.split(',')?.map { name ->
        ReplayRow.entries.first { it.name.equals(name, ignoreCase = true) }
      } ?: ReplayRow.entries
    val replays =
      SessionReplay(
          RuntimeEnvironment.getApplication(),
          compose,
          requireNotNull(given),
          everyMs = System.getProperty("sessionReplayEvery")?.toLong(),
        )
        .run(rows, System.getProperty("sessionReplaySlots")?.split(',')?.toSet())
    assertTrue(replays.isNotEmpty(), "The capture has none of the cards asked for")
    ReplayReport.write(replays, File(requireNotNull(System.getProperty("sessionReplayOut"))))
  }

  private companion object {
    const val OLDEST_WITH_WIDGETS = 36
    const val NEWEST = 37

    fun recordedOn(): Config {
      val sdk = capture()?.manifest?.androidSdk ?: OLDEST_WITH_WIDGETS
      return Config.Builder().setSdk(sdk.coerceIn(OLDEST_WITH_WIDGETS, NEWEST)).build()
    }

    fun capture() = System.getProperty("sessionReplay")?.let { CaptureArchive.read(File(it)) }
  }
}
