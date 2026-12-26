package ee.schimke.ha.rc

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import java.io.File
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A card about one unavailable entity shows it the way its uber theme does, the same for every card
 * type: the content faded and the theme's label over it ("Unavailable", Braun's quiet
 * "unavailable", the LCD's "----"). An available entity's card has no label. Each theme's sheet is
 * saved to `build/unavailable-frame/` for review.
 */
val UnavailableFrameCaptureTest by testSuite {
  robolectricTestSuite<UnavailableFrameCaptureTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w800dp-h1400dp-mdpi"
      },
  )
}

internal class UnavailableFrameCaptureTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        fun renderSheet(theme: HaUberTheme, dark: Boolean, name: String) {
          val registry = defaultRegistry()
          val cards = unavailableCards + card("tile", "light.hall")
          compose.setContent {
            Column(
              Modifier.background(if (dark) Color.Black else Color(0xFFEEEEEE))
                .padding(8.dp)
                .testTag("sheet"),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              cards.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  row.forEach { c ->
                    Box(Modifier.width(240.dp)) {
                      CachedCardPreview(
                        cacheKey = "unavailable-$name-${c.type}-${c.raw}",
                        profile = androidXExperimentalWrap,
                        card = c,
                        snapshot = snapshot,
                      ) {
                        ProvideCardRegistry(registry) {
                          ProvideHaUberTheme(theme, dark) {
                            RenderChild(c, snapshot, RemoteModifier.fillMaxWidth())
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
          }
          compose.waitForIdle()
          val image = compose.onNodeWithTag("sheet").captureToImage()
          val dir = File("build/unavailable-frame").also { it.mkdirs() }
          dir.resolve("$name.png").outputStream().use {
            image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
          }
        }

        fun assertLabel(theme: HaUberTheme, label: String) {
          renderSheet(theme, dark = false, theme.id)
          assertEquals(
            unavailableCards.size,
            compose.onAllNodesWithText(label).fetchSemanticsNodes().size,
            "one \"$label\" per unavailable card, none on the available tile",
          )
        }
      }
    } asContextForEach
      {
        /** Said once by each: the card's own state text, or the stamp on one that has none. */
        test("classic labels each unavailable card") {
          renderSheet(HaUberTheme.Classic, dark = false, "classic")
          val labels = compose.onAllNodesWithText("Unavailable").fetchSemanticsNodes().size
          assertEquals(unavailableCards.size, labels)
        }

        /** The tile's own second line says it, so a stamp would only hide which device it is. */
        test("classic leaves a tile that says it unstamped") {
          val registry = defaultRegistry()
          val tile = card("tile", "light.porch")
          compose.setContent {
            Box(Modifier.width(180.dp)) {
              CachedCardPreview(
                cacheKey = "unavailable-tile",
                profile = androidXExperimentalWrap,
                card = tile,
                snapshot = snapshot,
              ) {
                ProvideCardRegistry(registry) {
                  ProvideHaUberTheme(HaUberTheme.Classic, false) {
                    RenderChild(tile, snapshot, RemoteModifier.fillMaxWidth())
                  }
                }
              }
            }
          }
          compose.waitForIdle()
          assertEquals(1, compose.onAllNodesWithText("Unavailable").fetchSemanticsNodes().size)
          assertEquals(1, compose.onAllNodesWithText("Porch").fetchSemanticsNodes().size)
        }

        test("braun uses its own label") { assertLabel(HaUberTheme.Braun, "unavailable") }

        test("lcd shows dashes") { assertLabel(HaUberTheme.Lcd, "----") }

        /**
         * A stack has no entity of its own, so each child shows its own entity's unavailability.
         */
        test("a stacks unavailable child is framed") {
          val stack =
            CardConfig(
              "vertical-stack",
              buildJsonObject {
                put("type", "vertical-stack")
                put(
                  "cards",
                  kotlinx.serialization.json.JsonArray(
                    listOf(card("tile", "light.porch").raw, card("tile", "light.hall").raw),
                  ),
                )
              },
            )
          val registry = defaultRegistry()
          compose.setContent {
            Box(Modifier.width(240.dp)) {
              CachedCardPreview(
                cacheKey = "unavailable-stack",
                profile = androidXExperimentalWrap,
                card = stack,
                snapshot = snapshot,
              ) {
                ProvideCardRegistry(registry) {
                  ProvideHaUberTheme(HaUberTheme.Lcd, false) {
                    RenderChild(stack, snapshot, RemoteModifier.fillMaxWidth())
                  }
                }
              }
            }
          }
          compose.waitForIdle()
          assertEquals(1, compose.onAllNodesWithText("----").fetchSemanticsNodes().size)
        }

        /**
         * Live fixed-size hosts (such as the TV kiosk) opt into `entityAvailability = true` on
         * [ProvideCardSizeMode] so a card first captured while unavailable clears its stamp when
         * the entity recovers over live bindings without re-encoding.
         */
        test("fixed card with live entity availability clears label when entity recovers") {
          val registry = defaultRegistry()
          val tile = card("tile", "light.porch")
          val unavailableSnap =
            HaSnapshot(
              states =
                mapOf(
                  "light.porch" to entity("light.porch", "unavailable", "friendly_name" to "Porch"),
                ),
            )
          val availableSnap =
            HaSnapshot(
              states =
                mapOf("light.porch" to entity("light.porch", "on", "friendly_name" to "Porch")),
            )
          val current = androidx.compose.runtime.mutableStateOf(unavailableSnap)
          compose.setContent {
            val snap = current.value
            Box(Modifier.width(240.dp)) {
              CachedCardPreview(
                cacheKey = "fixed-live-availability",
                profile = androidXExperimentalWrap,
                card = tile,
                snapshot = snap,
                liveBindings = true,
              ) {
                ProvideCardRegistry(registry) {
                  ProvideHaUberTheme(HaUberTheme.Lcd, false) {
                    ProvideCardSizeMode(CardSizeMode.Fixed, entityAvailability = true) {
                      RenderChild(tile, snap, RemoteModifier.fillMaxWidth())
                    }
                  }
                }
              }
            }
          }
          compose.waitForIdle()
          assertEquals(
            1,
            compose.onAllNodesWithText("----").fetchSemanticsNodes().size,
            "unavailable entity shows the theme's unavailable stamp",
          )

          current.value = availableSnap
          compose.waitForIdle()
          assertEquals(
            0,
            compose.onAllNodesWithText("----").fetchSemanticsNodes().size,
            "live availability update clears the unavailable stamp without re-encoding",
          )
        }
      }
  })

private fun entity(id: String, state: String, vararg attrs: Pair<String, String>) =
  EntityState(id, state, JsonObject(attrs.associate { (k, v) -> k to JsonPrimitive(v) }))

private val snapshot by lazy {
  HaSnapshot(
    states =
      listOf(
          entity("light.porch", "unavailable", "friendly_name" to "Porch"),
          entity(
            "sensor.garage_temp",
            "unavailable",
            "friendly_name" to "Garage",
            "unit_of_measurement" to "°C",
          ),
          entity("light.hall", "on", "friendly_name" to "Hall"),
        )
        .associateBy { it.entityId },
  )
}

private fun card(type: String, entity: String) =
  CardConfig(
    type,
    buildJsonObject {
      put("type", type)
      put("entity", entity)
    },
  )

private val unavailableCards =
  listOf(
    card("tile", "light.porch"),
    card("button", "light.porch"),
    card("entity", "sensor.garage_temp"),
    card("gauge", "sensor.garage_temp"),
  )
