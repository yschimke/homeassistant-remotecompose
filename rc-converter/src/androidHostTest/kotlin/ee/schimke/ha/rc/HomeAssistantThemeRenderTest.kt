@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideHaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.robolectric.RuntimeEnvironment

/** Same-document host updates must move the instrument, independently of its numeric text. */
val HomeAssistantThemeRenderTest by testSuite {
  robolectricTestSuite<HomeAssistantThemeRenderTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h800dp-mdpi"
      },
  )
}

internal class HomeAssistantThemeRenderTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        var dark by mutableStateOf(false)

        var theme by mutableStateOf(HaUberTheme.HomeAssistant)

        var value by mutableStateOf(20f)

        var target by mutableStateOf<Float?>(25f)

        var absentTemplate by mutableStateOf<CardTemplatePlayback?>(null)

        var captures = 0

        fun snapshot(thermostat: Boolean, setpoint: Float? = target): HaSnapshot {
          val id = if (thermostat) "climate.room" else "sensor.power"
          return HaSnapshot(
            states =
              mapOf(
                id to
                  EntityState(
                    id,
                    if (thermostat) "heat" else value.toString(),
                    buildJsonObject {
                      put("friendly_name", if (thermostat) "Lounge thermostat" else "Power draw")
                      if (thermostat) {
                        put("min_temp", 0)
                        put("max_temp", 100)
                        put("current_temperature", value)
                        setpoint?.let { put("temperature", it) }
                        put("temperature_unit", "°C")
                      } else {
                        put("unit_of_measurement", "W")
                      }
                    },
                  ),
              ),
          )
        }

        fun frame(name: String): Bitmap {
          compose.waitForIdle()
          val bitmap = compose.onNodeWithTag("card").captureToImage().asAndroidBitmap()
          assertTrue(bitmap.width <= 1800 && bitmap.height <= 1800)
          System.getProperty("lovelaceRenderEvidence")?.let { path ->
            File(path, "$name.png")
              .also { it.parentFile?.mkdirs() }
              .outputStream()
              .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
          }
          return bitmap
        }

        fun verifyInstrument(thermostat: Boolean) {
          val json =
            if (thermostat) {
              """{"type":"thermostat","entity":"climate.room"}"""
            } else {
              """{"type":"gauge","entity":"sensor.power","min":0,"max":100}"""
            }
          val card = Json.decodeFromString(CardConfig.serializer(), json)
          // The production template path supplies host-reproducible dial bindings. The raw
          // thermostat converter deliberately uses dataSignature/re-encoding instead of those named
          // fractions.
          val templates =
            listOf(HaUberTheme.Classic, HaUberTheme.HomeAssistant)
              .flatMap { style ->
                listOf(false, true).map { mode ->
                  val key =
                    assertNotNull(
                      CardDesignTemplates.keyFor(
                        card,
                        snapshot(thermostat),
                        ThemeStyle.TerrazzoHome,
                        mode,
                        cardStyle = style,
                      ),
                    )
                  val built = CardDesignTemplates.capture(RuntimeEnvironment.getApplication(), key)
                  captures++
                  (style.id to mode) to CardDesignTemplates.playback(card, built.bytes)
                }
              }
              .toMap()
          compose.setContent {
            val currentTheme = theme
            val currentDark = dark
            val currentSnapshot = snapshot(thermostat)
            val playback =
              (if (thermostat && target == null) absentTemplate else null)
                ?: templates.getValue(currentTheme.id to currentDark)
            Box(
              Modifier.width(360.dp)
                .background(currentTheme.palette(currentDark).dashboardBackground)
                .testTag("card"),
            ) {
              CachedCardPreview(
                cacheKey = playback,
                profile = androidXExperimentalWrap,
                card = card,
                snapshot = currentSnapshot,
                template = playback,
              ) {
                captures++
                ProvideHaUberTheme(currentTheme, currentDark) {
                  ProvideCardRegistry(defaultRegistry()) {
                    RenderChild(card, currentSnapshot, RemoteModifier.fillMaxWidth())
                  }
                }
              }
            }
          }
          for (mode in listOf(false, true)) {
            compose.runOnIdle {
              dark = mode
              theme = HaUberTheme.Classic
              value = 20f
              target = 25f
            }
            frame("ha-$thermostat-$mode-before-classic")
            compose.runOnIdle { theme = HaUberTheme.HomeAssistant }
            val low = frame("ha-$thermostat-$mode-after-low")
            val count = captures
            compose.runOnIdle { value = 80f }
            val high = frame("ha-$thermostat-$mode-after-high")
            assertEquals(count, captures, "Live readings must not recapture the document")
            assertEquals(low.width, high.width)
            assertEquals(low.height, high.height)
            // Top of each instrument excludes the central numeric text and all name/range labels.
            var changed = 0
            for (y in 16 until minOf(65, low.height)) for (x in 0 until low.width) {
              if (low.getPixel(x, y) != high.getPixel(x, y)) changed++
            }
            assertTrue(changed > 20, "The gauge arc / thermostat handle must move with host values")
            if (thermostat) {
              compose.runOnIdle { target = 85f }
              val moved = frame("ha-target-$mode-moved")
              assertEquals(count, captures, "A target-only update must not recapture")
              assertTrue(edgeChanges(high, moved) > 20, "The target handle must move independently")
              // Presence of a target is a structural property in the production template key.
              // Losing it selects a new document (also removing its stepper actions), rather than
              // leaving a stale handle or attempting a named update to a document with a different
              // structure.
              val presentKey =
                CardDesignTemplates.keyFor(
                  card,
                  snapshot(true),
                  ThemeStyle.TerrazzoHome,
                  mode,
                  cardStyle = HaUberTheme.HomeAssistant,
                )
              val absentKey =
                assertNotNull(
                  CardDesignTemplates.keyFor(
                    card,
                    snapshot(true, setpoint = null),
                    ThemeStyle.TerrazzoHome,
                    mode,
                    cardStyle = HaUberTheme.HomeAssistant,
                  ),
                )
              assertNotEquals(presentKey, absentKey)
              val absentDocument =
                CardDesignTemplates.capture(RuntimeEnvironment.getApplication(), absentKey)
              captures++
              compose.runOnIdle {
                absentTemplate = CardDesignTemplates.playback(card, absentDocument.bytes)
                target = null
              }
              val absent = frame("ha-target-$mode-absent")
              assertEquals(
                count + 1,
                captures,
                "Target removal must select exactly one new template",
              )
              assertTrue(edgeChanges(moved, absent) > 20, "A missing target must hide its handle")
            }
          }
        }
      }
    } asContextForEach
      {
        test("gauge keeps its live arc in both modes") { verifyInstrument(thermostat = false) }

        test("thermostat keeps its live dial and target in both modes") {
          verifyInstrument(thermostat = true)
        }
      }
  })

/** Excludes central readings and labels, so changed text cannot hide a frozen target handle. */
private fun edgeChanges(a: Bitmap, b: Bitmap): Int {
  var changed = 0
  for (y in 60 until minOf(190, a.height, b.height)) for (x in 0 until a.width) {
    if ((x < 130 || x >= 230) && a.getPixel(x, y) != b.getPixel(x, y)) changed++
  }
  return changed
}
