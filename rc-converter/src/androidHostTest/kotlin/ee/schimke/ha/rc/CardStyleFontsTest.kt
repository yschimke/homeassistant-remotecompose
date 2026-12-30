@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import ee.schimke.composeai.rcplayer.compose.rcDownloadableFontRequests
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideHaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Each card style's Google font: a card on the phone names it for the player to download, and a
 * launcher widget, which can't, keeps the device's face. With `-PlovelaceRenderEvidence=<dir>` the
 * cards are drawn there, in the fonts `composeai.fonts.cacheDir` holds.
 */
val CardStyleFontsTest by testSuite {
  robolectricTestSuite<CardStyleFontsTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h1000dp-xhdpi"
      },
  )
}

internal class CardStyleFontsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        for (style in HaUberTheme.all) {
          test("on the phone: ${style.id}") {
            val dark = style.light == null
            val documents = mutableListOf<ByteArray>()
            compose.setContent {
              Column(
                Modifier.testTag("cards")
                  .background(style.palette(dark).dashboardBackground)
                  .width(360.dp)
                  .padding(10.dp),
              ) {
                for (card in CardStyleFontsFixture.cards) {
                  Box(Modifier.padding(bottom = 8.dp)) {
                    CachedCardPreview(
                      cacheKey = "${style.id}-${card.type}",
                      profile = androidXExperimentalWrap,
                      card = card,
                      snapshot = CardStyleFontsFixture.snapshot,
                      onDocument = { documents += it },
                    ) {
                      ProvideCardRegistry(defaultRegistry()) {
                        ProvideHaUberTheme(style, darkTheme = dark) {
                          RenderChild(
                            card,
                            CardStyleFontsFixture.snapshot,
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
            assertEquals(CardStyleFontsFixture.cards.size, documents.size)
            for (bytes in documents) assertEquals(emptyList(), decodeForComposePlayer(bytes).issues)
            // A style with a heading font of its own (Rugged Digital) names no other in a heading.
            val fonts = documents.map { rcDownloadableFontRequests(it).map { font -> font.family } }
            val expected = listOfNotNull(style.googleFont)
            assertEquals(
              CardStyleFontsFixture.cards.map {
                if (it.type == "heading" && style.headingFont != null) emptyList() else expected
              },
              fonts,
            )
            // The same documents where fonts can't be downloaded: a widget made from a design, or
            // another app's embedded card.
            val device = documents.map { RcDocumentCodec.decode(inDeviceFonts(it)) }
            assertEquals(emptyList(), device.flatMap { rcDownloadableFontRequests(it) })
            System.getProperty("lovelaceRenderEvidence")?.let { path ->
              val bitmap = compose.onNodeWithTag("cards").captureToImage().asAndroidBitmap()
              File(path, "font-${style.id}.png")
                .also { it.parentFile?.mkdirs() }
                .outputStream()
                .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
          }

          test("on the launcher: ${style.id}") {
            val baked =
              assertNotNull(
                LauncherDesigns.render(
                  org.robolectric.RuntimeEnvironment.getApplication(),
                  CardStyleFontsFixture.cards[1],
                  CardStyleFontsFixture.snapshot,
                  200,
                  96,
                  320,
                  dark = style.light == null,
                  systemTheme = false,
                  registry = defaultRegistry(),
                  look = LauncherLook(style, ThemeStyle.TerrazzoHome),
                ),
              )
            assertEquals(emptyList(), rcDownloadableFontRequests(baked.bytes))
          }
        }
      }
  })

private object CardStyleFontsFixture {
  private fun card(type: String, text: String) = CardConfig(type, json(text))

  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  val cards =
    listOf(
      card("heading", """{"type":"heading","heading":"Living room","icon":"mdi:sofa"}"""),
      card("tile", """{"type":"tile","entity":"light.lamp","name":"Reading lamp"}"""),
      card(
        "entities",
        """{"type":"entities","title":"Energy today","entities":[{"entity":"sensor.solar","name":"Solar"},{"entity":"sensor.grid","name":"Grid import"}]}""",
      ),
      card("gauge", """{"type":"gauge","entity":"sensor.humidity","name":"Humidity"}"""),
      card("markdown", """{"type":"markdown","title":"Tonight","content":"Bins go out."}"""),
    )

  val snapshot =
    HaSnapshot(
      states =
        listOf(
            EntityState("light.lamp", "on", json("""{"brightness":166}""")),
            EntityState("sensor.solar", "11.71", json("""{"unit_of_measurement":"kWh"}""")),
            EntityState("sensor.grid", "4.08", json("""{"unit_of_measurement":"kWh"}""")),
            EntityState("sensor.humidity", "47", json("""{"unit_of_measurement":"%"}""")),
          )
          .associateBy { it.entityId },
    )
}
