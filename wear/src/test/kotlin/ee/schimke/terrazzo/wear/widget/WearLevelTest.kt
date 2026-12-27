package ee.schimke.terrazzo.wear.widget

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.glance.wear.core.ContainerInfo
import androidx.glance.wear.core.WearWidgetParams
import androidx.glance.wear.core.WidgetInstanceId
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.compose.rememberRcNamedValues
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.HaRcComposePlayer
import ee.schimke.ha.rc.LauncherDesigns
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.converterFor
import ee.schimke.ha.rc.wear.WearWidgetFrame
import ee.schimke.ha.rc.wear.wearDesignProperties
import ee.schimke.ha.rc.wear.wearDesignTemplate
import ee.schimke.ha.rc.wear.wearLevel
import ee.schimke.terrazzo.wear.ui.terrazzoWearColorScheme
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.robolectric.RuntimeEnvironment

/**
 * A battery card's Wear container is a level that keeps up with Home Assistant
 * (`live-card-updates.md`): a widget bakes the current reading, the Wear app moves it on a pushed
 * value without a new document, and a reading that isn't a number shows none.
 */
val WearLevelTest by testSuite {
  robolectricTestSuite<WearLevelTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearLevelTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val registry = defaultRegistry()

        val design = CardDesignTemplates.designCard(card, snapshot("50"), registry)

        val input =
          registry.converterFor(design.type)!!.let { converter ->
            converter.wearDesignTemplate(converter.wearDesignProperties(design, snapshot("50"))!!)!!
          }

        fun template(style: HaUberTheme): ByteArray = runBlocking {
          WearWidgetTemplate.capture(context, style, wearLevel(input.card, input.snapshot)) {
            SlotContent(registry, colors, input.card, input.snapshot, template = true, style)
          }
        }

        /** [style]'s widget for the card in [state], as the watch bakes it. */
        fun widget(style: HaUberTheme, state: String): ByteArray {
          val widget =
            runBlocking { WearWidgetTemplate.instantiate(context, template(style), params) }!!
          val playback = CardDesignTemplates.playback(design, widget.rcDocument, registry)
          return assertNotNull(
            LauncherDesigns.bakeValues(widget.rcDocument, playback, snapshot(state)),
          )
        }

        var bytes by mutableStateOf(ByteArray(0))

        var values: MutableMap<String, RcNamedValue>? = null

        fun play() {
          compose.setContent {
            val named = rememberRcNamedValues()
            values = named
            Box(Modifier.size(200.dp, 112.dp).testTag("widget")) {
              key(bytes) {
                if (bytes.isNotEmpty()) {
                  HaRcComposePlayer(
                    documentBytes = bytes,
                    modifier = Modifier.size(200.dp, 112.dp),
                    namedValues = named,
                    onIncomplete = { error("must play: $it") },
                  )
                }
              }
            }
          }
        }

        fun shot(): ImageBitmap {
          compose.waitForIdle()
          compose.mainClock.advanceTimeBy(2_000)
          compose.waitForIdle()
          return compose.onNodeWithTag("widget").captureToImage()
        }
      }
    } asContextForEach
      {
        test("a widget bakes the current reading") {
          play()
          for (style in listOf(ring, fill, segments)) {
            bytes = widget(style, "20")
            val low = shot()
            bytes = widget(style, "90")
            val high = shot()
            // The card's own "20 %" / "90 %" text differs too: the level is most of the difference.
            assertTrue(differing(low, high) > 1_500, "${style.id}: the level follows the reading")
          }
        }

        test("a reading that is not a number shows none") {
          play()
          for (style in listOf(ring, fill, segments)) {
            bytes = widget(style, "0")
            val empty = shot()
            bytes = widget(style, "unavailable")
            val unavailable = shot()
            // Only the state text differs ("0 %" against "Unavailable"), which is right of the
            // icon.
            assertTrue(
              differing(empty, unavailable) { x, y -> x < 60 || y !in 20..104 } < 50,
              "${style.id}: an unavailable reading draws no level",
            )
          }
        }

        test("a card whose shape lacks the unit is still a level") {
          // A percentage sensor with no device_class: the unit alone makes it a level, and neither
          // an entity card's nor a gauge's design properties keep the unit.
          val cpu =
            HaSnapshot(
              states =
                mapOf(
                  "sensor.cpu" to
                    EntityState(
                      "sensor.cpu",
                      "37",
                      buildJsonObject {
                        put("friendly_name", "CPU")
                        put("unit_of_measurement", "%")
                      },
                    ),
                ),
            )
          for (type in listOf("entity", "gauge", "tile")) {
            val config =
              CardConfig(
                type = type,
                raw =
                  buildJsonObject {
                    put("type", type)
                    put("entity", "sensor.cpu")
                  },
              )
            assertNotNull(wearLevel(config, cpu), "$type: the card is a level")
            val shown = CardDesignTemplates.designCard(config, cpu, registry)
            val converter = registry.converterFor(shown.type)!!
            val properties =
              assertNotNull(converter.wearDesignProperties(shown, cpu), "$type properties")
            val template = assertNotNull(converter.wearDesignTemplate(properties), type)
            assertNotNull(wearLevel(template.card, template.snapshot), "$type: so is its template")
          }
        }

        test("the wear app moves the level on a pushed reading") {
          val app =
            assertNotNull(WearWidgetTemplate.forApp(template(ring), WearWidgetFrame.DEFAULT_LARGE))
          val playback = CardDesignTemplates.playback(design, app, registry)
          fun push(state: String) {
            val bindings = playback.bindings(snapshot(state), ee.schimke.ha.rc.SystemHaClock)
            compose.runOnIdle {
              bindings.floats.forEach { (name, v) -> values!![name] = RcNamedValue.FloatValue(v) }
              bindings.strings.forEach { (name, v) -> values!![name] = RcNamedValue.Text(v) }
            }
          }
          play()
          bytes = app
          push("20")
          val low = shot()
          val document = bytes
          push("90")
          val high = shot()
          assertTrue(document === bytes, "the same document plays")
          assertTrue(differing(low, high) > 1_500, "the pushed reading moves the level")
          push("20")
          assertTrue(differing(low, shot()) * 100 < 200 * 112, "and back")
        }
      }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private val colors by lazy { wearWidgetColors(terrazzoWearColorScheme(ThemeStyle.entries.first())) }

