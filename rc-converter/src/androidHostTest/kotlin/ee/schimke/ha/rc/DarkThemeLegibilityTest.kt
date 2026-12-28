@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LocalHostPicksOptions
import ee.schimke.ha.rc.components.ProvideHaUberTheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** An entities card with a select on it, as the phone draws it, in the dark card styles. */
val DarkThemeLegibilityTest by testSuite {
  robolectricTestSuite<DarkThemeLegibilityTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h800dp-xhdpi"
      },
  )
}

internal class DarkThemeLegibilityTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
        val actions = mutableListOf<HaAction>()
        var theme by mutableStateOf(HaUberTheme.Minimalist)

        fun show() {
          compose.setContent {
            CompositionLocalProvider(
              LocalHaActionDispatcher provides HaActionDispatcher { actions += it },
            ) {
              Column(
                Modifier.testTag("cards")
                  .background(theme.palette(true).dashboardBackground)
                  .width(400.dp)
                  .padding(12.dp),
              ) {
                CachedCardPreview(
                  cacheKey = theme.id,
                  profile = androidXExperimentalWrap,
                  card = DarkThemeFixture.card,
                  snapshot = DarkThemeFixture.snapshot,
                ) {
                  ProvideCardRegistry(defaultRegistry()) {
                    ProvideHaUberTheme(theme, darkTheme = true) {
                      CompositionLocalProvider(LocalHostPicksOptions provides true) {
                        RenderChild(
                          DarkThemeFixture.card,
                          DarkThemeFixture.snapshot,
                          RemoteModifier.fillMaxWidth(),
                        )
                      }
                    }
                  }
                }
              }
            }
          }
          compose.waitForIdle()
        }

        fun frame(name: String): Bitmap {
          compose.waitForIdle()
          val bitmap = compose.onNodeWithTag("cards").captureToImage().asAndroidBitmap()
          System.getProperty("lovelaceRenderEvidence")?.let { path ->
            File(path, "$name.png")
              .also { it.parentFile?.mkdirs() }
              .outputStream()
              .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
          }
          return bitmap
        }
      }
    } asContextForEach
      {
        for (style in HaUberTheme.all) {
          test("no black text on a dark card: ${style.id}") {
            theme = style
            show()
            val bitmap = frame("dark-${style.id}")
            // The default text colour, which no dark palette uses for anything it draws on a card.
            var black = 0
            for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) {
              if (bitmap.getPixel(x, y) == android.graphics.Color.BLACK) black++
            }
            assertTrue(black < 20, "$black black pixels")
          }
        }

        test("a select is a row whose tap opens its details") {
          show()
          compose.onNodeWithText("Colour palette", useUnmergedTree = true).performClick()
          compose.waitForIdle()
          assertEquals(listOf<HaAction>(HaAction.MoreInfo("select.palette")), actions.toList())
        }
      }
  })

private object DarkThemeFixture {
  val card =
    CardConfig(
      "entities",
      json(
        """{"type":"entities","entities":[{"entity":"select.palette","name":"Colour palette"},{"entity":"number.speed","name":"Speed"},{"entity":"switch.reverse","name":"Reverse direction"},{"entity":"cover.blind","name":"Blind"},{"entity":"media_player.lounge","name":"Lounge"},{"entity":"vacuum.robot","name":"Robot"}]}""",
      ),
    )

  val snapshot =
    HaSnapshot(
      states =
        listOf(
            EntityState("select.palette", "Default", json("""{"options":["Default","Fire"]}""")),
            EntityState("number.speed", "128", json("{}")),
            EntityState("switch.reverse", "off", json("{}")),
            EntityState("cover.blind", "open", json("{}")),
            EntityState("media_player.lounge", "playing", json("{}")),
            EntityState("vacuum.robot", "cleaning", json("{}")),
          )
          .associateBy { it.entityId },
    )

  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
}
