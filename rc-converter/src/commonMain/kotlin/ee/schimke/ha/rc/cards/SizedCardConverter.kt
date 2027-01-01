package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardConverter
import ee.schimke.ha.rc.CardSizeMode
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.LocalInCardContainer
import ee.schimke.ha.rc.LocalWidgetCaptureSizeDp
import ee.schimke.ha.rc.ProvideCardSizeMode
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.SystemHaClock
import ee.schimke.ha.rc.WidgetCaptureSizeDp
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.ProvideCardChrome
import ee.schimke.ha.rc.components.ProvideChildCardBindings
import ee.schimke.ha.rc.components.RemoteHaCardSurface
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A card drawn to fill a place of a known size, for a host that lays its screen out itself (a wall
 * panel, `docs/architecture/wall-display-api.md`): `width` and `height` in dp, and the one card in
 * `cards`. That card picks its layout for the size as it does in a launcher cell of it
 * ([CardSizeMode.Fixed]), so a thermostat has its dial and its buttons where they fit, and stays
 * live as on a dashboard.
 *
 * Known to the template registry alone (`CardDesignTemplates.defaultTemplateRegistry`): no
 * dashboard has a card of this type.
 */
class SizedCardConverter : CardConverter {
  override val cardType: String = TYPE

  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? {
    if (CompositeDesign.children(card).size != 1) return null
    val (width, height) = sizeOf(card) ?: return null
    return CompositeDesign.properties(card, snapshot, mapOf(WIDTH to width, HEIGHT to height))
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? =
    CompositeDesign.template(
      cardType,
      properties,
      mapOf(WIDTH to { JsonPrimitive(it) }, HEIGHT to { JsonPrimitive(it) }),
    )

  override fun designBindings(card: CardConfig, snapshot: HaSnapshot): CardSnapshotBindings =
    CompositeDesign.bindings(card, snapshot, SystemHaClock)

  override fun designBindings(
    card: CardConfig,
    snapshot: HaSnapshot,
    clock: HaClock,
  ): CardSnapshotBindings = CompositeDesign.bindings(card, snapshot, clock)

  override fun designAction(
    card: CardConfig,
    snapshot: HaSnapshot?,
    slot: Int,
    templateAction: HaAction,
  ): HaAction? = CompositeDesign.action(card, snapshot, slot, templateAction)

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int =
    sizeOf(card)?.second ?: super.naturalHeightDp(card, snapshot)

  @Composable
  override fun Render(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) {
    val child = CompositeDesign.children(card).singleOrNull() ?: return
    val (width, height) = sizeOf(card) ?: return
    CompositionLocalProvider(
      LocalWidgetCaptureSizeDp provides WidgetCaptureSizeDp(width, height),
      // It stands alone in its place, so it says its name.
      LocalInCardContainer provides false,
    ) {
      ProvideCardSizeMode(CardSizeMode.Fixed, entityAvailability = true) {
        // The card's surface is the whole place, whatever its layout fills of it.
        RemoteHaCardSurface(modifier.height(height.rdp)) {
          ProvideCardChrome(enabled = false) {
            ProvideChildCardBindings(0) {
              CenteredCell { RenderChild(child, snapshot, RemoteModifier.fillMaxWidth()) }
            }
          }
        }
      }
    }
  }

  companion object {
    const val TYPE: String = "custom:terrazzo-sized-card"
    private const val WIDTH = "width"
    private const val HEIGHT = "height"
    private const val MAX_SIDE_DP = 4096

    private fun sizeOf(card: CardConfig): Pair<Int, Int>? {
      fun side(name: String) =
        card.raw[name]?.primitiveOrNull?.contentOrNull?.toIntOrNull()?.takeIf {
          it in 1..MAX_SIDE_DP
        }
      return (side(WIDTH) ?: return null) to (side(HEIGHT) ?: return null)
    }
  }
}
