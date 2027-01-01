@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.cards

import androidx.compose.ui.graphics.vector.ImageVector
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignProperties
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.DesignTemplateInput
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cardTapAction
import ee.schimke.ha.rc.components.HaWeatherDay
import ee.schimke.ha.rc.components.HaWeatherExtra
import ee.schimke.ha.rc.components.HaWeatherForecastData
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.design.DesignedCardConverter
import ee.schimke.ha.rc.formatValueWithUnit
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.ha.rc.weatherConditionLabel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * `weather-forecast` card. Reads the weather entity's `temperature` / `forecast` attributes from
 * the snapshot, renders the current condition + an optional daily forecast strip. The forecast
 * array isn't part of the standard state attributes — we look for it under `forecast` (legacy) or
 * `forecast.daily` (post-2024 weather service); if neither is present we skip the strip.
 *
 * Its layout is its card design, `weather-forecast.uid` ([WeatherDesignParts]): the full card, with
 * its conditions chips, on a dashboard. In a launcher cell, below 300 dp wide (the short `4×1`
 * cell, #355) the Wide current row alone, and above it the current row over the forecast strip,
 * filling a taller cell; the chips stay in the app card, since one width gate can't tell a cramped
 * `5×2` from a roomy `6×3`. In a Wear slot, its Small or Large form either side of 80 dp tall.
 */
class WeatherForecastCardConverter : DesignedCardConverter() {
  override val cardType: String = CardTypes.WEATHER_FORECAST

  // Baked, non-bindable content (see CardConverter.dataSignature):
  // re-encode when any referenced entity's snapshot data moves.
  override fun dataSignature(card: CardConfig, snapshot: HaSnapshot): String =
    cardDataSignature(cardEntityIds(card), snapshot)

  // Height hint for the Wrap render — the dashboard card and, crucially, the
  // Add-to-Home-Screen preview (WidgetInstallSheet sizes its preview box from
  // cardHeightDp and renders in Wrap mode). The Wrap card stacks current row +
  // high/low + forecast strip + the conditions-chip row, so it needs the full
  // ~231 dp at the card type scale; advertising the shorter forecast-only height
  // (or the older 224 dp, which cut the chips' labels off) clipped the chips in
  // that pin preview. The Fixed widget tiers don't draw the chips and simply
  // fill whatever (smaller) cell they're given, so over-reserving here is
  // harmless — the forecast strip grows to take up the slack.
  override fun naturalHeightDp(card: CardConfig, snapshot: HaSnapshot): Int = 232

  /**
   * A weather card renders from a card design. Structure: the current condition's icon, each
   * forecast day's icon, and which extra read-outs exist; the temperature
   * (`<slot>.attributes.temperature_label`), condition (`<slot>.state`), today's high / low and
   * every day's and read-out's text are bindings.
   */
  override fun designProperties(card: CardConfig, snapshot: HaSnapshot): DesignProperties? {
    // `show_current: true` is the default this card always draws; `false` it can't, so no design.
    val keys =
      card.raw.keys -
        setOfNotNull(
          "show_current"
            .takeIf { (card.raw["show_current"] as? JsonPrimitive)?.booleanOrNull == true },
        )
    if (!setOf("type", "entity", "name", "show_forecast", "forecast_type").containsAll(keys))
      return null
    val entityId = card.raw["entity"]?.primitiveOrNull?.content ?: return null
    val entity = snapshot.states[entityId] ?: return null
    if (CardDesignSlots.domainOf(entityId) != "weather") return null
    val attrs = entity.attributes
    val days = forecastDays(card, entityId, snapshot, attrs)
    return DesignProperties.build {
      string("icon", iconKey(entity.state))
      enum("days", days.size)
      days.forEachIndexed { i, day ->
        string(
          "d$i.icon",
          iconKey((day as? JsonObject)?.get("condition")?.primitiveOrNull?.content),
        )
      }
      string("extras", extraKinds(attrs).joinToString(",").ifEmpty { "-" })
    }
  }

  override fun designTemplate(properties: DesignProperties): DesignTemplateInput? {
    val icon = properties["icon"] ?: return null
    val dayCount = properties["days"]?.toIntOrNull() ?: return null
    val slot = CardDesignSlots.slotId("weather", 0)
    val extras = properties["extras"]?.split(',')?.filter { it.isNotEmpty() && it != "-" }.orEmpty()
    val forecast =
      kotlinx.serialization.json.buildJsonArray {
        repeat(dayCount) { i ->
          addJsonObject {
            put("condition", properties["d$i.icon"] ?: iconKey(null))
            put("temperature", "0")
            put("templow", "0")
            put("datetime", "2000-01-0${(i % 7) + 1}T00:00:00")
          }
        }
      }
    val attributes = buildMap {
      put("temperature", "0")
      for (kind in extras) put(kind, "0")
    }
    val entity =
      CardDesignSlots.templateEntity(slot, placeholderState = icon, attributes = attributes).let {
        it.copy(attributes = JsonObject(it.attributes + ("forecast" to forecast)))
      }
    val card =
      CardConfig(
        type = cardType,
        raw =
          buildJsonObject {
            put("type", cardType)
            put("entity", slot)
            if (dayCount == 0) put("show_forecast", false)
          },
      )
    return DesignTemplateInput(card, HaSnapshot(states = mapOf(slot to entity)))
  }

  override fun designBindings(card: CardConfig, snapshot: HaSnapshot): CardSnapshotBindings {
    val data = weatherData(card, snapshot)
    val entityId =
      card.raw["entity"]?.primitiveOrNull?.content
        ?: return CardSnapshotBindings(emptyMap(), emptyMap(), emptyMap(), emptyMap())
    val slot = CardDesignSlots.slotId(CardDesignSlots.domainOf(entityId), 0)
    return CardSnapshotBindings(
      buildMap {
        put("$slot.state", formatCondition(snapshot.states[entityId]?.state ?: "unknown"))
        put("$slot.attributes.temperature_label", data.temperature)
        data.highLow?.let { put("card.high_low", it) }
        data.extras.forEachIndexed { i, extra -> put("card.extra.$i", extra.value) }
        data.days.forEachIndexed { i, day ->
          put("card.day.$i.label", day.label)
          put("card.day.$i.high", day.high)
          put("card.day.$i.low", day.low)
        }
      },
      emptyMap(),
      emptyMap(),
      emptyMap(),
    )
  }
}

/**
 * Supplementary current-conditions read-outs pulled from the weather entity's attributes — the same
 * "feels like / humidity / wind / pressure" data HA shows under its weather card. Each entry is
 * emitted only when its attribute is present; the row is capped so it stays a single tidy line on
 * the widest widget.
 */
private fun weatherExtras(
  attrs: Map<String, kotlinx.serialization.json.JsonElement>,
): List<HaWeatherExtra> {
  fun attr(key: String): String? = attrs[key]?.primitiveOrNull?.content?.takeIf { it.isNotBlank() }
  val extras = mutableListOf<HaWeatherExtra>()
  attr("apparent_temperature")?.let {
    val unit = attr("temperature_unit") ?: "°"
    extras += HaWeatherExtra(weatherAttrIcon("thermometer"), "Feels", formatValueWithUnit(it, unit))
  }
  attr("humidity")?.let {
    extras +=
      HaWeatherExtra(weatherAttrIcon("water-percent"), "Humidity", formatValueWithUnit(it, "%"))
  }
  attr("wind_speed")?.let {
    val unit = attr("wind_speed_unit") ?: ""
    extras +=
      HaWeatherExtra(weatherAttrIcon("weather-windy"), "Wind", formatValueWithUnit(it, unit))
  }
  attr("pressure")?.let {
    val unit = attr("pressure_unit") ?: ""
    extras += HaWeatherExtra(weatherAttrIcon("gauge"), "Pressure", formatValueWithUnit(it, unit))
  }
  attr("uv_index")?.let {
    extras += HaWeatherExtra(weatherAttrIcon("weather-sunny"), "UV", formatValueWithUnit(it, ""))
  }
  attr("cloud_coverage")?.let {
    extras +=
      HaWeatherExtra(weatherAttrIcon("weather-cloudy"), "Cloud", formatValueWithUnit(it, "%"))
  }
  // Cap to keep the chips on one row even on the widest widget; the first
  // four (feels / humidity / wind / pressure) are the most useful glance.
  return extras.take(4)
}

/** The condition's glyph, as Home Assistant's weather entity draws it (`weather-pouring`, …). */
private fun weatherIcon(condition: String?): ImageVector = HaIconMap.weatherCondition(condition)

/** An attribute read-out's glyph, as HA's weather card draws it (`weatherAttrIcons`). */
private fun weatherAttrIcon(name: String): ImageVector = HaIconMap.mdi(name) ?: HaIconMap.Fallback

/** The condition as Home Assistant's frontend names it ([weatherConditionLabel]). */
internal fun formatCondition(state: String): String =
  weatherConditionLabel(state)
    ?: state.replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercaseChar() }

