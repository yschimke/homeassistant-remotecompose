package ee.schimke.ha.rc.cards

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import ee.schimke.composeai.rccreation.compose.state.RemoteBoolean
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.ClimateMode
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.temperatureUnitFor
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaTileCommand
import ee.schimke.ha.rc.components.HaTileFeature
import ee.schimke.ha.rc.components.HaTileFeaturePosition
import ee.schimke.ha.rc.components.HaTileModeOption
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.decimalPlaces
import ee.schimke.ha.rc.decimalSum
import ee.schimke.ha.rc.formatDateTime
import ee.schimke.ha.rc.formatState
import ee.schimke.ha.rc.formatValueWithUnit
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.plainHalfUp
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The secondary line a tile's `state_content` asks for, as [TileCardConverter] draws it, or null
 * when [card] shows the plain state: for a host that plays the plain tile's design and pushes the
 * line itself.
 */
fun tileStateContentText(card: CardConfig, snapshot: HaSnapshot): String? {
  val entityId = (card.raw["entity"] as? JsonPrimitive)?.contentOrNull ?: return null
  val content = TileContent.stateContent(card, entityId) ?: return null
  return TileContent.secondaryText(content, snapshot.states[entityId], snapshot.temperatureUnit)
}

/**
 * The text a climate tile's design binds as `<slot>.state_label`: its `state_content`, by default
 * "Heat · 22.8 °C". Null for a card whose design binds its plain state instead.
 */
fun tileStateLabel(card: CardConfig, snapshot: HaSnapshot): String? {
  val entityId = (card.raw["entity"] as? JsonPrimitive)?.contentOrNull ?: return null
  if (entityId.substringBefore('.') !in EntityDesign.CLIMATE_DOMAINS) return null
  return tileStateContentText(card, snapshot) ?: formatState(snapshot.states[entityId], snapshot)
}

/**
 * What a `tile` card shows beyond its name and plain state, after Home Assistant's `hui-tile-card`:
 * the secondary line (`state_content`, `state-display.ts`), the `hvac_action` badge
 * (`tile-badge-climate.ts`) and the `features:` rows (`hui-card-features`). Pure functions of the
 * card config and the entity, so the converter can bake them and tests can read them.
 *
 * Everything here is baked into the document, so a tile that uses any of it re-encodes on data
 * changes ([bakes] → `TileCardConverter.dataSignature`); a plain tile keeps the `<id>.state`
 * binding.
 */
internal object TileContent {

  /**
   * HA's `DEFAULT_STATE_CONTENT_DOMAINS`, for the domains whose tiles don't render from card
   * designs: a climate tile reads "Heat · 22.8 °C". (HA's light / fan defaults — brightness,
   * percentage — and timer / update are not applied: light tiles render from card designs, which
   * bind the plain state.)
   */
  private val DEFAULT_STATE_CONTENT: Map<String, List<String>> =
    mapOf(
      "climate" to listOf("state", "current_temperature"),
      "cover" to listOf("state", "current_position"),
      "humidifier" to listOf("state", "current_humidity"),
      "valve" to listOf("state", "current_position"),
    )

  /** HA's `HIDDEN_ZERO_ATTRIBUTES_DOMAINS`: attributes left out while they read 0. */
  private val HIDDEN_ZERO: Map<String, Set<String>> =
    mapOf(
      "valve" to setOf("current_position"),
      "cover" to setOf("current_position"),
      "fan" to setOf("percentage"),
      "light" to setOf("brightness"),
    )

  /** HA's `TEMPERATURE_ATTRIBUTES`: shown in the temperature unit. */
  private val TEMPERATURE_ATTRIBUTES =
    setOf(
      "temperature",
      "current_temperature",
      "target_temperature",
      "target_temp_high",
      "target_temp_low",
      "target_temp_step",
      "min_temp",
      "max_temp",
    )

