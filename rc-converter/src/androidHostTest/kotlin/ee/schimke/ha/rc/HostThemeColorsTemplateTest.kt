package ee.schimke.ha.rc

import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * A Home Assistant style design names the colours it takes from the theme, so the web card can fill
 * them, and carries the style's own as their values; any other style names none.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35])
class HostThemeColorsTemplateTest {
  /** The named colours of a [type] card's design in [cardStyle], with their values. */
  private fun namedColors(
    type: String,
    entityId: String,
    cardStyle: HaUberTheme,
  ): Map<String, Int> {
    val card =
      CardConfig(
        type,
        buildJsonObject {
          put("type", type)
          put("entity", entityId)
        },
      )
    val snapshot =
      HaSnapshot(states = mapOf(entityId to EntityState(entityId, "1", JsonObject(emptyMap()))))
    val key =
      assertNotNull(
        CardDesignTemplates.keyFor(
          card,
          snapshot,
          ThemeStyle.entries.first(),
          dark = false,
          cardStyle = cardStyle,
        ),
      )
    val bytes = CardDesignTemplates.capture(ApplicationProvider.getApplicationContext(), key).bytes
    val operations = RcDocumentCodec.decode(bytes, RcWireLimits()).operations
    val values = operations.filterIsInstance<RcColorConstant>().associate { it.id to it.argb }
    return operations
      .filterIsInstance<RcNamedVariable>()
      .filter { it.type == RcNamedVariable.COLOR_TYPE }
      .associate { it.name.removePrefix("USER:") to values.getValue(it.id) }
  }

  @Test
  fun homeAssistantStyleNamesItsColoursAtTheirOwnValues() {
    val palette = assertNotNull(HaUberTheme.HomeAssistant.light)
    val tile = namedColors("tile", "light.kitchen", HaUberTheme.HomeAssistant)
    assertEquals(palette.cardBackground.toArgb(), tile["WearM3.surfaceContainerHigh"])
    assertEquals(palette.primaryText.toArgb(), tile["WearM3.onSurface"])
    assertEquals(palette.divider.toArgb(), tile["HaTheme.ha-card-border-color"])
    assertNotNull(tile["light.s0.active_color"])
    assertNotNull(tile["light.s0.inactive_color"])

    val gauge = namedColors("gauge", "sensor.cpu", HaUberTheme.HomeAssistant)
    for (band in listOf("error", "warning", "success", "info")) {
      assertNotNull(gauge["HaTheme.$band-color"], band)
    }
  }

  @Test
  fun otherStylesKeepTheirOwnColours() {
    for (style in listOf(HaUberTheme.Classic, HaUberTheme.Expressive, HaUberTheme.Lcd)) {
      assertEquals(emptyMap(), namedColors("tile", "light.kitchen", style), style.id)
    }
  }
}
