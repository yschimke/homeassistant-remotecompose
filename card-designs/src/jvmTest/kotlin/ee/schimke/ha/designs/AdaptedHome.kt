package ee.schimke.ha.designs

import ee.schimke.ha.design.adapter.AdaptedCard
import ee.schimke.ha.design.adapter.AdapterHome
import ee.schimke.ha.design.adapter.CardAdapter
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * A made-up home a custom card is in: the card's config, what its integration answers, the home's
 * devices and entities, and their states.
 */
internal class AdaptedHome(val json: JsonObject) {
  val card: JsonObject = json.getValue("card").jsonObject

  val home: AdapterHome =
    AdapterHome(
      entities =
        list("entities").map {
          AdapterHome.Entity(
            entityId = it.string("entity_id")!!,
            name = it.string("name"),
            deviceId = it.string("device_id"),
            areaId = it.string("area_id"),
            deviceClass = it.string("device_class"),
            icon = it.string("icon"),
            category = it.string("entity_category"),
          )
        },
      devices =
        list("devices").map {
          AdapterHome.Device(
            id = it.string("id")!!,
            name = it.string("name"),
            model = it.string("model"),
            areaId = it.string("area_id"),
          )
        },
    )

  val snapshot: HaSnapshot =
    HaSnapshot(
      states =
        list("states").associate {
          val id = it.string("entity_id")!!
          id to
            EntityState(
              entityId = id,
              state = it.string("state")!!,
              attributes = it.getValue("attributes").jsonObject,
            )
        },
    )

  fun adapt(adapter: CardAdapter): AdaptedCard =
    adapter.adapt(card, json.getValue("reads").jsonObject, home)

  private fun list(name: String): List<JsonObject> =
    (json[name] as? JsonArray)?.jsonArray.orEmpty().map { it.jsonObject }

  private fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull

  companion object {
    fun parse(text: String): AdaptedHome = AdaptedHome(Json.parseToJsonElement(text).jsonObject)

    /** A small house drawn in House Plan, with one of everything its adapter handles. */
    fun housePlan(): AdaptedHome =
      parse(
        AdaptedHome::class
          .java
          .getResourceAsStream("/card-adapters/house-plan-home.json")!!
          .use { it.readBytes() }
          .decodeToString(),
      )
  }
}
