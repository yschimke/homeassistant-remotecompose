package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.cardVisible
import ee.schimke.ha.rc.cardDataSignature
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

val EntityFilterCardConverterTest by testSuite {
  testFixture {
    object {
      val registry = defaultRegistry()
    }
  } asContextForEach
    {
      test("without a state filter shows the entities tiles treat as active") {
        assertEquals(
          listOf(
            "light.kitchen",
            "lock.front",
            "climate.living_room",
            "cover.garage",
            "valve.garden",
          ),
          filteredEntities(card(), snapshot),
        )
      }

      test("an explicit state filter still matches raw states") {
        assertEquals(listOf("lock.back"), filteredEntities(card(listOf("unlocked")), snapshot))
      }

      test("an invalid regex filter matches nothing instead of throwing") {
        val filter =
          JsonObject(mapOf("operator" to JsonPrimitive("regex"), "value" to JsonPrimitive("(")))
        val raw = JsonObject(card().raw + ("state_filter" to JsonArray(listOf(filter))))
        assertEquals(
          emptyList<String>(),
          filteredEntities(CardConfig("entity-filter", raw), snapshot),
        )
      }

      test("a valid regex filter still matches") {
        val filter =
          JsonObject(mapOf("operator" to JsonPrimitive("regex"), "value" to JsonPrimitive("un.*")))
        val raw = JsonObject(card().raw + ("state_filter" to JsonArray(listOf(filter))))
        assertEquals(
          listOf("lock.back"),
          filteredEntities(CardConfig("entity-filter", raw), snapshot),
        )
      }

      test("a regex filter searches the state as home assistants reg exp test does") {
        // HA evaluates `RegExp(value).test(state)`: a match anywhere in the state counts.
        assertEquals(
          listOf("lock.front", "lock.back"),
          filteredEntities(regexCard("lock"), snapshot),
        )
        assertEquals(
          listOf("cover.garage", "valve.garden"),
          filteredEntities(regexCard("^open"), snapshot),
        )
        // Anchoring both ends still asks for the whole state.
        assertEquals(listOf("valve.garden"), filteredEntities(regexCard("^open$"), snapshot))
      }

      test("conditions are about each entity in turn") {
        val filtered = filter("""{"conditions":[{"condition":"state","state":["on","locked"]}]}""")
        assertEquals(listOf("light.kitchen", "lock.front"), filteredEntities(filtered, snapshot))
      }

      test("a nested or numeric condition is about the entity too") {
        val filtered =
          filter(
            """{"conditions":[{"condition":"or","conditions":[
              {"condition":"numeric_state","above":20},{"condition":"state","state":"unlocked"}]}]}""",
          )
        assertEquals(listOf("lock.back", "sensor.temp"), filteredEntities(filtered, snapshot))
      }

      test("a condition on another entity applies to all") {
        val filtered =
          filter(
            """{"conditions":[{"condition":"state","entity":"lock.back","state":"locked"}]}""",
          )
        assertEquals(emptyList(), filteredEntities(filtered, snapshot))
      }

      test("an entity's own filter stands in for the card's, and its name is kept") {
        val filtered =
          filter(
            """{"state_filter":["on"],"entities":["light.kitchen",
              {"entity":"light.hall","name":"Hall","state_filter":["off"]}]}""",
          )
        assertEquals(listOf("light.kitchen", "light.hall"), filteredEntities(filtered, snapshot))
        val shown = EntityFilterCardConverter().designDelegate(filtered, snapshot)
        assertEquals(
          Json.parseToJsonElement(
            """{"type":"entities","entities":["light.kitchen",
              {"entity":"light.hall","name":"Hall","state_filter":["off"]}]}""",
          ),
          shown.raw,
        )
      }

      test("show empty false hides the card while nothing matches") {
        val filtered = filter("""{"state_filter":["jammed"],"show_empty":false}""")
        assertFalse(cardVisible(filtered, snapshot))
        assertTrue(cardVisible(filtered, withState("lock.front", "jammed")))
        assertTrue(cardVisible(filter("""{"state_filter":["jammed"]}"""), snapshot))
      }

      test("an entity starting or stopping to match re encodes the card") {
        val base = assertNotNull(registry.cardDataSignature(card(), snapshot))
        // light.hall turning on joins the filtered glance: the captured document must be rebuilt.
        assertNotEquals(base, registry.cardDataSignature(card(), withState("light.hall", "on")))
        // light.kitchen turning off leaves it.
        assertNotEquals(base, registry.cardDataSignature(card(), withState("light.kitchen", "off")))
        assertEquals(base, registry.cardDataSignature(card(), snapshot), "deterministic")
      }

      test("a shown entitys new value re encodes the card too") {
        // A re-encode card takes no binding push, so a row's value is in the signature as well.
        val filtered = card(listOf("21.5", "22.0"))
        val base = assertNotNull(registry.cardDataSignature(filtered, snapshot))
        assertNotEquals(
          base,
          registry.cardDataSignature(filtered, withState("sensor.temp", "22.0")),
        )
      }
    }
}

private val states =
  mapOf(
    "light.kitchen" to "on",
    "light.hall" to "off",
    "lock.front" to "locked",
    "lock.back" to "unlocked",
    "climate.living_room" to "heat",
    "climate.bedroom" to "off",
    "cover.garage" to "opening",
    "valve.garden" to "open",
    "sensor.temp" to "21.5",
  )

private val snapshot = HaSnapshot(states = states.mapValues { (id, s) -> EntityState(id, s) })

private fun card(stateFilter: List<String>? = null) =
  CardConfig(
    type = "entity-filter",
    raw =
      JsonObject(
        buildMap {
          put("type", JsonPrimitive("entity-filter"))
          put("entities", JsonArray(states.keys.map(::JsonPrimitive)))
          stateFilter?.let { put("state_filter", JsonArray(it.map(::JsonPrimitive))) }
        },
      ),
  )

private fun filter(config: String) =
  CardConfig("entity-filter", JsonObject(card().raw + Json.parseToJsonElement(config).jsonObject))

private fun regexCard(pattern: String): CardConfig {
  val filter =
    JsonObject(mapOf("operator" to JsonPrimitive("regex"), "value" to JsonPrimitive(pattern)))
  return CardConfig(
    "entity-filter",
    JsonObject(card().raw + ("state_filter" to JsonArray(listOf(filter)))),
  )
}

private fun withState(id: String, state: String) =
  snapshot.copy(states = snapshot.states + (id to EntityState(id, state)))
