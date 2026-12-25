package ee.schimke.ha.rc.components

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val LauncherIconsTest by testSuite {
  test("material styles keep the default themed icon") {
    materialStyles.forEach { assertEquals(LauncherIcons.DEFAULT, LauncherIcons.keyFor(it)) }
  }

  test("every other design has its own icon") {
    // Theme kits keep the default icon until one is drawn for them.
    HaUberTheme.kits.forEach { assertEquals(LauncherIcons.DEFAULT, LauncherIcons.keyFor(it.id)) }
    val own = HaUberTheme.bespoke.map { it.id }.filter { it !in materialStyles }
    own.forEach { assertEquals(it, LauncherIcons.keyFor(it)) }
    assertEquals(own.toSet(), LauncherIcons.designIcons)
    LauncherIcons.designIcons.forEach { key ->
      assertTrue(
        File("src/androidMain/res/mipmap-anydpi-v26/ic_launcher_$key.xml").exists(),
        "no icon for $key",
      )
    }
  }

  testSuite("every launcher has an alias per icon") {
    for (manifest in
      listOf("../app/src/main/AndroidManifest.xml", "../wear/src/main/AndroidManifest.xml")) {
      test(manifest) {
        val text = File(manifest).readText()
        (LauncherIcons.designIcons + LauncherIcons.DEFAULT).forEach { key ->
          assertTrue(".launcher.$key\"" in text, "$manifest has no activity-alias for $key")
        }
      }
    }
  }
}

private val materialStyles =
  setOf(HaUberTheme.Classic.id, HaUberTheme.HomeAssistant.id, HaUberTheme.Expressive.id)
