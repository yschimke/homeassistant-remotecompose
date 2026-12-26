package ee.schimke.ha.rc.cards

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.design.adapter.AdaptedCard
import ee.schimke.ha.design.adapter.AdaptedColor
import ee.schimke.ha.design.adapter.AdaptedPoint
import ee.schimke.ha.design.adapter.AdaptedShape
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardConverter
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaSceneAlign
import ee.schimke.ha.rc.components.HaSceneColor
import ee.schimke.ha.rc.components.HaSceneData
import ee.schimke.ha.rc.components.HaScenePoint
import ee.schimke.ha.rc.components.HaSceneRole
import ee.schimke.ha.rc.components.HaSceneShape
import ee.schimke.ha.rc.components.RemoteHaScene
import ee.schimke.ha.rc.icons.HaIconMap
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Draws one [adapted] card: a custom card no converter knows, as its card adapter described it. A
 * builder makes one for the card it is building a design of; it is in no app's registry.
 *
 * Its template names only slot entity ids, so a design holds no entity id of the home, though it
 * does hold what the adapter drew: outlines, and the names of rooms and devices.
 */
class AdaptedCardConverter(private val adapted: AdaptedCard) : CardConverter {
  override val cardType: String = adapted.cardType

  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int =
    (PHONE_CARD_DP * adapted.height / adapted.width).toInt() + TITLE_DP

  /** One card's own drawing, so there is nothing to tell its designs apart by. */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties =
    DesignProperties.build {}

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput {
    val card =
      CardConfig(
        type = cardType,
        raw =
          buildJsonObject {
            put("type", cardType)
            adapted.title?.let { put("title", it) }
            put("entities", buildJsonArray { adapted.slotIds.forEach { add(JsonPrimitive(it)) } })
          },
      )
    return DesignTemplateInput(card, HaSnapshot())
  }

  @Composable
  override fun Render(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) =
    RemoteHaScene(
      HaSceneData(
        title = CardDesignSlots.cardTitle(card),
        width = adapted.width,
        height = adapted.height,
        shapes = adapted.shapes.map(::shape),
      ),
      modifier,
    )

  private fun shape(shape: AdaptedShape): HaSceneShape =
    when (shape) {
      is AdaptedShape.Polygon ->
        HaSceneShape.Polygon(
          points = shape.points.map(::point),
          fill = shape.fill?.let(::color),
          stroke = shape.stroke?.let(::color),
          strokeWidth = shape.strokeWidth,
        )
      is AdaptedShape.Line ->
        HaSceneShape.Line(
          from = point(shape.from),
          to = point(shape.to),
          width = shape.width,
          extended = shape.extended,
          color = color(shape.color),
        )
      is AdaptedShape.Bar ->
        HaSceneShape.Bar(
          from = point(shape.from),
          to = point(shape.to),
          width = shape.width,
          entityId = adapted.slotIds[shape.slot],
          min = shape.min,
          max = shape.max,
          color = color(shape.color),
          track = shape.track?.let(::color),
        )
      is AdaptedShape.Label ->
        HaSceneShape.Label(
          at = point(shape.at),
          maxWidth = shape.maxWidth,
          text = shape.text,
          entityIds = shape.values.map(adapted.slotIds::get),
          color = color(shape.color),
          align =
            when (shape.align) {
              AdaptedShape.Label.Align.Start -> HaSceneAlign.Start
              AdaptedShape.Label.Align.Center -> HaSceneAlign.Center
              AdaptedShape.Label.Align.End -> HaSceneAlign.End
            },
          large = shape.large,
        )
      is AdaptedShape.Marker ->
        HaSceneShape.Marker(
          at = point(shape.at),
          icon = HaIconMap.mdi(shape.icon) ?: Icons.Filled.Circle,
          name = shape.name,
          entityId = shape.slot?.let(adapted.slotIds::get),
          showsState = shape.showsState,
          on = color(shape.on),
          off = color(shape.off),
          tapAction = shape.slot?.let(::tap) ?: HaAction.None,
        )
    }

  /** What a host maps onto the slot's own tap ([AdaptedCard.playbackCard]). */
  private fun tap(slot: Int): HaAction =
    if (adapted.entities[slot].toggles) HaAction.Toggle(adapted.slotIds[slot])
    else HaAction.MoreInfo(adapted.slotIds[slot])

  private fun point(point: AdaptedPoint) = HaScenePoint(point.x, point.y)

  private fun color(color: AdaptedColor): HaSceneColor =
    when (color) {
      is AdaptedColor.Theme -> HaSceneColor.Role(role(color.role), color.alpha)
      is AdaptedColor.Fixed -> HaSceneColor.Fixed(Color(color.argb))
      is AdaptedColor.ByState ->
        HaSceneColor.ByState(adapted.slotIds[color.slot], color(color.on), color(color.off))
      is AdaptedColor.ByReading ->
        HaSceneColor.ByReading(
          adapted.slotIds[color.slot],
          color.limit,
          below = color(color.below),
          otherwise = color(color.otherwise),
        )
    }

  private fun role(role: AdaptedColor.Role): HaSceneRole =
    when (role) {
      AdaptedColor.Role.Surface -> HaSceneRole.Surface
      AdaptedColor.Role.Text -> HaSceneRole.Text
      AdaptedColor.Role.Muted -> HaSceneRole.Muted
      AdaptedColor.Role.Line -> HaSceneRole.Line
      AdaptedColor.Role.Accent -> HaSceneRole.Accent
      AdaptedColor.Role.Active -> HaSceneRole.Active
      AdaptedColor.Role.Alert -> HaSceneRole.Alert
    }

  private companion object {
    const val PHONE_CARD_DP = 344
    const val TITLE_DP = 48
  }
}