/**
 * Best-effort short weekday label from an ISO-8601 datetime — we don't parse the zone, just take
 * the date part and convert. Returns null if the input doesn't look parseable.
 */
private fun formatDayLabel(datetime: String?): String? {
  if (datetime.isNullOrEmpty()) return null
  val datePart = datetime.substringBefore('T')
  val parts = datePart.split('-')
  if (parts.size != 3) return null
  val (y, m, d) = parts
  val year = y.toIntOrNull() ?: return null
  val month = m.toIntOrNull() ?: return null
  val day = d.toIntOrNull() ?: return null
  // Zeller's-ish — day-of-week from the proleptic Gregorian calendar.
  val q = day
  val mAdj = if (month < 3) month + 12 else month
  val yAdj = if (month < 3) year - 1 else year
  val k = yAdj % 100
  val j = yAdj / 100
  val h = (q + 13 * (mAdj + 1) / 5 + k + k / 4 + j / 4 + 5 * j) % 7
  return when (h) {
    0 -> "Sat"
    1 -> "Sun"
    2 -> "Mon"
    3 -> "Tue"
    4 -> "Wed"
    5 -> "Thu"
    6 -> "Fri"
    else -> null
  }
}

/** The card's data for [card] and [snapshot]: what it draws, and what a template binds. */
internal fun weatherData(card: CardConfig, snapshot: HaSnapshot): HaWeatherForecastData {
  val entityId = card.raw["entity"]?.primitiveOrNull?.content
  val entity = entityId?.let { snapshot.states[it] }
  val attrs = entity?.attributes ?: emptyMap<String, kotlinx.serialization.json.JsonElement>()
  val name =
    card.raw["name"]?.primitiveOrNull?.content
      ?: attrs["friendly_name"]?.primitiveOrNull?.content
      ?: entityId
      ?: "Weather"
  val condition = entity?.state ?: "unknown"
  val tempUnit = attrs["temperature_unit"]?.primitiveOrNull?.content ?: "°"
  val temp = attrs["temperature"]?.primitiveOrNull?.content
  val temperature = temp?.let { formatValueWithUnit(it, tempUnit) } ?: "—"
  val showForecast =
    card.raw["show_forecast"]?.primitiveOrNull?.content?.toBooleanStrictOrNull() ?: true

  val forecast = forecastList(card, entityId, snapshot, attrs)
  val days =
    if (showForecast)
      forecast.take(5).mapNotNull { day ->
        val obj = day as? JsonObject ?: return@mapNotNull null
        val cond = obj["condition"]?.primitiveOrNull?.content
        val high = obj["temperature"]?.primitiveOrNull?.content
        val low = obj["templow"]?.primitiveOrNull?.content
        val dt = obj["datetime"]?.primitiveOrNull?.content
        HaWeatherDay(
          label = formatDayLabel(dt) ?: "",
          // As Home Assistant's own card has it: a day's column is too narrow for the unit.
          high = high?.let { "$it°" } ?: "—",
          low = low?.let { "$it°" } ?: "—",
          icon = weatherIcon(cond),
        )
      }
    else emptyList()

  // Today's high / low — the first forecast day is "today"; surface it
  // under the headline temperature to match HA's tile-styled weather card.
  val highLow =
    (forecast.firstOrNull() as? JsonObject)
      ?.takeIf { days.isNotEmpty() }
      ?.let { today ->
        listOf("temperature", "templow").joinToString(" / ") { key ->
          today[key]?.primitiveOrNull?.content?.let { formatValueWithUnit(it, tempUnit) } ?: "—"
        }
      }

  return HaWeatherForecastData(
    entityId = entityId,
    name = name,
    condition = LiveValues.state(entityId, formatCondition(condition)),
    temperature = temperature,
    supportingLine = null,
    highLow = highLow,
    icon = weatherIcon(condition),
    days = days,
    extras = weatherExtras(attrs),
    tapAction = cardTapAction(card, entityId),
  )
}

