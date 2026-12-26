package ee.schimke.ha.rc

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.rc.components.HaAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Something an entity is set to from a list it reports: a fan's preset, a media player's source, a
 * select's option. The tile's mode features and the device details both offer these, so a tile that
 * has no room for the list can open the details to pick from it.
 */
data class EntityChoice(
  /** The HA tile feature that shows it (`fan-preset-modes`). */
  val feature: String,
  val label: String,
  val entityId: String,
  val options: List<String>,
  val selected: String?,
  private val service: String,
  private val field: String,
) {
  /**
   * [option] as it reads: a mode is an identifier (`high_demand`, "High demand"), as may be a
   * select's option; a source's name, and anything written with capitals or spaces, is left alone.
   */
  fun textOf(option: String): String =
    if (feature == "media-player-source" || option.any { it.isUpperCase() || it == ' ' }) option
    else option.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }

  /** The call that sets the entity to [option]. */
  fun choose(option: String): HaAction.CallService =
    HaAction.CallService(
      domain = entityId.substringBefore('.'),
      service = service,
      entityId = entityId,
      serviceData = JsonObject(mapOf(field to JsonPrimitive(option))),
    )
}

/**
 * The [EntityChoice]s [entity] has: those its domain knows, its `supported_features` allow (one
 * that reports none is taken at its attributes' word) and it lists options for.
 */
fun entityChoices(entity: EntityState): List<EntityChoice> {
  val domain = entity.entityId.substringBefore('.')
  val features = (entity.attributes["supported_features"] as? JsonPrimitive)?.doubleOrNull?.toInt()
  return CHOICES.mapNotNull { spec ->
    if (domain !in spec.domains) return@mapNotNull null
    if (features != null && spec.supportedBy != 0 && features and spec.supportedBy == 0) {
      return@mapNotNull null
    }
    val options =
      spec.fixedOptions
        ?: (entity.attributes[spec.optionsAttribute] as? JsonArray)
          ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
          .orEmpty()
    if (options.isEmpty()) return@mapNotNull null
    EntityChoice(
      feature = spec.feature,
      label = spec.label,
      entityId = entity.entityId,
      options = options,
      selected =
        if (spec.attribute == null) entity.state
        else (entity.attributes[spec.attribute] as? JsonPrimitive)?.contentOrNull,
      service = spec.service,
      field = spec.field,
    )
  }
}

private data class ChoiceSpec(
  val feature: String,
  val label: String,
  val domains: Set<String>,
  /** The `supported_features` bit it needs, or 0 for none. */
  val supportedBy: Int,
  /** Where the entity reports the current option; null for its state. */
  val attribute: String?,
  val optionsAttribute: String,
  val service: String,
  val field: String,
  val fixedOptions: List<String>? = null,
)

/** After the frontend's `hui-*-card-feature`s built on `hui-mode-select-card-feature-base`. */
private val CHOICES =
  listOf(
    ChoiceSpec(
      feature = "climate-preset-modes",
      label = "Preset",
      domains = setOf("climate"),
      supportedBy = 16,
      attribute = "preset_mode",
      optionsAttribute = "preset_modes",
      service = "set_preset_mode",
      field = "preset_mode",
    ),
    ChoiceSpec(
      feature = "climate-fan-modes",
      label = "Fan mode",
      domains = setOf("climate"),
      supportedBy = 8,
      attribute = "fan_mode",
      optionsAttribute = "fan_modes",
      service = "set_fan_mode",
      field = "fan_mode",
    ),
    ChoiceSpec(
      feature = "climate-swing-modes",
      label = "Swing",
      domains = setOf("climate"),
      supportedBy = 32,
      attribute = "swing_mode",
      optionsAttribute = "swing_modes",
      service = "set_swing_mode",
      field = "swing_mode",
    ),
    ChoiceSpec(
      feature = "climate-swing-horizontal-modes",
      label = "Horizontal swing",
      domains = setOf("climate"),
      supportedBy = 512,
      attribute = "swing_horizontal_mode",
      optionsAttribute = "swing_horizontal_modes",
      service = "set_swing_horizontal_mode",
      field = "swing_horizontal_mode",
    ),
    ChoiceSpec(
      feature = "fan-preset-modes",
      label = "Preset",
      domains = setOf("fan"),
      supportedBy = 8,
      attribute = "preset_mode",
      optionsAttribute = "preset_modes",
      service = "set_preset_mode",
      field = "preset_mode",
    ),
    ChoiceSpec(
      feature = "fan-direction",
      label = "Direction",
      domains = setOf("fan"),
      supportedBy = 4,
      attribute = "direction",
      optionsAttribute = "direction",
      service = "set_direction",
      field = "direction",
      fixedOptions = listOf("forward", "reverse"),
    ),
    ChoiceSpec(
      feature = "light-effect",
      label = "Effect",
      domains = setOf("light"),
      supportedBy = 4,
      attribute = "effect",
      optionsAttribute = "effect_list",
      service = "turn_on",
      field = "effect",
    ),
    ChoiceSpec(
      feature = "humidifier-modes",
      label = "Mode",
      domains = setOf("humidifier"),
      supportedBy = 1,
      attribute = "mode",
      optionsAttribute = "available_modes",
      service = "set_mode",
      field = "mode",
    ),
    ChoiceSpec(
      feature = "water-heater-operation-modes",
      label = "Mode",
      domains = setOf("water_heater"),
      supportedBy = 2,
      attribute = null,
      optionsAttribute = "operation_list",
      service = "set_operation_mode",
      field = "operation_mode",
    ),
    ChoiceSpec(
      feature = "vacuum-fan-speed",
      label = "Fan speed",
      domains = setOf("vacuum"),
      supportedBy = 32,
      attribute = "fan_speed",
      optionsAttribute = "fan_speed_list",
      service = "set_fan_speed",
      field = "fan_speed",
    ),
    ChoiceSpec(
      feature = "media-player-source",
      label = "Source",
      domains = setOf("media_player"),
      supportedBy = 2048,
      attribute = "source",
      optionsAttribute = "source_list",
      service = "select_source",
      field = "source",
    ),
    ChoiceSpec(
      feature = "media-player-sound-mode",
      label = "Sound mode",
      domains = setOf("media_player"),
      supportedBy = 65536,
      attribute = "sound_mode",
      optionsAttribute = "sound_mode_list",
      service = "select_sound_mode",
      field = "sound_mode",
    ),
    ChoiceSpec(
      feature = "select-options",
      label = "Option",
      domains = setOf("select", "input_select"),
      supportedBy = 0,
      attribute = null,
      optionsAttribute = "options",
      service = "select_option",
      field = "option",
    ),
  )