  /** HA's `DOMAIN_ATTRIBUTES_UNITS` percentages. */
  private val PERCENT_ATTRIBUTES =
    setOf(
      "humidity",
      "current_humidity",
      "target_humidity_low",
      "target_humidity_high",
      "current_position",
      "current_tilt_position",
      "percentage",
      "brightness",
    )

  private const val SEPARATOR = " · "

  /**
   * The tile's `state_content` (a string or a list), normalised as HA's `state-display` does, else
   * the domain default — or null for the plain state, which stays a live binding.
   */
  fun stateContent(card: CardConfig, entityId: String?): List<String>? {
    val configured =
      when (val raw = card.raw["state_content"]) {
        is JsonPrimitive -> raw.contentOrNull?.let { listOf(it) }
        is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        else -> null
      }?.map {
        when (it) {
          "last-updated" -> "last_updated"
          "last-changed" -> "last_changed"
          else -> it
        }
      }
    val content = configured ?: entityId?.let { DEFAULT_STATE_CONTENT[domainOf(it)] }
    return content?.takeUnless { it == listOf("state") || it.isEmpty() }
  }

  /**
   * The secondary line for [content]: each part HA's `state-display` would show, joined with " · ";
   * parts with no value are skipped, and with none at all the plain state is shown. [unitSystem] is
   * the instance's temperature unit ([ee.schimke.ha.model.HaSnapshot.temperatureUnit]).
   */
  fun secondaryText(
    content: List<String>,
    entity: EntityState?,
    unitSystem: String? = null,
  ): String {
    if (entity == null) return formatState(null)
    val parts = content.mapNotNull { part(it, entity, unitSystem) }
    return if (parts.isEmpty()) formatState(entity) else parts.joinToString(SEPARATOR)
  }

  private fun part(content: String, entity: EntityState, unitSystem: String?): String? {
    val domain = domainOf(entity.entityId)
    return when (content) {
      "state" -> formatState(entity)
      "entity-id",
      "entity_id" -> entity.entityId
      "last_changed" -> entity.lastChanged?.let { formatTimestamp(it.toEpochMilliseconds()) }
      "last_updated" -> entity.lastUpdated?.let { formatTimestamp(it.toEpochMilliseconds()) }
      else -> attributeValue(domain, content, entity, unitSystem)
    }
  }

  /** An attribute as HA's `formatEntityAttributeValue` shows it, or null when it has none. */
  fun attributeValue(
    domain: String,
    attribute: String,
    entity: EntityState,
    unitSystem: String? = null,
  ): String? {
    val raw = entity.attributes[attribute] as? JsonPrimitive ?: return null
    val text = raw.contentOrNull ?: return null
    val number = raw.doubleOrNull
    if (number != null) {
      if (number == 0.0 && attribute in HIDDEN_ZERO[domain].orEmpty()) return null
      return when {
        attribute in TEMPERATURE_ATTRIBUTES ->
          formatValueWithUnit(text, temperatureUnitFor(entity, unitSystem))
        // HA shows a light's brightness (0–255) as a percentage.
        attribute == "brightness" && domain == "light" ->
          formatValueWithUnit((number / 255.0 * 100.0).toInt().toString(), "%")
        attribute in PERCENT_ATTRIBUTES -> formatValueWithUnit(text, "%")
        else -> formatValueWithUnit(text, null)
      }
    }
    return humanize(text)
  }

  /**
   * The `hvac_action` badge HA lays over a climate tile's icon: a flame while heating, a clock
   * while idle, in the colour of the mode the action maps to (`CLIMATE_HVAC_ACTION_TO_MODE`), so
   * idle is neutral. Null without an action, or while it reports `off`.
   */
  fun badge(entity: EntityState?): Badge? {
    entity ?: return null
    if (domainOf(entity.entityId) != "climate") return null
    if (!HaLiveBindings.isAvailable(entity.state)) return null
    val action = entity.string("hvac_action") ?: return null
    if (action == "off") return null
    val mode = HVAC_ACTION_TO_MODE[action] ?: return null
    return Badge(
      icon = HVAC_ACTION_ICONS[action] ?: THERMOSTAT,
      color = HaStateColor.climateModeColor(mode),
      description = humanize(action),
    )
  }

