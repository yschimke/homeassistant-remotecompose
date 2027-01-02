package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcCoreText
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcTextLayout
import ee.schimke.ha.client.design.DesignPublisher
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A card drawn for a place of a known size on a small player's screen (`SizedCardConverter`). */
val SizedCardTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    test("a sized thermostat has an exact design, bound to its own slots") {
      val (match, _) = drawn(sized(262, 156, thermostat("climate.study")))
      assertTrue(match.exact)
      assertEquals("custom:terrazzo-sized-card", match.key.cardType)
      assertEquals(
        "19.5°C",
        match.bindings["climate.s0.attributes.current_temperature_label"]?.content,
      )
    }

    test("beside another, each keeps its slot, its name and its buttons") {
      val row =
        container(
          "horizontal-stack",
          container("vertical-stack", sized(262, 156, thermostat("climate.study"))),
          container("vertical-stack", sized(262, 156, thermostat("climate.attic"))),
        )
      val (match, bytes) = drawn(row)
      assertEquals("Study", match.bindings["climate.s0.name"]?.content)
      assertEquals("Attic", match.bindings["climate.s1.name"]?.content)
      val document = RcDocumentCodec.decode(bytes)
      val names = document.namedVariables.map { it.name }
      assertContains(names, "USER:climate.s0.name")
      assertContains(names, "USER:climate.s1.name")
      val texts = document.operations.filterIsInstance<RcTextData>().map { it.text }
      for (slot in listOf("climate.s0", "climate.s1")) {
        assertEquals(2, texts.count { "set_temperature" in it && slot in it }, "− and + of $slot")
      }
    }

    test("a place with no room for the buttons has the dial alone") {
      val (_, bytes) = drawn(sized(130, 156, thermostat("climate.study")))
      val texts = RcDocumentCodec.decode(bytes).operations.filterIsInstance<RcTextData>()
      assertFalse(texts.any { "set_temperature" in it.text })
    }

    for ((what, card) in
      listOf(
        "tile" to card("tile", "light.hall"),
        "button" to card("button", "light.hall"),
        "gauge" to card("gauge", "sensor.humidity"),
        "sensor" to card("sensor", "sensor.humidity"),
      )) {
      test("a $what can have a size") { assertTrue(drawn(sized(262, 120, card)).first.exact) }
    }

    test("a tile that says it is unavailable has no label over its name") {
      val (match, bytes) = drawn(sized(262, 130, card("tile", "light.gone")), "expressive")
      assertEquals("Gone", match.bindings["light.s0.name"]?.content)
      val drawn = RcDocumentCodec.decode(bytes).operations
      assertEquals(2, drawn.count { it is RcCoreText || it is RcTextLayout }, "its name and state")
    }

    test("a graph with limits for its y-axis has the design of one without") {
      val graph = buildJsonObject {
        put("type", "history-graph")
        put("entities", JsonArray(listOf(JsonPrimitive("sensor.humidity"))))
      }
      val limits =
        mapOf("min_y_axis" to -4, "max_y_axis" to 2).mapValues { JsonPrimitive(it.value) }
      val limited = JsonObject(graph + limits + ("fit_y_data" to JsonPrimitive(true)))
      val (match, _) = drawn(sized(262, 200, limited))
      assertTrue(match.exact)
      assertEquals(drawn(sized(262, 200, graph)).first.sha256, match.sha256)
    }

    for ((what, card) in
      listOf(
        "no height" to JsonObject(sized(262, 156, card("tile", "light.hall")) - "height"),
        "a height of nothing" to sized(262, 0, card("tile", "light.hall")),
        "two cards" to
          buildJsonObject {
            put("type", "custom:terrazzo-sized-card")
            put("width", 262)
            put("height", 156)
            put("cards", JsonArray(List(2) { card("tile", "light.hall") }))
          },
      )) {
      test("one with $what has no design") {
        assertNull(CardResolve.resolveExact(generator(), request(card)))
      }
    }
  }

private fun card(type: String, entity: String) = buildJsonObject {
  put("type", type)
  put("entity", entity)
}

private fun thermostat(entity: String) = card("thermostat", entity)

private fun sized(width: Int, height: Int, card: JsonObject) = buildJsonObject {
  put("type", "custom:terrazzo-sized-card")
  put("width", width)
  put("height", height)
  put("cards", JsonArray(listOf(card)))
}

private fun container(type: String, vararg cards: JsonObject) = buildJsonObject {
  put("type", type)
  put("cards", JsonArray(cards.toList()))
}

private val states = buildJsonObject {
  fun entity(id: String, state: String, name: String, vararg attributes: Pair<String, Any>) =
    put(
      id,
      buildJsonObject {
        put("state", state)
        put(
          "attributes",
          buildJsonObject {
            put("friendly_name", name)
            for ((key, value) in attributes) {
              if (value is Number) put(key, value) else put(key, value.toString())
            }
          },
        )
      },
    )
  val warm = arrayOf<Pair<String, Any>>("current_temperature" to 19.5, "temperature" to 21)
  entity("climate.study", "heat", "Study", *warm)
  entity("climate.attic", "heat", "Attic", *warm)
  entity("light.hall", "on", "Hall")
  entity("light.gone", "unavailable", "Gone")
  entity("sensor.humidity", "44", "Humidity", "unit_of_measurement" to "%")
}

private fun request(card: JsonObject, style: String = "braun"): ResolveRequest =
  ResolveRequest.parse(
    buildJsonObject {
      put("card", card)
      put("states", states)
      put("cardStyle", style)
      put("dark", true)
      put(
        "player",
        buildJsonObject {
          put(
            "display",
            buildJsonObject {
              put("width", 533)
              put("height", 320)
            },
          )
        },
      )
    },
  )

private suspend fun drawn(card: JsonObject, style: String = "braun"): Pair<CardMatch, ByteArray> {
  val generator = generator()
  val match = assertNotNull(CardResolve.resolveExact(generator, request(card, style)))
  return match to assertNotNull(generator.blob(match.sha256))
}

private fun generator(): DesignGenerator {
  val dir = Files.createTempDirectory("sized-cards").toFile()
  DesignPublisher.publish(emptyList(), serial = 1, nowEpochMs = 1_000).files.forEach { (path, bytes)
    ->
    File(dir, path).also { it.parentFile.mkdirs() }.writeBytes(bytes)
  }
  return DesignGenerator(LibraryHolder(dir))
}