private val params by lazy {
  WearWidgetParams(
    instanceId = WidgetInstanceId("widgets", 1),
    containerType = ContainerInfo.CONTAINER_TYPE_LARGE,
    widthDp = 200f,
    heightDp = 112f,
    horizontalPaddingDp = 8f,
    verticalPaddingDp = 8f,
    cornerRadiusDp = 26f,
  )
}

private val card by lazy {
  CardConfig(
    type = "tile",
    raw =
      buildJsonObject {
        put("type", "tile")
        put("entity", "sensor.phone_battery")
      },
  )
}

private fun snapshot(state: String) =
  HaSnapshot(
    states =
      mapOf(
        "sensor.phone_battery" to
          EntityState(
            "sensor.phone_battery",
            state,
            buildJsonObject {
              put("friendly_name", "Phone")
              put("device_class", "battery")
              put("unit_of_measurement", "%")
            },
          ),
      ),
  )

/** How many pixels differ between [a] and [b], of those [counted]. */
private fun differing(
  a: ImageBitmap,
  b: ImageBitmap,
  counted: (x: Int, y: Int) -> Boolean = { _, _ -> true },
): Int {
  val pa = a.toPixelMap()
  val pb = b.toPixelMap()
  var count = 0
  for (y in 0 until pa.height) {
    for (x in 0 until pa.width) if (counted(x, y) && pa[x, y] != pb[x, y]) count++
  }
  return count
}

private val ring by lazy { HaUberTheme.HomeAssistant }

private val fill by lazy { HaUberTheme.Obsidian }

private val segments by lazy { HaUberTheme.Lcd }
