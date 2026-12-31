package ee.schimke.ha.rc.cards

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardConverter
import ee.schimke.ha.rc.DesignTemplateInput
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The room a finished design takes in a container's own design: a stack is captured with a card of
 * this type where a child draws a design that isn't made here (a person's own, only its `.rc`), and
 * the host then puts that document in its place (the design server's `OwnDesigns`).
 *
 * It binds the child's entities, so the slots after it keep their numbers, and draws one text,
 * [marker], that the host finds it by. Known to the template registry alone
 * (`CardDesignTemplates.defaultTemplateRegistry`): no dashboard has a card of this type.
 */
class PlacedDesignCardConverter : CardConverter {
  override val cardType: String = TYPE

  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? {
    val index = card.raw[INDEX]?.primitiveOrNull?.contentOrNull?.toIntOrNull() ?: return null
    return DesignProperties.build {
      enum(INDEX, index)
      CardDesignSlots.slotEntities(card).orEmpty().forEachIndexed { slot, entityId ->
        string("s$slot", CardDesignSlots.domainOf(entityId))
      }
    }
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? {
    val index = properties[INDEX]?.toIntOrNull() ?: return null
    val slots =
      generateSequence(0) { it + 1 }
        .map { slot -> properties["s$slot"]?.let { CardDesignSlots.slotId(it, slot) } }
        .takeWhile { it != null }
        .filterNotNull()
        .toList()
    return DesignTemplateInput(
      card(index, slots),
      HaSnapshot(states = slots.associateWith { CardDesignSlots.templateEntity(it, "unknown") }),
    )
  }

  /** A host narrows a design that is too high for its screen with a grid's column, alone in it. */
  override fun gridKeepsColumnWidth(card: CardConfig, snapshot: HaSnapshot): Boolean = true

  /** As narrow as the host asks: it has measured the design at that width. */
  override fun gridMinCellWidthDp(card: CardConfig, snapshot: HaSnapshot): Int = 1

  @Composable
  override fun Render(card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) {
    val index = card.raw[INDEX]?.primitiveOrNull?.contentOrNull?.toIntOrNull() ?: 0
    RemoteBox(modifier) { RemoteText(text = marker(index).rs) }
  }

  companion object {
    const val TYPE: String = "custom:terrazzo-placed-design"
    private const val INDEX = "index"

    /** The text the [index]th placed design's room draws. */
    fun marker(index: Int): String = "terrazzo:placed-design:$index"

    /** The card that keeps room for the [index]th placed design, which binds [entities]. */
    fun card(index: Int, entities: List<String>): CardConfig =
      CardConfig(
        type = TYPE,
        raw =
          JsonObject(
            mapOf(
              "type" to JsonPrimitive(TYPE),
              INDEX to JsonPrimitive(index),
              "entities" to JsonArray(entities.map(::JsonPrimitive)),
            ),
          ),
      )
  }
}
