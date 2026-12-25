package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val CardStyleStoreTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    testFixture {
      object {
        val dir: File = createTempDirectory("card-styles").toFile()

        val file = File(dir, "card-styles.json")

        fun cleanUp() = dir.deleteRecursively().let {}
      }
    }
      .closeWith { cleanUp() }
      .asContextForEach {
        test("classic and home assistant come with the app") {
          val installed = CardStyleStore(file).installed.value
          assertEquals(emptySet(), installed)
          assertTrue(CardStyles.isInstalled("classic", installed))
          assertTrue(CardStyles.isInstalled("home-assistant", installed))
          assertFalse(CardStyles.isInstalled("console", installed))
        }

        test("an installed style is kept across restarts until removed") {
          CardStyleStore(file).add("console")
          assertEquals(setOf("console"), CardStyleStore(file).installed.value)
          CardStyleStore(file).remove("console")
          assertEquals(emptySet(), CardStyleStore(file).installed.value)
        }

        test("an updated install keeps the styles it draws with") {
          // No file yet: an install from before styles were installable.
          CardStyleStore(file).seed(setOf("classic", "lcd", "braun"))
          assertEquals(setOf("lcd", "braun"), CardStyleStore(file).installed.value)
        }

        test("seeding only happens once") {
          val store = CardStyleStore(file)
          store.seed(setOf("lcd"))
          store.remove("lcd")
          // A later start, now drawing in Nixie, doesn't install anything by seeding again.
          CardStyleStore(file).seed(setOf("nixie"))
          assertEquals(emptySet(), CardStyleStore(file).installed.value)
        }

        test("a new install starts with the built in styles only") {
          CardStyleStore(file).seed(setOf("classic"))
          assertEquals(emptySet(), CardStyleStore(file).installed.value)
          assertTrue(file.exists())
        }

        test("a style in use is the dashboards or a cards") {
          assertEquals(setOf("lcd", "nixie"), CardStyles.inUse("lcd", setOf("nixie")))
        }
      }
  }