/** The forecast days the card shows: up to five, none when `show_forecast` is off. */
private fun forecastDays(
  card: CardConfig,
  entityId: String,
  snapshot: HaSnapshot,
  attrs: Map<String, kotlinx.serialization.json.JsonElement>,
): List<kotlinx.serialization.json.JsonElement> {
  val showForecast =
    card.raw["show_forecast"]?.primitiveOrNull?.content?.toBooleanStrictOrNull() ?: true
  if (!showForecast) return emptyList()
  return forecastList(card, entityId, snapshot, attrs).take(5).filter { it is JsonObject }
}

/**
 * The card's forecast: the one the host loaded for its `forecast_type` (`daily` by default) into
 * [HaSnapshot.forecasts], else the `forecast` attribute weather entities carried before Home
 * Assistant 2024.3 (and a template's placeholder still does).
 */
private fun forecastList(
  card: CardConfig,
  entityId: String?,
  snapshot: HaSnapshot,
  attrs: Map<String, kotlinx.serialization.json.JsonElement>,
): JsonArray {
  val type = (card.raw["forecast_type"] as? JsonPrimitive)?.contentOrNull ?: "daily"
  return (entityId?.let { snapshot.forecasts[it] }?.get(type) as? JsonArray)
    ?: (attrs["forecast"] as? JsonArray)
    ?: ((attrs["forecast"] as? JsonObject)?.get("daily") as? JsonArray)
    ?: JsonArray(emptyList())
}

/** Which read-outs [weatherExtras] shows, by attribute. */
private fun extraKinds(attrs: Map<String, kotlinx.serialization.json.JsonElement>): List<String> =
  listOf("apparent_temperature", "humidity", "wind_speed", "pressure", "uv_index").filter {
    attrs[it]?.primitiveOrNull?.content?.isNotBlank() == true
  }

/** A condition's design key: conditions share a design only when they share a glyph. */
private fun iconKey(condition: String?): String = HaIconMap.weatherConditionKey(condition)