  /**
   * The HVAC mode that gives a climate tile its colour; null when unavailable or not a known one.
   */
  fun climateMode(entity: EntityState?): String? =
    entity?.state?.takeIf {
      val mode = ClimateMode.parse(it)
      mode !is ClimateMode.Unknown && mode !is ClimateMode.Unavailable
    }

  /** A resolved [badge]: its icon, its disc colour (null: neutral) and its spoken description. */
  data class Badge(val icon: ImageVector, val color: Color?, val description: String)

  /** HA `features_position`: inline only when asked and the tile isn't vertical. */
  fun featuresPosition(card: CardConfig): HaTileFeaturePosition {
    val vertical = (card.raw["vertical"] as? JsonPrimitive)?.contentOrNull == "true"
    val inline = (card.raw["features_position"] as? JsonPrimitive)?.contentOrNull == "inline"
    return if (inline && !vertical) HaTileFeaturePosition.Inline else HaTileFeaturePosition.Bottom
  }

  /**
   * The tile's `features:` this renderer supports for [entity], in config order. Feature types that
   * don't apply to the entity, or that a document can't do (a dropdown that opens), are left out; a
   * dropdown mode select draws as buttons, since a document can't open a menu. Sliders
   * (`light-brightness`, `cover-position`, `media-player-volume-slider`, a slider-style
   * `numeric-input`) drag in the document and send their value on release ([sliderFeature]).
   */
  fun features(
    card: CardConfig,
    entity: EntityState?,
    unitSystem: String? = null,
    includeLive: Boolean = true,
  ): List<HaTileFeature> {
    entity ?: return emptyList()
    val configs = card.raw["features"] as? JsonArray ?: return emptyList()
    return configs.mapNotNull { config ->
      val obj = config as? JsonObject ?: return@mapNotNull null
      when (obj.string("type")) {
        "target-temperature" -> targetTemperature(entity, unitSystem)
        "climate-hvac-modes" -> hvacModes(entity, obj)
        "climate-preset-modes" -> modeSelect(entity, obj, ClimatePresetModes, defaultIcons = false)
        "climate-fan-modes" -> modeSelect(entity, obj, ClimateFanModes, defaultIcons = false)
        "climate-swing-modes" -> modeSelect(entity, obj, ClimateSwingModes, defaultIcons = false)
        "light-brightness",
        "cover-position",
        "media-player-volume-slider",
        "numeric-input" -> sliderFeature(entity, obj)
        "cover-open-close" -> if (includeLive) coverOpenClose(entity) else null
        else -> null
      }
    }
  }

  /**
   * Whether [content] is a cover's `state` · `current_position` line (HA's cover default), which
   * the tile draws in-document from `<id>.state` and `<id>.current_position`
   * ([HaLiveBindings.attributeFloats]) instead of baking it: path 1, so a tile played from a card
   * design, whose template was captured from a placeholder, shows the live state too.
   */
  fun isLivePositionLine(content: List<String>?, entityId: String?): Boolean =
    content == LIVE_POSITION_LINE && entityId != null && domainOf(entityId) == "cover"

  private val LIVE_POSITION_LINE = listOf("state", "current_position")

  /** Whether the tile bakes anything here, so it must re-encode on data changes. */
  fun bakes(card: CardConfig, entityId: String?, entity: EntityState?): Boolean =
    stateContent(card, entityId)?.takeUnless { isLivePositionLine(it, entityId) } != null ||
      badge(entity) != null ||
      // Live features ([coverOpenClose]) bind their values: only the others bake.
      features(card, entity, includeLive = false).isNotEmpty()

  // --- target-temperature ---------------------------------------------------------------------

  private const val CLIMATE_TARGET_TEMPERATURE = 1
  private const val CLIMATE_TARGET_TEMPERATURE_RANGE = 2

