package ee.schimke.ha.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.adapter.AdaptedCard
import ee.schimke.ha.design.adapter.AdaptedColor
import ee.schimke.ha.design.adapter.AdaptedEntity
import ee.schimke.ha.design.adapter.AdaptedLayer
import ee.schimke.ha.design.adapter.AdaptedPoint
import ee.schimke.ha.design.adapter.AdaptedShape
import ee.schimke.ha.design.adapter.AdapterException
import ee.schimke.ha.design.adapter.AdapterHome
import ee.schimke.ha.design.adapter.CardAdapter
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

val CardAdapterTest by testSuite {
  // What an expression gives, seen as a label's text.
  for ((expression, expected) in
    listOf(
      """{"get": "card.names.1"}""" to "two",
      """{"get": "card.missing.deeper"}""" to null,
      """{"at": [{"get": "card.places"}, "a.b", "name"]}""" to "dotted",
      """{"first": [{"get": "card.missing"}, "fallback"]}""" to "fallback",
      """{"concat": ["a", 1.5, 2]}""" to "a1.52",
      """{"concat": ["a", null]}""" to null,
      """{"add": [1, 2, 3]}""" to "6",
      """{"add": [1, "2"]}""" to null,
      """{"div": [1, 0]}""" to null,
      """{"if": [{"lt": [1, 2]}, "less", "more"]}""" to "less",
      """{"if": [{"in": ["two", {"get": "card.names"}]}, "yes", "no"]}""" to "yes",
      """{"if": [{"not": []}, "empty", "full"]}""" to "empty",
      """{"after": ["device:x", "device:"]}""" to "x",
      """{"after": ["entity:x", "device:"]}""" to null,
      """{"match": {"text": "Smart PLUG", "cases": [[["lamp"], "l"], [["plug"], "p"]]}}""" to "p",
      """{"len": {"flat": [[1, 2], [3]]}}""" to "3",
      """{"at": [{"map": {"in": [1, 2], "as": "n", "to": {"mul": [{"get": "n"}, 10]}}}, 1]}""" to
        "20",
      """{"find": {"in": {"get": "card.names"}, "as": "n", "where": {"eq": [{"get": "n"}, "two"]}}}""" to
        "two",
      """{"at": [{"index": {"in": [{"get": "card.places.x"}], "as": "p", "by": {"get": "p.id"}}}, "k", "name"]}""" to
        "indexed",
      """{"len": {"entries": {"get": "card.places"}}}""" to "2",
      """{"at": [{"box": [[1, 1], [3, 5]]}, "cy"]}""" to "3",
      """{"at": [{"entities": {"device": "d1", "domains": ["light", "sensor"]}}, 0]}""" to
        "light.lamp",
      """{"at": [{"entities": {"area": "attic", "device_class": "temperature"}}, 0]}""" to
        "sensor.air",
      """{"entity": ["sensor.air", "device_class"]}""" to "temperature",
      """{"device": ["d1", "name"]}""" to "Lamp",
    )) {
    test("$expression is $expected") {
      val card = adapt("""{"label": {"at": [0, 0], "text": $expression}}""")
      assertEquals(expected, (card.shapes.singleOrNull() as AdaptedShape.Label?)?.text)
    }
  }

  test("points are placed on the canvas in proportion") {
    val card =
      adapt(
        """{"polygon": {"points": [[0, 0], [10, 0], [10, 5]], "fill": "surface", "width": 1}}""",
      )
    assertEquals(500f, card.height)
    assertEquals(
      AdaptedShape.Polygon(
        points = listOf(AdaptedPoint(0f, 0f), AdaptedPoint(1000f, 0f), AdaptedPoint(1000f, 500f)),
        fill = AdaptedColor.Theme(AdaptedColor.Role.Surface),
        stroke = null,
        strokeWidth = 100f,
      ),
      card.shapes.single(),
    )
  }

  for ((color, expected) in
    listOf(
      "\"#102030\"" to AdaptedColor.Fixed(0xFF102030.toInt()),
      "\"#10203040\"" to AdaptedColor.Fixed(0x40102030),
      "\"accent\"" to AdaptedColor.Theme(AdaptedColor.Role.Accent),
      """["line", 0.5]""" to AdaptedColor.Theme(AdaptedColor.Role.Line, 0.5f),
      """["when_on", "light.lamp", "active", "muted"]""" to
        AdaptedColor.ByState(
          0,
          AdaptedColor.Theme(AdaptedColor.Role.Active),
          AdaptedColor.Theme(AdaptedColor.Role.Muted),
        ),
      """["below", "sensor.air", 20, "alert", "muted"]""" to
        AdaptedColor.ByReading(
          0,
          20f,
          AdaptedColor.Theme(AdaptedColor.Role.Alert),
          AdaptedColor.Theme(AdaptedColor.Role.Muted),
        ),
      """["below", "sensor.air", null, "alert", "muted"]""" to
        AdaptedColor.Theme(AdaptedColor.Role.Muted),
      """["when_on", null, "active", "muted"]""" to AdaptedColor.Theme(AdaptedColor.Role.Muted),
      "\"url(https://example.com)\"" to AdaptedColor.Theme(AdaptedColor.Role.Line),
    )) {
    test("the colour $color is $expected") {
      val card = adapt("""{"line": {"from": [0, 0], "to": [1, 1], "color": $color}}""")
      assertEquals(expected, assertIs<AdaptedShape.Line>(card.shapes.single()).color)
    }
  }

  test("a bar follows its entity between its ends") {
    val card =
      adapt("""{"bar": {"from": [0, 1], "to": [10, 1], "width": 1, "entity": "sensor.air"}}""")
    assertEquals(
      AdaptedShape.Bar(
        from = AdaptedPoint(0f, 100f),
        to = AdaptedPoint(1000f, 100f),
        width = 100f,
        slot = 0,
        min = 0f,
        max = 100f,
        color = AdaptedColor.Theme(AdaptedColor.Role.Accent),
        track = null,
      ),
      card.shapes.single(),
    )
  }

  for ((what, fields) in
    mapOf(
      "without an entity" to """"entity": {"get": "card.missing"}""",
      "with its ends the wrong way round" to """"entity": "sensor.air", "min": 5, "max": 1""",
    )) test("a bar $what isn't drawn") {
    assertTrue(adapt("""{"bar": {"from": [0, 1], "to": [10, 1], $fields}}""").shapes.isEmpty())
  }

  for ((align, room) in mapOf("start" to 800f, "end" to 200f, "center" to 1000f)) test(
    "a label aligned to its $align has the room up to the edge",
  ) {
    val card = adapt("""{"label": {"at": [2, 1], "text": "x", "align": "$align"}}""")
    val label = assertIs<AdaptedShape.Label>(card.shapes.single())
    assertEquals(align, label.align.name.lowercase())
    assertEquals(room, label.maxWidth)
  }

  for ((entity, toggles) in
    listOf(
      "light.lamp" to true,
      "switch.pump" to true,
      "lock.door" to false,
      "cover.garage" to false,
      "alarm_control_panel.house" to false,
      "button.restart" to false,
    )) {
    test(
      "a tap ${if (toggles) "switches" else "only shows"} $entity where an adapter asks to toggle",
    ) {
      val card = adapt("""{"marker": {"at": [1, 1], "entity": "$entity", "tap": "toggle"}}""")
      assertEquals(listOf(AdaptedEntity(entity, toggles)), card.entities)
    }
  }

  test("a tap shows details unless an adapter asks") {
    val card = adapt("""{"marker": {"at": [1, 1], "entity": "light.lamp"}}""")
    assertEquals(listOf(AdaptedEntity("light.lamp", false)), card.entities)
  }

  test("an entity is one slot however often it is drawn") {
    val card =
      adapt(
        """{"marker": {"at": [1, 1], "entity": "light.lamp"}}""",
        """{"label": {"at": [1, 1], "values": ["sensor.air", "light.lamp", "not an id"]}}""",
      )
    assertEquals(listOf("light.s0", "sensor.s1"), card.slotIds)
    assertEquals(listOf(1, 0), assertIs<AdaptedShape.Label>(card.shapes[1]).values)
  }

  test("a list's items know their row") {
    val card =
      adapt(
        """{"each": ["a", "b"], "let": {"y": {"mul": [{"get": "index"}, 2]}},
          "label": {"at": [0, {"get": "y"}], "text": {"get": "item"}}}""",
      )
    assertEquals(
      listOf("a" to 0f, "b" to 200f),
      card.shapes.map { assertIs<AdaptedShape.Label>(it).run { text to at.y } },
    )
  }

  test("a layer's report counts its items without saying what they are") {
    val card =
      adapt(
        """{"each": [[0, 0], [10, 5], null, [40, 0]], "as": "p",
          "marker": {"at": {"get": "p"}, "entity": "light.lamp"}}""",
        """{"each": {"get": "card.missing"}, "label": {"at": [0, 0], "text": "x"}}""",
      )
    assertEquals(
      listOf(
        AdaptedLayer("draw[0].marker", items = 4, drawn = 3, outside = 1, live = 3),
        AdaptedLayer("draw[1].label", items = null, drawn = 0, outside = 0, live = 0),
      ),
      card.layers,
    )
  }

  for ((doubt, layer) in
    listOf(
      AdaptedLayer.Doubt.Thick to """{"line": {"from": [0, 0], "to": [10, 5], "width": 9}}""",
      AdaptedLayer.Doubt.NotAnEntity to """{"marker": {"at": [0, 0], "entity": "device:1"}}""",
      AdaptedLayer.Doubt.NotAColor to
        """{"polygon": {"points": [[0, 0], [9, 0], [9, 5]], "fill": true}}""",
    )) {
    test("a layer that is likely wrong is doubted: $doubt") {
      assertEquals(mapOf(doubt to 1), adapt(layer).layers.single().doubts)
    }
  }

  test("a label that repeats the title is doubted") {
    val titled =
      layer("""{"label": {"at": [0, 0], "text": "Rows"}}""")
        .replaceFirst("{", """{"title": "Rows",""")
    val card = CardAdapter.parse(parse(titled)).adapt(CARD, home = HOME)
    assertEquals(mapOf(AdaptedLayer.Doubt.TitleAgain to 1), card.layers.single().doubts)
  }

  test("a path is told as never found only when it found nothing for any item") {
    val card =
      adapt(
        """{"each": [[0, 0], null], "as": "p",
          "marker": {"at": {"get": "p"}, "name": {"get": "p.nome"}, "icon": {"get": "crad.icon"}}}""",
      )
    assertEquals(listOf("p.nome", "crad.icon"), card.neverFound.sortedDescending())
  }

  test("a layer draws each item its condition keeps") {
    val card =
      adapt(
        """{"each": {"get": "card.names"}, "as": "n", "let": {"t": {"concat": [{"get": "n"}, "!"]}},
            "when": {"not": {"eq": [{"get": "n"}, "one"]}},
            "label": {"at": [0, 0], "text": {"get": "t"}}}""",
      )
    assertEquals(listOf("two!"), card.shapes.map { assertIs<AdaptedShape.Label>(it).text })
  }

  for ((what, adapter, path) in
    listOf(
      Triple("another integration's data", reads("lovelace/config/get"), "reads.data"),
      Triple("a command that writes", reads("houseplan/config/set"), "reads.data"),
      Triple("a core command", reads("get_states"), "reads.data"),
      Triple("a command dressed as a read", reads("houseplan/config/get\\nx"), "reads.data"),
      Triple(
        "an unknown expression",
        layer("""{"label": {"at": [0, 0], "text": {"fetch": "https://example.com"}}}"""),
        "draw[0].label.text.fetch",
      ),
      Triple("an unknown shape", layer("""{"script": {}}"""), "draw[0]"),
      Triple(
        "an unknown field",
        layer("""{"marker": {"at": [0, 0], "service": "lock.unlock"}}"""),
        "draw[0].marker.service",
      ),
      Triple(
        "too few arguments",
        layer("""{"label": {"at": [0, 0], "text": {"sub": [1]}}}"""),
        "draw[0].label.text.sub",
      ),
      Triple("a built-in card", ADAPTER.replace("custom:plan", "tile"), "card"),
      Triple("a newer version", ADAPTER.replace("\"v\": 1", "\"v\": 2"), "v"),
    )) {
    test("an adapter with $what is refused") {
      val refused = assertFailsWith<AdapterException> { CardAdapter.parse(parse(adapter)) }
      assertEquals(path, refused.path)
    }
  }

  test("an adapter can't run on") {
    // Each level multiplies the list by itself.
    var expression = """{"get": "card.long"}"""
    repeat(4) {
      expression = """{"map": {"in": {"get": "card.long"}, "as": "x$it", "to": $expression}}"""
    }
    val long = """{"type": "custom:plan", "long": [${List(200) { it }.joinToString()}]}"""
    assertFailsWith<AdapterException> {
      CardAdapter.parse(parse(layer("""{"label": {"at": [0, 0], "text": $expression}}""")))
        .adapt(parse(long))
    }
  }

  test("lists of lists of lists can't fill the memory") {
    // Forty names, each a list of the one before it twice: 2^40 items if anything walks them.
    val lets =
      (1..40).joinToString(prefix = "\"l0\": [1, 1], ") { i ->
        """"l$i": [{"get": "l${i - 1}"}, {"get": "l${i - 1}"}]"""
      }
    val adapter =
      layer(
          """{"label": {"at": [0, 0], "text": {"if": [{"eq": [{"get": "l40"}, {"get": "l39"}]}, "a", "b"]}}}""",
        )
        .replace("\"draw\"", "\"let\": {$lets}, \"draw\"")
    val drawn = CardAdapter.parse(parse(adapter)).adapt(CARD)
    assertEquals("b", assertIs<AdaptedShape.Label>(drawn.shapes.single()).text)
  }

  test("a colour made of colours made of colours is refused") {
    // Forty names, each choosing between the one before it twice: 2^40 colours if all are read.
    val lets =
      (1..40).joinToString(prefix = "\"c0\": \"active\", ") { i ->
        """"c$i": ["when_on", "light.lamp", {"get": "c${i - 1}"}, {"get": "c${i - 1}"}]"""
      }
    val adapter =
      layer("""{"line": {"from": [0, 0], "to": [1, 1], "color": {"get": "c40"}}}""")
        .replace("\"draw\"", "\"let\": {$lets}, \"draw\"")
    val parsed = CardAdapter.parse(parse(adapter))
    assertEquals(
      "has too many choices",
      assertFailsWith<AdapterException> { parsed.adapt(CARD) }.problem,
    )
  }

  test("a card can't be drawn without room") {
    val adapter = CardAdapter.parse(parse(ADAPTER.replace("[[0, 0], [10, 5]]", "[[1, 1], [1, 1]]")))
    assertEquals("bounds", assertFailsWith<AdapterException> { adapter.adapt(CARD) }.path)
  }

  test("one marker's toggle leaves the same entity's other markers alone") {
    val card =
      adapt(
        """{"marker": {"at": [1, 1], "entity": "light.lamp"}}""",
        """{"marker": {"at": [2, 1], "entity": "light.lamp", "tap": "toggle"}}""",
        """{"marker": {"at": [3, 1], "entity": "light.lamp"}}""",
        """{"label": {"at": [4, 1], "values": ["light.lamp"]}}""",
      )
    val taps =
      card.shapes.filterIsInstance<AdaptedShape.Marker>().map { card.entities[it.slot!!].toggles }
    assertEquals(listOf(false, true, false), taps)
    assertEquals(listOf("light.lamp", "light.lamp"), card.entities.map { it.entityId })
  }

  test("the played card names each entity and its tap") {
    val card =
      adapt(
        """{"marker": {"at": [1, 1], "entity": "light.lamp", "tap": "toggle"}}""",
        """{"marker": {"at": [1, 1], "entity": "lock.door", "tap": "toggle"}}""",
      )
    val played = card.playbackCard()
    assertEquals(listOf("light.lamp", "lock.door"), CardDesignSlots.slotEntities(played))
    assertTrue("""{"entity":"lock.door","tap_action":{"action":"more-info"}}""" in "${played.raw}")
  }
}

