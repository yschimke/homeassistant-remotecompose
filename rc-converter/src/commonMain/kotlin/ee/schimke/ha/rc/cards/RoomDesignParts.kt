@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.LocalWidgetCaptureSizeDp
import ee.schimke.ha.rc.components.MediaArtDp
import ee.schimke.ha.rc.components.RemoteHaArea
import ee.schimke.ha.rc.components.RemoteHaMediaControl
import ee.schimke.ha.rc.components.RemoteHaMediaControlChip
import ee.schimke.ha.rc.components.RemoteHaMediaControlRow
import ee.schimke.ha.rc.components.RemoteHaMediaControlStacked
import ee.schimke.ha.rc.components.RemoteHaMediaControlWide
import ee.schimke.ha.rc.components.RemoteHaSummaryLine
import ee.schimke.ha.rc.components.cardText
import ee.schimke.ha.rc.design.CardDesignComponent
import ee.schimke.ha.rc.design.LocalCardInput
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The parts the room cards' designs arrange (card-designs/ui-builder/designs/`area.uid` and
 * `media-control.uid`): each draws one form of its card for the card being drawn
 * ([LocalCardInput]); which form a surface gets is the design's `card-size-mode` and `size-tiers`.
 * The card design renderer draws them through [components]; ha-cards-catalog's `HaAreaCard*` and
 * `HaMediaControlCard*` wrappers put the same calls on UI Builder's shelf.
 */
object RoomDesignParts {
  private val area = AreaCardConverter()

  /** The card being drawn, or [placeholder] in UI Builder's canvas. */
  @Composable
  private fun input(type: String, vararg fields: Pair<String, String>): DesignTemplateInput =
    LocalCardInput.current
      ?: DesignTemplateInput(
        CardConfig(
          type,
          JsonObject(
            mapOf("type" to JsonPrimitive(type)) +
              fields.associate { (k, v) -> k to JsonPrimitive(v) },
          ),
        ),
        HaSnapshot(),
      )

  /** `ha-cards/area-card-full`: the area's name, readings and action chips. */
  @Composable
  fun AreaFull(modifier: RemoteModifier) {
    val (card, snapshot) = input("area", "area" to "living_room", "name" to "Living room")
    RemoteHaArea(
      area.areaData(card, snapshot),
      modifier = modifier,
      widthDp = LocalWidgetCaptureSizeDp.current?.widthDp,
    )
  }

  /**
   * `ha-cards/area-card-summary`: the area's name over its first reading, for a Wear Small slot.
   */
  @Composable
  fun AreaSummary() {
    val (card, snapshot) = input("area", "area" to "living_room", "name" to "Living room")
    val data = area.areaData(card, snapshot)
    RemoteHaSummaryLine(
      if (data.stats.isEmpty()) "Area".rs else cardText("name", data.name),
      data.stats.firstOrNull()?.label ?: cardText("name", data.name),
    )
  }

  /**
   * `ha-cards/media-control-card-full`: the art, titles, transport row and seek bar; [fill] fills a
   * fixed cell's height.
   */
  @Composable
  fun MediaFull(fill: Boolean, modifier: RemoteModifier) {
    val (card, snapshot) = input("media-control", "entity" to "media_player.living_room")
    val data = mediaData(card, snapshot)
    val cell = LocalWidgetCaptureSizeDp.current
    when {
      cell == null -> RemoteHaMediaControl(data, modifier, fillHeight = fill)
      cell.heightDp < MEDIA_FULL_MIN_HEIGHT_DP ->
        RemoteHaMediaControlRow(
          data,
          modifier,
          skips = cell.widthDp >= MEDIA_ROW_SKIPS_MIN_WIDTH_DP,
        )
      cell.heightDp >= MEDIA_STACK_SEEK_MIN_HEIGHT_DP ->
        RemoteHaMediaControlStacked(data, modifier, seek = true)
      // Three columns are too narrow for three buttons beside the art.
      cell.widthDp < MEDIA_BODY_WIDTH_DP + MediaArtDp -> RemoteHaMediaControlStacked(data, modifier)
      else ->
        RemoteHaMediaControl(
          data,
          modifier,
          fillHeight = fill,
          // The height it has, up to the width the transport buttons beside it leave.
          artDp =
            minOf(cell.heightDp - 24, cell.widthDp - MEDIA_BODY_WIDTH_DP).coerceAtLeast(MediaArtDp),
        )
    }
  }

  /** `ha-cards/media-control-card-wide`: the art and play/pause hero, for a narrow cell. */
  @Composable
  fun MediaWide(modifier: RemoteModifier) {
    val (card, snapshot) = input("media-control", "entity" to "media_player.living_room")
    val data = mediaData(card, snapshot)
    val cell = LocalWidgetCaptureSizeDp.current
    when {
      cell == null -> RemoteHaMediaControlWide(data, modifier)
      cell.widthDp < MEDIA_ROW_MIN_WIDTH_DP -> RemoteHaMediaControlChip(data, modifier)
      cell.heightDp < MEDIA_FULL_MIN_HEIGHT_DP ->
        RemoteHaMediaControlRow(
          data,
          modifier,
          skips = false,
          showArt = cell.widthDp >= MEDIA_ROW_ART_MIN_WIDTH_DP,
        )
      else ->
        RemoteHaMediaControlStacked(
          data,
          modifier,
          skips = cell.widthDp >= MEDIA_STACK_SKIPS_MIN_WIDTH_DP,
          seek = cell.heightDp >= MEDIA_STACK_SEEK_MIN_HEIGHT_DP,
        )
    }
  }

  // A launcher widget's media forms, by the room the 48 dp transport buttons need: two rows for the
  // full card or the stack; two columns for a title beside play/pause, with the art where a title
  // still reads; three buttons beside a title, or under one.
  private const val MEDIA_FULL_MIN_HEIGHT_DP = 150
  private const val MEDIA_ROW_MIN_WIDTH_DP = 120
  private const val MEDIA_ROW_ART_MIN_WIDTH_DP = 170
  private const val MEDIA_ROW_SKIPS_MIN_WIDTH_DP = 310
  private const val MEDIA_STACK_SKIPS_MIN_WIDTH_DP = 168

  /** Three rows: the art over the whole card's lines, the position bar included. */
  private const val MEDIA_STACK_SEEK_MIN_HEIGHT_DP = 260

  /** The full card's body beside the art: three transport buttons, the gap and the padding. */
  private const val MEDIA_BODY_WIDTH_DP = 200

  internal val components: Map<String, CardDesignComponent> =
    mapOf(
      "ha-cards/area-card-full" to { _, modifier -> AreaFull(modifier) },
      "ha-cards/area-card-summary" to { _, _ -> AreaSummary() },
      "ha-cards/media-control-card-full" to
        { node, modifier ->
          MediaFull(node.bool("fill"), modifier)
        },
      "ha-cards/media-control-card-wide" to { _, modifier -> MediaWide(modifier) },
    )
}