  /**
   * HA's `target-temperature` feature (`hui-target-temperature-card-feature`): − value + over the
   * single set point, stepping by `target_temp_step` (else 0.5, or 1 in °F) within `min_temp` …
   * `max_temp`; each button calls `<domain>.set_temperature` with the stepped value. A range
   * thermostat (`target_temp_low` / `high` without `temperature`) isn't drawn; one with no set
   * point right now (switched off) draws disabled, as HA does.
   */
  fun targetTemperature(
    entity: EntityState,
    unitSystem: String? = null,
  ): HaTileFeature.NumberButtons? {
    val domain = domainOf(entity.entityId)
    if (domain != "climate" && domain != "water_heater") return null
    val target = entity.number("temperature")
    val features = entity.number("supported_features")?.toInt()
    val supported =
      target != null ||
        (features != null &&
          features and (CLIMATE_TARGET_TEMPERATURE or CLIMATE_TARGET_TEMPERATURE_RANGE) != 0)
    if (!supported) return null
    if (target == null && entity.number("target_temp_low") != null) return null
    val unit = temperatureUnitFor(entity, unitSystem)
    val step = entity.number("target_temp_step") ?: if (unit == "°F") 1.0 else 0.5
    val description = "Target temperature"
    if (target == null || !HaLiveBindings.isAvailable(entity.state)) {
      return HaTileFeature.NumberButtons("—", HaAction.None, HaAction.None, description)
    }
    val min = entity.number("min_temp") ?: 7.0
    val max = entity.number("max_temp") ?: 35.0
    val digits = decimalPlaces(step)
    fun setTo(value: Double): HaAction =
      HaAction.CallService(
        domain = domain,
        service = "set_temperature",
        entityId = entity.entityId,
        serviceData = JsonObject(mapOf("temperature" to JsonPrimitive(round(value, digits)))),
      )
    val down = decimalSum(target, -step).coerceAtLeast(min)
    val up = decimalSum(target, step).coerceAtMost(max)
    return HaTileFeature.NumberButtons(
      valueLabel = "${plainHalfUp(target, digits)} $unit",
      decrement = if (target <= min) HaAction.None else setTo(down),
      increment = if (target >= max) HaAction.None else setTo(up),
      description = description,
    )
  }

  private fun round(value: Double, digits: Int): Double = plainHalfUp(value, digits).toDouble()

  // --- sliders --------------------------------------------------------------------------------

  private const val LIGHT_BRIGHTNESS_MODES_NONE = "onoff"
  private const val COVER_SET_POSITION = 4
  private const val MEDIA_VOLUME_SET = 4

  /**
   * A slider feature for [entity] (HA `hui-*-card-feature` with `ha-control-slider`), or null when
   * the entity can't take it: a light without brightness, a cover without `set_position`, a media
   * player without `volume_set`, or a `numeric-input` that isn't the slider style or isn't on an
   * `input_number` / `number`.
   *
   * Each moves in whole steps from its minimum ([HaAction.SetValue]); the value it rests at is the
   * entity's now, baked: the tile re-encodes on a data change ([bakes]).
   */
  fun sliderFeature(entity: EntityState, config: JsonObject): HaTileFeature.Slider? {
    val domain = domainOf(entity.entityId)
    val available = HaLiveBindings.isAvailable(entity.state)
    fun percent(
      service: String,
      field: String,
      label: String,
      value: Double,
      scale: Double = 1.0,
    ): HaTileFeature.Slider {
      val ticks = kotlin.math.round(value).toInt().coerceIn(0, 100)
      return HaTileFeature.Slider(
        ee.schimke.ha.rc.components.HaSliderSpec(
          HaAction.SetValue(
            domain = domain,
            service = service,
            entityId = entity.entityId,
            field = field,
            min = 0.0,
            step = 1.0,
            maxTicks = 100,
            from = ticks,
            ticks = ticks,
            scale = scale,
          ),
          label = label,
          unit = "%",
          available = available,
        ),
      )
    }
    val features = entity.number("supported_features")?.toInt() ?: 0
    return when (config.string("type")) {
      "light-brightness" -> {
        if (domain != "light") return null
        val modes = entity.attributes["supported_color_modes"] as? JsonArray
        val dims =
          modes?.any { (it as? JsonPrimitive)?.contentOrNull != LIGHT_BRIGHTNESS_MODES_NONE }
            ?: (entity.number("brightness") != null)
        if (!dims) return null
        // An off light has no brightness: it rests at 0, and a drag turns it on at the new level.
        val brightness = if (entity.state == "on") entity.number("brightness") ?: 255.0 else 0.0
        percent("turn_on", "brightness_pct", "Brightness", brightness / 255.0 * 100.0)
      }
      "cover-position" -> {
        if (domain != "cover" || features and COVER_SET_POSITION == 0) return null
        percent(
          "set_cover_position",
          "position",
          "Position",
          entity.number("current_position") ?: if (entity.state == "open") 100.0 else 0.0,
        )
      }
      "media-player-volume-slider" -> {
        if (domain != "media_player" || features and MEDIA_VOLUME_SET == 0) return null
        percent(
          "volume_set",
          "volume_level",
          "Volume",
          (entity.number("volume_level") ?: 0.0) * 100.0,
          scale = 0.01,
        )
      }
      "numeric-input" -> numericSlider(entity, config, domain, available)
      else -> null
    }
  }

