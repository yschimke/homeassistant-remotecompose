@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideHaUberTheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The mark some styles draw at a note's left edge stays clear of its text, on a wall panel or a
 * plain monitor (a pixel a dp) as on a phone. With `-PlovelaceRenderEvidence=<dir>` the notes are
 * drawn there.
 */
val MarkdownMarkTest by testSuite {
  for (density in listOf("mdpi", "420dpi")) {
    robolectricTestSuite<MarkdownMarkTestContent>(
      density,
      testConfig =
        TestConfig.robolectric {
          sdk = 35
          qualifiers = "w420dp-h800dp-$density"
        },
    )
  }
}

internal class MarkdownMarkTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        for (style in HaUberTheme.all.filter { it.id in MarkedStyles.ids }) {
          test(style.id) {
            val card =
              CardConfig(
                "markdown",
                buildJsonObject {
                  put("type", "markdown")
                  put("content", "Bins tomorrow: blue, green")
                },
              )
            var density = 0f
            compose.setContent {
              density = androidx.compose.ui.platform.LocalDensity.current.density
              Box(
                Modifier.testTag("note")
                  .background(style.palette(true).dashboardBackground)
                  .width(300.dp),
              ) {
                CachedCardPreview(
                  cacheKey = "mark-${style.id}",
                  profile = androidXExperimentalWrap,
                  card = card,
                  snapshot = HaSnapshot(),
                ) {
                  ProvideCardRegistry(defaultRegistry()) {
                    ProvideHaUberTheme(style, darkTheme = true) {
                      RenderChild(card, HaSnapshot(), RemoteModifier.fillMaxWidth())
                    }
                  }
                }
              }
            }
            compose.waitForIdle()
            val note = compose.onNodeWithTag("note").captureToImage().asAndroidBitmap()
            System.getProperty("lovelaceRenderEvidence")?.let { path ->
              File(path, "mark-${style.id}-$density.png")
                .also { it.parentFile?.mkdirs() }
                .outputStream()
                .use { note.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            // The middle half of the note's height, clear of its corners. The text starts at 24 dp.
            fun colours(fromDp: Float, toDp: Float): Set<Int> = buildSet {
              for (x in (fromDp * density).toInt()..(toDp * density).toInt()) {
                for (y in note.height / 4..note.height * 3 / 4) add(note.getPixel(x, y))
              }
            }
            assertTrue(colours(5f, 16f).size > 1, "the mark is missing")
            assertEquals(1, colours(17f, 22f).size, "the mark reaches the text")
          }
        }
      }
  })

/** Ids only, read while the tests are registered. */
private object MarkedStyles {
  val ids = setOf("braun", "mushroom", "noctis")
}
