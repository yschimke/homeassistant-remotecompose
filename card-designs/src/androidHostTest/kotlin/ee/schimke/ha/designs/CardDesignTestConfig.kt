package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.disable
import de.infix.testBalloon.integration.robolectric.robolectric
import java.io.File

/** Android 15 at the density the library is captured at. */
internal val LibraryRobolectric: TestConfig = TestConfig.robolectric {
  sdk = 35
  qualifiers = "xhdpi"
}

/**
 * What this test JVM runs, `cardDesigns.part` as card-designs/build.gradle.kts sets it: the
 * library's generation and each shard of the parity checks have a test task of their own, because
 * TestBalloon runs all of a module's Android suites in one JVM.
 */
internal object CardDesignPart {
  private val part: String = System.getProperty("cardDesigns.part").orEmpty()

  /** Which share of the keys the parity checks take here, of how many. */
  val shard: Int = part.substringAfter("parity-", "0").toInt()
  val shards: Int = System.getProperty("cardDesigns.parityShards")?.toInt() ?: 1

  /** The parity checks: in their own tasks, and in an IDE's run, which names no part. */
  val parity: TestConfig = only(part.isEmpty() || part.startsWith("parity-"))

  /** The generation, which only a build that asks for the Android library runs. */
  val library: TestConfig = only(part == "library")

  /** Everything else. */
  val checks: TestConfig = only(part.isEmpty() || part == "checks")

  /** The published library `:card-designs:generateCardDesigns` wrote, or null without one. */
  val jvmLibrary: File? =
    System.getProperty("cardDesignsJvmDir")?.let(::File)?.takeIf {
      it.resolve("manifest.json").exists()
    }

  /** [checks], when there is a library to play. */
  val playback: TestConfig = if (jvmLibrary == null) TestConfig.disable() else checks

  /** The keys of [all] this shard checks. */
  fun <T> mine(all: List<T>): List<T> = all.filterIndexed { i, _ -> i % shards == shard }

  private fun only(runs: Boolean): TestConfig = if (runs) TestConfig else TestConfig.disable()
}