  /**
   * HA's `numeric-input` feature in its slider style, over an `input_number` / `number`'s own `min`
   * … `max` in its `step`s. The buttons style (HA's default) isn't drawn: [targetTemperature] is
   * the stepper this renderer has.
   */
  private fun numericSlider(
    entity: EntityState,
    config: JsonObject,
    domain: String,
    available: Boolean,
  ): HaTileFeature.Slider? {
    if (domain != "input_number" && domain != "number") return null
    if (config.string("style") != "slider") return null
    val min = entity.number("min") ?: return null
    val max = entity.number("max") ?: return null
    val step = entity.number("step")?.takeIf { it > 0 } ?: 1.0
    // Whole steps that stay within `max`: a range that isn't a multiple of the step stops short of
    // it rather than overshoot (min 0, max 11, step 4 reaches 8). The hair absorbs float error in
    // a range that is a multiple (0.1 steps up to 1.0).
    val maxTicks = kotlin.math.floor((max - min) / step + 1e-9).toInt()
    // Past a few thousand steps a pixel moves more than one: still settable, not by the step.
    if (maxTicks !in 1..100_000) return null
    val value = entity.state.toDoubleOrNull() ?: min
    val ticks = kotlin.math.round((value - min) / step).toInt().coerceIn(0, maxTicks)
    return HaTileFeature.Slider(
      ee.schimke.ha.rc.components.HaSliderSpec(
        HaAction.SetValue(
          domain = domain,
          service = "set_value",
          entityId = entity.entityId,
          field = "value",
          min = min,
          step = step,
          maxTicks = maxTicks,
          from = ticks,
          ticks = ticks,
        ),
        // The tile already names the entity: the track shows the value alone.
        label = "",
        unit = (entity.attributes["unit_of_measurement"] as? JsonPrimitive)?.contentOrNull ?: "",
        decimals = decimalPlaces(step),
        available = available && entity.state.toDoubleOrNull() != null,
      ),
    )
  }

  // --- cover open / close -------------------------------------------------------------------

  private const val COVER_OPEN = 1
  private const val COVER_CLOSE = 2
  private const val COVER_STOP = 8

  /** What a cover is taken to support when it reports no `supported_features` (as the shutters). */
  private const val COVER_DEFAULT_FEATURES = COVER_OPEN or COVER_CLOSE or COVER_STOP

  /** Below this a position or feature float is [HaLiveBindings.ABSENT]. */
  private const val PRESENT_ABOVE = -1000f

