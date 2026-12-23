@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.LocalWidgetCaptureSizeDp
import ee.schimke.ha.rc.components.HaPictureGlanceData
import ee.schimke.ha.rc.components.MinTouchTargetDp
import ee.schimke.ha.rc.components.RemoteHaPicture
import ee.schimke.ha.rc.components.RemoteHaPictureEntity
import ee.schimke.ha.rc.components.RemoteHaPictureGlance
import ee.schimke.ha.rc.design.CardDesignComponent
import ee.schimke.ha.rc.design.LocalCardInput
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray

/**
 * The parts the picture cards' designs arrange (card-designs/ui-builder/designs/`picture.uid`,
 * `picture-entity.uid` and `picture-glance.uid`): each draws one form of its card for the card
 * being drawn ([LocalCardInput]); which form a surface gets is the design's `card-size-mode` and
 * `size-tiers`. The card design renderer draws them through [components]; ha-cards-catalog's
 * `HaPicture*Card*` wrappers put the same calls on UI Builder's shelf.
 */
object PictureDesignParts {
  private val picture = PictureCardConverter()
  private val pictureEntity = PictureEntityCardConverter()
  private val pictureGlance = PictureGlanceCardConverter()

  /** The card being drawn, or [placeholder] in UI Builder's canvas. */
  @Composable
  private fun input(placeholder: () -> CardConfig): DesignTemplateInput =
    LocalCardInput.current ?: DesignTemplateInput(placeholder(), HaSnapshot())

  private fun card(type: String, body: Map<String, kotlinx.serialization.json.JsonElement>) =
    CardConfig(type, JsonObject(mapOf("type" to JsonPrimitive(type)) + body))

  /**
   * `ha-cards/picture-card-image`: the picture with its name; [fill] fills the canvas edge to edge
   * (a launcher or Wear cell), otherwise the image keeps the card's `aspect_ratio`.
   */
  @Composable
  fun Picture(fill: Boolean, modifier: RemoteModifier) {
    val (card, _) = input { card("picture", mapOf("name" to JsonPrimitive("Garden"))) }
    RemoteHaPicture(
      picture.pictureData(card),
      modifier = modifier,
      fillHeight = fill,
      aspectRatio = if (fill) null else pictureAspectRatio(card),
    )
  }

  /**
   * `ha-cards/picture-entity-card-image`: the entity's picture under its name and state strip;
   * [fill] fills the canvas, otherwise the image keeps the card's `aspect_ratio`; [hideName] drops
   * the name so the state badge alone reads; [beside] puts the name and state beside a filling
   * picture instead of under it.
   */
  @Composable
  fun PictureEntity(
    fill: Boolean,
    hideName: Boolean,
    modifier: RemoteModifier,
    beside: Boolean = false,
  ) {
    val (card, snapshot) =
      input { card("picture-entity", mapOf("entity" to JsonPrimitive("camera.front_door"))) }
    val data = pictureEntity.pictureEntityData(card, snapshot)
    // The design's narrow tier hides the name; a widget two columns wide has room for it beside the
    // state.
    val roomForName = (LocalWidgetCaptureSizeDp.current?.widthDp ?: 0) >= PICTURE_NAME_MIN_WIDTH_DP
    val shown = if (hideName && !roomForName) data.copy(showName = false) else data
    if (fill) RemoteHaPictureEntity(shown, modifier = modifier, fillHeight = true, beside = beside)
    else RemoteHaPictureEntity(shown, modifier = modifier, aspectRatio = pictureAspectRatio(card))
  }

  /**
   * `ha-cards/picture-glance-card-image`: the image under its strip of entity cells; [fill] fills
   * the canvas, the image taking what the strip leaves, otherwise the image keeps the card's
   * `aspect_ratio`; [showImage] off keeps the strip alone.
   */
  @Composable
  fun PictureGlance(fill: Boolean, showImage: Boolean, modifier: RemoteModifier) {
    val (card, snapshot) =
      input {
        card(
          "picture-glance",
          mapOf(
            "title" to JsonPrimitive("Garden"),
            "entities" to
              buildJsonArray {
                add(JsonPrimitive("light.porch"))
                add(JsonPrimitive("lock.gate"))
              },
          ),
        )
      }
    val data = pictureGlance.pictureGlanceData(card, snapshot).fitLauncherStrip()
    if (fill) RemoteHaPictureGlance(data, modifier, fillHeight = true, showImage = showImage)
    else
      RemoteHaPictureGlance(
        data,
        modifier = modifier,
        imageAspectRatio = pictureAspectRatio(card),
        showImage = showImage,
      )
  }

  /**
   * On a launcher widget, the strip's cells its width holds (at least one) and the title only where
   * a few letters of it still fit beside them: the cells are the controls, so they win the width,
   * and none is pushed off the cell's edge. Off a launcher, as configured.
   */
  @Composable
  private fun HaPictureGlanceData.fitLauncherStrip(): HaPictureGlanceData {
    val cell = LocalWidgetCaptureSizeDp.current ?: return this
    // The strip pads 10 dp a side and its cells' touch targets overhang that padding by 8 dp.
    val room = cell.widthDp - 2 * GLANCE_STRIP_PADDING_DP + 2 * GLANCE_CELL_OVERHANG_DP
    val cellsShown = cells.take((room / MinTouchTargetDp).coerceAtLeast(1))
    val titleRoom = room - cellsShown.size * MinTouchTargetDp
    return copy(cells = cellsShown, title = title?.takeIf { titleRoom >= GLANCE_TITLE_MIN_DP })
  }

  private const val GLANCE_STRIP_PADDING_DP = 10
  private const val GLANCE_CELL_OVERHANG_DP = 8
  private const val GLANCE_TITLE_MIN_DP = 56

  /** The narrowest launcher widget whose strip holds a name and a state side by side. */
  private const val PICTURE_NAME_MIN_WIDTH_DP = 120

  internal val components: Map<String, CardDesignComponent> =
    mapOf(
      "ha-cards/picture-card-image" to { node, modifier -> Picture(node.bool("fill"), modifier) },
      "ha-cards/picture-entity-card-image" to
        { node, modifier ->
          PictureEntity(node.bool("fill"), node.bool("hideName"), modifier, node.bool("beside"))
        },
      "ha-cards/picture-glance-card-image" to
        { node, modifier ->
          PictureGlance(node.bool("fill"), node.bool("showImage", true), modifier)
        },
    )
}