private const val ADAPTER =
  """{"v": 1, "card": "custom:plan", "integration": "houseplan",
      "bounds": [[0, 0], [10, 5]], "draw": []}"""

private fun layer(vararg layers: String) =
  ADAPTER.replace("\"draw\": []", "\"draw\": [${layers.joinToString()}]")

private fun reads(command: String) =
  ADAPTER.replace("\"draw\"", "\"reads\": {\"data\": {\"command\": \"$command\"}}, \"draw\"")

private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

private val CARD =
  parse(
    """{"type": "custom:plan", "names": ["one", "two"],
        "places": {"a.b": {"name": "dotted"}, "x": {"id": "k", "name": "indexed"}}}""",
  )

private val HOME =
  AdapterHome(
    entities =
      listOf(
        AdapterHome.Entity("sensor.lamp_signal", deviceId = "d1", category = "diagnostic"),
        AdapterHome.Entity("light.lamp", deviceId = "d1"),
        AdapterHome.Entity("sensor.air", areaId = "attic", deviceClass = "temperature"),
      ),
    devices = listOf(AdapterHome.Device("d1", name = "Lamp")),
  )

private fun adapt(vararg layers: String): AdaptedCard =
  CardAdapter.parse(parse(layer(*layers))).adapt(CARD, home = HOME)
