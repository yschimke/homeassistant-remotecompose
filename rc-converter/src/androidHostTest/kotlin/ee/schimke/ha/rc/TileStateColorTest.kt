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
import androidx.compose.ui.test.junit4.ComposeContentTestRule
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
import ee.schimke.ha.rc.components.ProvideHaTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.haThemeFor
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A tile's icon takes Home Assistant's colour for the battery level or alarm state, live. */
val TileStateColorTest by testSuite {
  robolectricTestSuite<TileStateColorTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h900dp-mdpi"
      },
  )
}

internal class TileStateColorTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        test("a battery tile goes from green to orange to red as it empties") {
          val tile = LiveTile(compose, Battery, battery("90"))
          val encoded = tile.encodes
          assertEquals(
            listOf("green", "green", "orange", "orange", "red", "red"),
            listOf("90", "70", "69", "21", "20", "12").map { tile.ink(battery(it)) },
          )
          assertEquals(encoded, tile.encodes, "the level recolours the icon with no re-encode")
        }

        for (designed in listOf(false, true)) {
          val by = if (designed) "its design" else "the converter"
          test("an alarm tile drawn by $by is green armed, orange between and red triggered") {
            val template =
              if (!designed) null
              else {
                val key =
                  assertNotNull(
                    CardDesignTemplates.keyFor(
                      Alarm,
                      alarm("armed_away"),
                      ThemeStyle.Material3,
                      dark = false,
                      cardStyle = HaUberTheme.HomeAssistant,
                    ),
                  )
                val context = org.robolectric.RuntimeEnvironment.getApplication()
                CardDesignTemplates.playback(
                  Alarm,
                  CardDesignLibrary.template(context, key),
                  defaultRegistry(),
                )
              }
            val tile = LiveTile(compose, Alarm, alarm("armed_away"), template)
            val expected =
              mapOf(
                "armed_away" to "green",
                "triggered" to "red",
                "pending" to "orange",
                "armed_home" to "green",
                "disarming" to "orange",
                "disarmed" to "none",
                "arming" to "orange",
                "armed_night" to "green",
              )
            assertEquals(expected, expected.mapValues { (state) -> tile.ink(alarm(state)) })
          }
        }
      }
  })

/** [card] in one player, drawn from [first] or [template], that takes each later snapshot. */
private class LiveTile(
  private val compose: ComposeContentTestRule,
  card: CardConfig,
  first: HaSnapshot,
  template: CardTemplatePlayback? = null,
) {
  private val snapshot = mutableStateOf(first)
  var encodes = 0
    private set

  init {
    compose.setContent {
      CompositionLocalProvider(LocalCardDocumentCache provides InMemoryCardDocumentCache()) {
        Box(Modifier.width(381.dp).testTag("card")) {
          CachedCardPreview(
            cacheKey = "tile",
            profile = androidXExperimentalWrap,
            card = card,
            snapshot = snapshot.value,
            template = template,
          ) {
            encodes++
            ProvideCardRegistry(defaultRegistry()) {
              ProvideHaTheme(haThemeFor(ThemeStyle.Material3, false)) {
                RenderChild(card, first, RemoteModifier.fillMaxWidth())
              }
            }
          }
        }
      }
    }
    compose.waitForIdle()
  }

  fun ink(next: HaSnapshot): String {
    compose.runOnIdle { snapshot.value = next }
    compose.waitForIdle()
    return compose.onNodeWithTag("card").captureToImage().asAndroidBitmap().ink()
  }
}

private const val SENSOR = "sensor.remote_battery"

private val Battery =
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

private const val PANEL = "alarm_control_panel.home"

private val Alarm =
  CardConfig(
    "tile",
    buildJsonObject {
      put("type", "tile")
      put("entity", PANEL)
    },
  )

private fun alarm(state: String) =
  HaSnapshot(
    mapOf(PANEL to EntityState(PANEL, state, buildJsonObject { put("friendly_name", "Alarm") })),
  )

/** Which of the three state colours the most saturated pixels are. */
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
