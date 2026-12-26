package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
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
import ee.schimke.ha.rc.components.ProvideHaTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.haThemeFor
import kotlin.test.assertEquals
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A battery tile's icon takes Home Assistant's colour for the level, live in one document. */
val BatteryTileColorTest by testSuite {
  robolectricTestSuite<BatteryTileColorTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h900dp-mdpi"
      },
  )
}

internal class BatteryTileColorTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        test("a battery tile goes from green to orange to red as it empties") {
          val snapshot = mutableStateOf(battery("90"))
          var encodes = 0
          compose.setContent {
            CompositionLocalProvider(LocalCardDocumentCache provides InMemoryCardDocumentCache()) {
              Box(Modifier.width(381.dp).testTag("card")) {
                CachedCardPreview(
                  cacheKey = "battery",
                  profile = androidXExperimentalWrap,
                  card = Tile,
                  snapshot = snapshot.value,
                ) {
                  encodes++
                  ProvideCardRegistry(defaultRegistry()) {
                    ProvideHaTheme(haThemeFor(ThemeStyle.Material3, false)) {
                      RenderChild(Tile, battery("90"), RemoteModifier.fillMaxWidth())
                    }
                  }
                }
              }
            }
          }
          fun ink(level: String): String {
            compose.runOnIdle { snapshot.value = battery(level) }
            compose.waitForIdle()
            return compose.onNodeWithTag("card").captureToImage().asAndroidBitmap().ink()
          }
          compose.waitForIdle()
          val encoded = encodes
          assertEquals(
            listOf("green", "green", "orange", "orange", "red", "red"),
            listOf("90", "70", "69", "21", "20", "12").map(::ink),
          )
          assertEquals(encoded, encodes, "the level recolours the icon with no re-encode")
        }
      }
  })

private const val SENSOR = "sensor.remote_battery"

private val Tile =
  CardConfig(
    "tile",
    buildJsonObject {
      put("type", "tile")
      put("entity", SENSOR)
    },
  )

private fun battery(level: String) =
  HaSnapshot(
    mapOf(
      SENSOR to
        EntityState(
          SENSOR,
          level,
          buildJsonObject {
            put("friendly_name", "Remote")
            put("device_class", "battery")
            put("unit_of_measurement", "%")
          },
        ),
    ),
  )

/** Which of the three battery colours the most saturated pixels are. */
private fun Bitmap.ink(): String {
  val hsv = FloatArray(3)
  val counts = mutableMapOf<String, Int>()
  for (y in 0 until height) for (x in 0 until width) {
    android.graphics.Color.colorToHSV(getPixel(x, y), hsv)
    if (hsv[1] < 0.5f || hsv[2] < 0.5f) continue
    val name =
      when (hsv[0]) {
        in 100f..150f -> "green"
        in 25f..50f -> "orange"
        in 0f..15f -> "red"
        else -> continue
      }
    counts[name] = (counts[name] ?: 0) + 1
  }
  return counts.maxByOrNull { it.value }?.key ?: "none"
}
