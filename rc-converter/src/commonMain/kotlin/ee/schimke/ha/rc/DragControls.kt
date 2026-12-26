package ee.schimke.ha.rc

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.TileFeatureControls
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The tile feature types always drawn as a slider ([ee.schimke.ha.rc.components.RemoteHaSlider]).
 */
private val SLIDER_FEATURE_TYPES: Set<String> =
  setOf(
    "light-brightness",
    "light-color-temp",
    "cover-position",
    "cover-tilt-position",
    "valve-position",
    "media-player-volume-slider",
  )

/** The tile feature types drawn as a slider unless their `style` is `buttons`. */
private val SLIDER_BY_DEFAULT_TYPES: Set<String> = setOf("numeric-input", "target-humidity")

/**
 * Whether [card], or a card nested in it, asks for a drag control: a tile feature drawn as a
 * slider.
 *
 * A host that locks controls on a surface brushed by swipes (a launcher widget, the watch's list)
 * locks the cards that have one ([ee.schimke.ha.rc.components.HaControlLockMode.Locked]): a drag
 * control makes the player claim every gesture that starts on the card, so the card is unlocked on
 * purpose, with the same kind of gesture. A card of taps alone keeps acting on a tap, as it always
 * has, and leaves the home screen's swipes to the launcher.
 *
 * A fan's speeds are buttons or a slider by how many it has, read from [snapshot]; for a fan that
 * isn't there the answer is yes.
 */
fun cardHasDragControls(card: CardConfig, snapshot: HaSnapshot? = null): Boolean =
  card.raw.hasDragFeature(snapshot)

private fun JsonElement.hasDragFeature(snapshot: HaSnapshot?): Boolean =
  when (this) {
    is JsonObject -> {
      val entity = string("entity")?.let { snapshot?.states?.get(it) }
      (this["features"] as? JsonArray)?.any { it.isSliderFeature(entity) } == true ||
        values.any { it.hasDragFeature(snapshot) }
    }
    is JsonArray -> any { it.hasDragFeature(snapshot) }
    else -> false
  }

private fun JsonElement.isSliderFeature(entity: EntityState?): Boolean {
  val feature = this as? JsonObject ?: return false
  return when (feature.string("type")) {
    in SLIDER_FEATURE_TYPES -> true
    in SLIDER_BY_DEFAULT_TYPES -> feature.string("style") != "buttons"
    "fan-speed" -> entity == null || TileFeatureControls.fanSpeedIsSlider(entity, feature)
    else -> false
  }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
