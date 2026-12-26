@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.*
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.*

/** Pushes values through the real host into the SAME document; no text can mask a frozen meter. */
val CommunityFamilyLiveRenderTest by testSuite {
  robolectricTestSuite<CommunityFamilyLiveRenderTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h800dp-mdpi"
      },
  )
}

internal class CommunityFamilyLiveRenderTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        var theme by mutableStateOf(HaUberTheme.Mushroom)

        var dark by mutableStateOf(false)

        var level by mutableStateOf(10f)

        var captures = 0

        fun snapshot() =
          HaSnapshot(
            states =
              kinds.indices.associate { i ->
                val id = "sensor.value$i"
                id to
                  EntityState(
                    id,
                    level.toString(),
                    buildJsonObject { put("unit_of_measurement", "%") },
                  )
              },
          )

        fun frame(name: String): Bitmap {
          compose.waitForIdle()
          val image = compose.onNodeWithTag("meters").captureToImage().asAndroidBitmap()
          assertTrue(image.width <= 1800 && image.height <= 1800)
          System.getProperty("lovelaceRenderEvidence")?.let {
            File(it, "$name.png")
              .also { f -> f.parentFile?.mkdirs() }
              .outputStream()
              .use { stream -> image.compress(Bitmap.CompressFormat.PNG, 100, stream) }
          }
          return image
        }
      }
    } asContextForEach
      {
        test("all four meter kinds and switches move without recapture in both modes") {
          compose.setContent {
            val currentTheme = theme
            val currentDark = dark
            val key = "community-live-${currentTheme.id}-$currentDark"
            // A frozen clock captures in place: a theme's new document is the frame waited on, not
            // a background capture that could land after `captures` is read.
            CompositionLocalProvider(LocalHaClock provides FixedHaClock(java.time.Instant.EPOCH)) {
              Box(Modifier.width(320.dp).testTag("meters")) {
                CachedCardPreview(
                  cacheKey = key,
                  profile = androidXExperimentalWrap,
                  card = card,
                  snapshot = snapshot(),
                ) {
                  captures++
                  ProvideHaUberTheme(currentTheme, currentDark) {
                    RemoteColumn {
                      RemoteRow {
                        kinds.forEachIndexed { index, kind ->
                          RemoteHaMeasurement(
                            HaReading.live(
                              "sensor.value$index",
                              "Reading",
                              "10 %",
                              10f,
                              "%",
                              kind,
                              min = 0.0,
                              max = 100.0,
                            ),
                            HaPresentation.Glyph,
                            RemoteModifier.size(80.rdp, 100.rdp),
                          )
                        }
                      }
                      RemoteHaToggleSwitchByProgress(
                        LiveValues.numericState("sensor.value3", 10f) / 100f.rf,
                        currentRemoteHaTheme().linkText,
                        currentRemoteHaTheme().divider,
                      )
                    }
                  }
                }
              }
            }
          }
          assertEquals(10, families.count { it.extends == null }, "community families")
          assertEquals(HaUberTheme.kits, families.filter { it.extends != null })
          for (family in families) for (mode in listOf(false, true)) {
            compose.runOnIdle {
              theme = family
              dark = mode
              level = 0f
            }
            val low = frame("${family.id}-$mode-low")
            val captured = captures
            compose.runOnIdle { level = 100f }
            val high = frame("${family.id}-$mode-high")
            assertEquals(captured, captures, "${family.id} must update without re-encode")
            for (i in kinds.indices) {
              var changed = 0
              for (y in 0 until minOf(100, low.height)) for (x in i * 80 until (i + 1) * 80) {
                if (low.getPixel(x, y) != high.getPixel(x, y)) changed++
              }
              assertTrue(changed > 5, "${family.id}/$mode ${kinds[i]} moves independently of text")
            }
            var switchChanges = 0
            for (y in 100 until low.height) for (x in 0 until minOf(40, low.width)) {
              if (low.getPixel(x, y) != high.getPixel(x, y)) switchChanges++
            }
            assertTrue(switchChanges > 5, "${family.id}/$mode switch thumb follows live progress")
          }
        }

        test("launcher bakes every family with concrete readings and actions") {
          val context = org.robolectric.RuntimeEnvironment.getApplication()
          val registry = ee.schimke.ha.rc.cards.defaultRegistry()
          val measurements =
            listOf(
              Triple("temperature", "°C", -10f to 40f),
              Triple("battery", "%", 0f to 100f),
              Triple("humidity", "%", 0f to 100f),
              Triple("", "%", 0f to 100f),
            )
          for (family in families) for (mode in listOf(false, true)) {
            val look = LauncherLook(family, ThemeStyle.TerrazzoHome)
            for ((device, unit, range) in measurements) {
              val id = "sensor.reading"
              val config =
                CardConfig(
                  "sensor",
                  buildJsonObject {
                    put("type", "sensor")
                    put("entity", id)
                  },
                )
              fun bake(value: Float): LauncherDesigns.Baked {
                val snapshot =
                  HaSnapshot(
                    states =
                      mapOf(
                        id to
                          EntityState(
                            id,
                            value.toString(),
                            buildJsonObject {
                              put("friendly_name", "Reading")
                              put("unit_of_measurement", unit)
                              put("device_class", device)
                            },
                          ),
                      ),
                  )
                val baked =
                  kotlin.test.assertNotNull(
                    LauncherDesigns.render(
                      context,
                      config,
                      snapshot,
                      96,
                      96,
                      160,
                      dark = mode,
                      systemTheme = false,
                      registry = registry,
                      look = look,
                    ),
                    "${family.id}/$device bakes",
                  )
                val decoded =
                  ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec.decode(
                    baked.bytes,
                    ee.schimke.composeai.rcplayer.protocol.RcWireLimits(),
                  )
                assertTrue(
                  decoded.namedVariables.none {
                    it.name.endsWith(".state") || it.name.endsWith(".numeric_state")
                  },
                  "widget readings must be constants",
                )
                val operations = arrayListOf<androidx.compose.remote.core.Operation>()
                androidx.compose.remote.core.RemoteComposeBuffer.fromInputStream(
                    platformWidgetDocument(baked.bytes).inputStream(),
                  )
                  .inflateFromBuffer(operations)
                assertTrue(
                  operations.none { it is androidx.compose.remote.core.operations.ColorExpression },
                  "${family.id}/$device widget colours must fold for the platform player: " +
                    operations
                      .filterIsInstance<androidx.compose.remote.core.operations.ColorExpression>()
                      .joinToString(),
                )
                return baked
              }
              val low = bake(range.first)
              val high = bake(range.second)
              assertTrue(
                !low.bytes.contentEquals(high.bytes),
                "${family.id}/$device rebakes changed values",
              )
            }
            val id = "light.kitchen"
            val config =
              CardConfig(
                "button",
                buildJsonObject {
                  put("type", "button")
                  put("entity", id)
                },
              )
            val snapshot =
              HaSnapshot(
                states =
                  mapOf(
                    id to
                      EntityState(id, "on", buildJsonObject { put("friendly_name", "Kitchen") }),
                  ),
              )
            val baked =
              kotlin.test.assertNotNull(
                LauncherDesigns.render(
                  context,
                  config,
                  snapshot,
                  96,
                  96,
                  160,
                  dark = mode,
                  systemTheme = false,
                  registry = registry,
                  look = look,
                ),
              )
            // The surface's open-app tap aside, every tap is the card's own.
            val cardActions = baked.actions.values - WidgetOpenApp
            assertTrue(cardActions.isNotEmpty())
            cardActions.forEach { assertEquals(defaultTapActionFor(id), it) }
          }
        }
      }
  })

/**
 * The community families and the theme kits (docs/architecture/theme-kits.md): every style with a
 * description.
 */
private val families by lazy { HaUberTheme.all.filter { it.description.isNotEmpty() } }

private val kinds by lazy {
  listOf(
    HaMeasureKind.Temperature,
    HaMeasureKind.Battery,
    HaMeasureKind.Humidity,
    HaMeasureKind.Percentage,
  )
}

private val card by lazy {
  CardConfig(
    "entities",
    buildJsonObject {
      put("type", "entities")
      put("entities", JsonArray(kinds.indices.map { JsonPrimitive("sensor.value$it") }))
    },
  )
}
