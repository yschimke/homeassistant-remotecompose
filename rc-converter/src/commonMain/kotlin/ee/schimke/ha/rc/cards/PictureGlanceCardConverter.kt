package ee.schimke.ha.rc.cards

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.components.HaPictureGlanceCell
import ee.schimke.ha.rc.components.HaPictureGlanceData
import ee.schimke.ha.rc.defaultTapActionFor
import ee.schimke.ha.rc.design.DesignedCardConverter
import ee.schimke.ha.rc.icons.HaIconMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `picture-glance` card — image with a row of clickable entity cells.
 *
 * Its layout is its card design, `picture-glance.uid` ([PictureDesignParts]): on a dashboard the
 * image keeps HA's `aspect_ratio`; in a launcher cell the card fills it, the image taking what the
 * strip leaves; in a Wear slot the Small container keeps the strip alone.
 */
class PictureGlanceCardConverter : DesignedCardConverter() {
  override val cardType: String = CardTypes.PICTURE_GLANCE

  /** A picture's height follows its width: it keeps a grid column's width. */
  override fun gridKeepsColumnWidth(card: CardConfig, snapshot: HaSnapshot): Boolean = true

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int = 168

  override fun gridMinCellWidthDp(card: CardConfig, snapshot: HaSnapshot): Int =
    PICTURE_MIN_CELL_WIDTH_DP

  /**
   * A picture glance renders from a card design: per cell, the entity's [EntityDesign] properties
   * (icon, accent); the title and the cells' names are bindings and each cell's on/off is `is_on`.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? {
    // A card with a picture (`image`, `camera_image`) draws it on the direct path: the design
    // template has no picture slot.
    if (!setOf("type", "title", "entities").containsAll(card.raw.keys)) return null
    val rows = card.raw["entities"] as? JsonArray ?: return null
    if (rows.isEmpty() || rows.any { it is JsonObject && !setOf("entity").containsAll(it.keys) })
      return null
    var ok = true
    val properties = DesignProperties.build {
      enum("has_title", if (card.raw["title"] != null) 1 else 0)
      enum(EntityDesign.COUNT, rows.size)
      rows.forEachIndexed { i, row ->
        val id =
          (row as? JsonObject)?.get("entity")?.primitiveOrNull?.content
            ?: (row as? JsonPrimitive)?.content
        with(EntityDesign) { if (!entity("e$i.", id, null, snapshot)) ok = false }
      }
    }
    return properties.takeIf { ok }
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? {
    val count = properties[EntityDesign.COUNT]?.toIntOrNull() ?: return null
    val entities =
      (0 until count).map { i -> EntityDesign.templateEntity(properties, "e$i.", i) ?: return null }
    val card =
      CardConfig(
        type = cardType,
        raw =
          buildJsonObject {
            put("type", cardType)
            if (properties["has_title"] == "1") put("title", "Title")
            putJsonArray("entities") { entities.forEach { add(it.entityId) } }
          },
      )
    return DesignTemplateInput(card, HaSnapshot(states = entities.associateBy { it.entityId }))
  }

  /** Cells are named by friendly name only, never a row's `name:`. */
  override fun designBindings(card: CardConfig, snapshot: HaSnapshot): CardSnapshotBindings =
    CardSnapshotBindings(
      buildMap {
        CardDesignSlots.slotEntities(card).orEmpty().forEachIndexed { i, id ->
          put(
            "${CardDesignSlots.slotId(CardDesignSlots.domainOf(id), i)}.name",
            snapshot.states[id]?.attributes?.get("friendly_name")?.primitiveOrNull?.content ?: id,
          )
        }
      },
      emptyMap(),
      emptyMap(),
      emptyMap(),
    )

  /** What [card] shows: its picture (`camera_image`, else `image`) over a strip of entity cells. */
  internal fun pictureGlanceData(card: CardConfig, snapshot: HaSnapshot): HaPictureGlanceData {
    val image = card.raw["image"]?.primitiveOrNull?.content
    val title = card.raw["title"]?.primitiveOrNull?.content

    val ids: List<String> =
      (card.raw["entities"] as? JsonArray)
        ?.mapNotNull { el ->
          when (el) {
            is JsonObject -> el["entity"]?.primitiveOrNull?.content
            else -> el.primitiveOrNull?.content
          }
        }
        .orEmpty()

    val cells = ids.map { id ->
      val entity = snapshot.states[id]
      val name = entity?.attributes?.get("friendly_name")?.primitiveOrNull?.content ?: id
      val active = entity != null && HaLiveBindings.isOn(id, entity.state)
      val icons = HaIconMap.entityIcons(null, entity)
      HaPictureGlanceCell(
        entityId = id,
        icon = icons.icon,
        activeIcon = icons.activeIcon,
        activeIconWhenUnavailable = icons.activeWhenUnavailable,
        initiallyAvailable = !icons.unavailable,
        accent = HaStateColor.activeFor(entity),
        initiallyActive = active,
        label = name,
        // HA: a DOMAINS_TOGGLE entity's icon toggles, unless `force_dialog: true`.
        tapAction = defaultTapActionFor(card, id),
      )
    }

    // HA draws `camera_image`'s picture when the card names one, else the static `image`.
    val cameraId = card.raw["camera_image"]?.primitiveOrNull?.content?.takeIf { '.' in it }
    val cameraPicture =
      cameraId
        ?.let { snapshot.states[it] }
        ?.attributes
        ?.get("entity_picture")
        ?.primitiveOrNull
        ?.content
    return HaPictureGlanceData(
      title = title,
      captionUrl = image,
      placeholderIcon = Icons.Filled.Image,
      cells = cells,
      imageUrl = cameraPicture ?: image,
      pictureEntityId = cameraId.takeIf { cameraPicture != null },
    )
  }
}