  /**
   * HA's `cover-open-close` feature (`hui-cover-open-close-card-feature`): open, stop and close
   * buttons. Everything that changes with the cover is computed in the document from the host's
   * `<id>.state_int`, `<id>.current_position` and `<id>.supported_features`, as the shutter cards'
   * `CoverLive` does, so the tile never re-encodes for it: a command is shown while the cover
   * supports it; open is disabled fully open or opening, close fully closed or closing, stop while
   * the cover isn't moving, and all of them while it's unavailable — as HA does.
   */
  fun coverOpenClose(entity: EntityState): HaTileFeature.Commands? {
    val id = entity.entityId
    if (domainOf(id) != "cover") return null
    val floats = HaLiveBindings.attributeFloats(id, entity.attributes)
    fun float(suffix: String) =
      LiveValues.namedFloat(id, suffix, floats[suffix] ?: HaLiveBindings.ABSENT)
    val stateInt = LiveValues.intState(id, HaLiveBindings.coverStateInt(entity.state))
    val position = float(HaLiveBindings.CURRENT_POSITION)
    val features = float(HaLiveBindings.SUPPORTED_FEATURES)
    fun stateIs(key: Int): RemoteBoolean = stateInt.isEqualTo(key.ri)
    val open = stateIs(HaLiveBindings.COVER_OPEN)
    val closed = stateIs(HaLiveBindings.COVER_CLOSED)
    val opening = stateIs(HaLiveBindings.COVER_OPENING)
    val closing = stateIs(HaLiveBindings.COVER_CLOSING)
    val usable =
      stateInt.isGreaterThanOrEqualTo(0.ri).and(stateIs(HaLiveBindings.COVER_UNAVAILABLE).not())
    val hasPosition = position.isGreaterThan(PRESENT_ABOVE.rf)
    val clamped = -((-position.min(100f)).min(0f))
    val fullyOpen = hasPosition.select(clamped.isGreaterThanOrEqualTo(100f.rf), open)
    val fullyClosed = hasPosition.select(clamped.isLessThan(1f.rf), closed)
    val supported =
      features.isLessThan(0f.rf).select(COVER_DEFAULT_FEATURES.toFloat().rf, features).toRemoteInt()
    fun supports(feature: Int): RemoteBoolean = supported.and(feature.ri).isNotEqualTo(0.ri)

    // An optimistic cover (`assumed_state`) can't tell where it is: every supported command stays
    // enabled while it's available, as HA and the shutter cards (`CoverLive`) do. Baked: it is a
    // fixed property of the integration, never of the door's state.
    val assumed = (entity.attributes["assumed_state"] as? JsonPrimitive)?.contentOrNull == "true"

    // The same rules on the captured state, for a host that can't evaluate the live ones (a
    // widget registers its taps from these alone, so an unsupported command must be off too).
    val now = coverNow(entity)
    val supportedNow = entity.number("supported_features")?.toInt() ?: COVER_DEFAULT_FEATURES
    fun command(
      feature: Int,
      service: String,
      label: String,
      icon: String,
      live: RemoteBoolean,
      enabledNow: Boolean,
    ) =
      HaTileCommand(
        label = label,
        icon = requireNotNull(HaIconMap.mdi(icon)) { "mdi:$icon is not bundled" },
        action = HaAction.CallService(domain = "cover", service = service, entityId = id),
        shown = supports(feature),
        enabled = if (assumed) usable else usable.and(live),
        enabledNow = now.usable && supportedNow and feature != 0 && (assumed || enabledNow),
      )
    return HaTileFeature.Commands(
      listOf(
        command(
          COVER_OPEN,
          "open_cover",
          "Open",
          "arrow-up",
          fullyOpen.or(opening).not(),
          !now.fullyOpen && entity.state != "opening",
        ),
        command(
          COVER_STOP,
          "stop_cover",
          "Stop",
          "stop",
          opening.or(closing),
          entity.state == "opening" || entity.state == "closing",
        ),
        command(
          COVER_CLOSE,
          "close_cover",
          "Close",
          "arrow-down",
          fullyClosed.or(closing).not(),
          !now.fullyClosed && entity.state != "closing",
        ),
      ),
    )
  }

