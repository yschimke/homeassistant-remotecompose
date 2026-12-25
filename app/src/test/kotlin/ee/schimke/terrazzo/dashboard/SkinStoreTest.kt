package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals

val SkinStoreTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    testFixture {
      object {
        val dir: File = createTempDirectory("skins").toFile()

        val file = File(dir, "skins.json")

        fun cleanUp() = dir.deleteRecursively().let {}
      }
    }
      .closeWith { cleanUp() }
      .asContextForEach {
        test("nothing is installed at first") {
          assertEquals(emptySet(), SkinStore(file).installed.value)
        }

        test("an installed skin is kept across restarts") {
          SkinStore(file).add("user:boiler-dial")
          assertEquals(setOf("user:boiler-dial"), SkinStore(file).installed.value)
        }

        test("a removed skin stays removed") {
          val store = SkinStore(file)
          store.add("user:boiler-dial")
          store.add("user:big-number")
          store.remove("user:boiler-dial")
          assertEquals(setOf("user:big-number"), SkinStore(file).installed.value)
        }

        test("an unreadable file is nothing installed") {
          file.writeText("not json")
          assertEquals(emptySet(), SkinStore(file).installed.value)
        }
      }
  }
