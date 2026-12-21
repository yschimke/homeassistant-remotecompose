package ee.schimke.ha.designserver

import androidx.compose.ui.graphics.toArgb
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.HaNamedRoleColors
import ee.schimke.ha.rc.components.HaTheme
import ee.schimke.ha.rc.components.namedRoleColors

/**
 * The card theme's roles in a design UI Builder exports once for every theme.
 *
 * UI Builder's Remote JSON export lowers a design's theme colours (`cardBackground`, `primaryText`,
 * `accent`, …) to the named colours `ha-cards-catalog/ui-builder.policy.json` declares: each HA
 * role's `WearM3.<role>` ([HaNamedRoleColors]), with the catalog's default (dark) theme as its
 * value. A Wear widget host sets those names from the watch's theme. No phone host does — the app's
 * players, the launcher widget and the shared app-ui hosts push only text, number and flag values,
 * never colours — so on a phone each would draw the default theme's colour in every theme.
 *
 * So the server sets them, as the library does: it publishes a design once per theme of its card
 * style, and [forTheme] writes each role's value in that theme's palette
 * ([CardDesignTemplates.paletteOf]) into the copy for that theme. A host that does set the names (a
 * watch) still re-themes it. Picker roles with no HA role (`onPrimary`, `outline`, …) have no value
 * per theme here and stay refused on a phone ([unthemedRoleColours]).
 */
object ThemeRoleColours {
  /** [bytes] with each HA role colour it names set to its value in [key]'s palette. */
  fun forTheme(bytes: ByteArray, key: DesignKey): ByteArray {
    val document = runCatching { RcDocumentCodec.decode(bytes, RcWireLimits()) }.getOrNull()
    val ids = document?.roleColourIds().orEmpty()
    if (document == null || ids.isEmpty()) return bytes
    val values = CardDesignTemplates.paletteOf(key).namedRoleColors()
    val operations =
      document.operations.map { op ->
        val role = (op as? RcColorConstant)?.let { ids[it.id] } ?: return@map op
        op.copy(argb = values.getValue(role).toArgb())
      }
    return RcDocumentCodec.encode(document.copy(operations = operations))
  }

  /**
   * The HA role colours [document] reads that don't hold [theme]'s value, as a constant: what
   * [forTheme] didn't (or couldn't) set, which would draw wrong on a phone.
   */
  fun unthemedRoleColours(document: RcDocument, theme: HaTheme): List<String> {
    val values = theme.namedRoleColors()
    val constants =
      document.operations.filterIsInstance<RcColorConstant>().associate { it.id to it.argb }
    return document.namedVariables
      .mapNotNull { variable ->
        val name = variable.name.removePrefix(DesignLibrary.USER_PREFIX)
        val value = values[name] ?: return@mapNotNull null
        name.takeUnless {
          variable.type == RcNamedVariable.COLOR_TYPE && constants[variable.id] == value.toArgb()
        }
      }
      .distinct()
      .sorted()
  }

  /** The id of each named HA role colour by its name. */
  private fun RcDocument.roleColourIds(): Map<Int, String> =
    namedVariables
      .filter { it.type == RcNamedVariable.COLOR_TYPE }
      .mapNotNull { variable ->
        variable.name
          .removePrefix(DesignLibrary.USER_PREFIX)
          .takeIf { it in HaNamedRoleColors }
          ?.let { variable.id to it }
      }
      .toMap()
}