  /** [coverOpenClose]'s rules on [entity] as captured. */
  internal data class CoverNow(
    val usable: Boolean,
    val fullyOpen: Boolean,
    val fullyClosed: Boolean,
  )

  internal fun coverNow(entity: EntityState): CoverNow {
    val position = entity.number("current_position")?.coerceIn(0.0, 100.0)
    return CoverNow(
      usable = HaLiveBindings.isAvailable(entity.state),
      fullyOpen = if (position != null) position >= 100.0 else entity.state == "open",
      fullyClosed = if (position != null) position < 1.0 else entity.state == "closed",
    )
  }

  // --- mode selects ---------------------------------------------------------------------------

  /**
   * A climate mode attribute a mode-select feature sets (HA `hui-mode-select-card-feature-base`).
   */
  private data class ModeSpec(
    val attribute: String,
    val modesAttribute: String,
    /** The feature config key that narrows and orders the modes. */
    val configKey: String,
    val service: String,
  )

  private val ClimatePresetModes =
    ModeSpec("preset_mode", "preset_modes", "preset_modes", "set_preset_mode")
  private val ClimateFanModes = ModeSpec("fan_mode", "fan_modes", "fan_modes", "set_fan_mode")
  private val ClimateSwingModes =
    ModeSpec("swing_mode", "swing_modes", "swing_modes", "set_swing_mode")

  /** HA's `HVAC_MODES` order; the feature lists the entity's modes in its reverse (off first). */
  private val HVAC_MODES = listOf("auto", "heat_cool", "heat", "cool", "dry", "fan_only", "off")

  /** HA's English hvac mode names (`component.climate.entity_component._.state`). */
  private val HVAC_MODE_LABELS =
    mapOf(
      "off" to "Off",
      "heat" to "Heat",
      "cool" to "Cool",
      "heat_cool" to "Heat/Cool",
      "auto" to "Auto",
      "dry" to "Dry",
      "fan_only" to "Fan only",
    )

  /** HA's `CLIMATE_HVAC_MODE_ICONS` (the frontend's `data/climate.ts`), as bundled MDI glyphs. */
  private val HVAC_MODE_ICONS: Map<String, ImageVector> =
    mdiIcons(
      "cool" to "snowflake",
      "dry" to "water-percent",
      "fan_only" to "fan",
      "auto" to "thermostat-auto",
      "heat" to "fire",
      "off" to "power",
      "heat_cool" to "sun-snowflake-variant",
    )

  /** HA's `CLIMATE_HVAC_ACTION_TO_MODE`. */
  private val HVAC_ACTION_TO_MODE =
    mapOf(
      "cooling" to "cool",
      "defrosting" to "heat",
      "drying" to "dry",
      "fan" to "fan_only",
      "heating" to "heat",
      "idle" to "off",
      "off" to "off",
      "preheating" to "heat",
    )

  /** HA's `CLIMATE_HVAC_ACTION_ICONS` (the frontend's `data/climate.ts`), as bundled MDI glyphs. */
  private val HVAC_ACTION_ICONS: Map<String, ImageVector> =
    mdiIcons(
      "cooling" to "snowflake",
      "defrosting" to "snowflake-melt",
      "drying" to "water-percent",
      "fan" to "fan",
      "heating" to "fire",
      "idle" to "clock-outline",
      "off" to "power",
      "preheating" to "heat-wave",
    )

  /** A climate glyph when an action or mode has none of its own: HA's `mdi:thermostat`. */
  private val THERMOSTAT: ImageVector = requireNotNull(HaIconMap.mdi("thermostat"))

  private fun mdiIcons(vararg names: Pair<String, String>): Map<String, ImageVector> =
    names.associate { (key, name) ->
      key to requireNotNull(HaIconMap.mdi(name)) { "mdi:$name is not bundled" }
    }

  /**
   * HA's `climate-hvac-modes` feature: the entity's `hvac_modes` (narrowed and ordered by the
   * feature's `hvac_modes`), the current one (the entity's state) selected, each calling
   * `climate.set_hvac_mode`. Icons by default, as HA's `icons` style.
   */
  fun hvacModes(entity: EntityState, config: JsonObject): HaTileFeature.ModeSelect? {
    if (domainOf(entity.entityId) != "climate") return null
    val supported = entity.stringList("hvac_modes")
    val ordered = supported.sortedBy { HVAC_MODES.indexOf(it) }.reversed()
    val modes = filterModes(ordered, config.stringListOrNull("hvac_modes"))
    if (modes.isEmpty()) return null
    val available = HaLiveBindings.isAvailable(entity.state)
    val options = modes.map { mode ->
      HaTileModeOption(
        label = HVAC_MODE_LABELS[mode] ?: humanize(mode),
        icon = HVAC_MODE_ICONS[mode] ?: THERMOSTAT,
        selected = entity.state == mode,
        action =
          if (!available) HaAction.None
          else
            HaAction.CallService(
              domain = "climate",
              service = "set_hvac_mode",
              entityId = entity.entityId,
              serviceData = JsonObject(mapOf("hvac_mode" to JsonPrimitive(mode))),
            ),
      )
    }
    return HaTileFeature.ModeSelect(options, showIcons = showIcons(config, defaultIcons = true))
  }

  private fun modeSelect(
    entity: EntityState,
    config: JsonObject,
    spec: ModeSpec,
    defaultIcons: Boolean,
  ): HaTileFeature.ModeSelect? {
    if (domainOf(entity.entityId) != "climate") return null
    val modes =
      filterModes(entity.stringList(spec.modesAttribute), config.stringListOrNull(spec.configKey))
    if (modes.isEmpty()) return null
    val available = HaLiveBindings.isAvailable(entity.state)
    val current = entity.string(spec.attribute)
    val options = modes.map { mode ->
      HaTileModeOption(
        label = humanize(mode),
        icon = null,
        selected = current == mode,
        action =
          if (!available) HaAction.None
          else
            HaAction.CallService(
              domain = "climate",
              service = spec.service,
              entityId = entity.entityId,
              serviceData = JsonObject(mapOf(spec.attribute to JsonPrimitive(mode))),
            ),
      )
    }
    return HaTileFeature.ModeSelect(options, showIcons = showIcons(config, defaultIcons))
  }

  /**
   * HA's `filterModes`: the configured modes the entity supports, in the configured order, else
   * every supported mode.
   */
  private fun filterModes(supported: List<String>, selected: List<String>?): List<String> =
    selected?.filter { it in supported } ?: supported

  /**
   * HA's `style`: `icons` draws icons, `buttons` labels; `dropdown` (a menu a document can't open)
   * draws labelled buttons too.
   */
  private fun showIcons(config: JsonObject, defaultIcons: Boolean): Boolean =
    when (config.string("style")) {
      "icons" -> true
      "buttons",
      "dropdown" -> false
      else -> defaultIcons
    }

  // --- helpers --------------------------------------------------------------------------------

  private fun domainOf(entityId: String): String = entityId.substringBefore('.')

  /**
   * An absolute timestamp. HA shows `last_changed` relative ("5 minutes ago"), which a baked
   * document re-encoded only on data changes would leave stale.
   */
  private fun formatTimestamp(epochMillis: Long): String =
    formatDateTime(
      Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.currentSystemDefault()),
      "d MMM HH:mm",
      english = true,
    )

  /** `fan_only` → `Fan only`: HA's untranslated fallback, as [formatState] does for states. */
  private fun humanize(raw: String): String =
    raw.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }

  private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.stringListOrNull(key: String): List<String>? =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

  private fun EntityState.string(key: String): String? = attributes.string(key)

  private fun EntityState.number(key: String): Double? {
    val p = attributes[key] as? JsonPrimitive ?: return null
    return p.doubleOrNull ?: p.longOrNull?.toDouble()
  }

  private fun EntityState.stringList(key: String): List<String> =
    attributes.stringListOrNull(key).orEmpty()
}
