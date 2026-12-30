package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val strips = HomeScope(EntityRule(integration = "wled")).filter(testHome)

private fun plan(groups: String, home: ee.schimke.ha.model.HaSnapshot = testHome) =
  planHome(template(groups), home, deviceNames)

private fun HomePlan.cards() = groups.flatMap { g -> g.items.flatMap { it.cards } }.map { it.raw }

val HomePlanTest by testSuite {
  test("a card for each device, with its entities and names") {
    val plan =
      plan(
        """{"match":{"integration":"wled","domain":"light"},
          "entities":{"light":{"domain":"light"}},
          "cards":[{"type":"tile","entity":"{light}","name":"{device}"}]}""",
        strips,
      )
    assertEquals(
      listOf(
        json("""{"type":"tile","entity":"light.kitchen","name":"Kitchen strip"}"""),
        json("""{"type":"tile","entity":"light.porch","name":"Porch strip"}"""),
      ),
      plan.cards(),
    )
    assertEquals(listOf("0:d1", "0:d2"), plan.groups.single().items.map { it.key })
  }

  test("a device without a needed entity is left out") {
    val plan =
      plan(
        """{"match":{"domain":"light"},
          "entities":{"preset":{"translation_key":"preset"}},
          "cards":[{"type":"tile","entity":"{preset}"}]}""",
        strips,
      )
    assertEquals(listOf(json("""{"type":"tile","entity":"select.kitchen_preset"}""")), plan.cards())
  }

  test("a missing optional entity takes the smallest thing that names it") {
    val plan =
      plan(
        """{"match":{"domain":"light"},
          "entities":{"light":{"domain":"light"},"preset":{"domain":"select","optional":true}},
          "cards":[{"type":"entities","entities":[{"entity":"{light}"},{"entity":"{preset}"}]},
            {"type":"tile","entity":"{preset}"}]}""",
        strips,
      )
    assertEquals(
      listOf(
        json(
          """{"type":"entities","entities":[{"entity":"light.kitchen"},{"entity":"select.kitchen_preset"}]}""",
        ),
        json("""{"type":"tile","entity":"select.kitchen_preset"}"""),
        json("""{"type":"entities","entities":[{"entity":"light.porch"}]}"""),
      ),
      plan.cards(),
    )
  }

  test("a template with a limit below 0 is refused") {
    assertFailsWith<TemplateException> {
      AppTemplate.parse("""{"id":"a","groups":[{"limit":-1,"cards":[{"type":"clock"}]}]}""", "a")
    }
  }

  test("entities under a limit, lowest first") {
    val plan =
      plan(
        """{"each":"entity","match":{"device_class":"battery"},"where":[{"below":90}],
          "sort":{"by":"state"},"limit":2,
          "cards":[{"type":"gauge","entity":"{entity}","name":"{entity.name}"}]}""",
      )
    assertEquals(
      listOf("Remote battery".asJson(), "Phone battery".asJson()),
      plan.cards().map { it["name"] },
    )
  }

  test("one card for them all") {
    val plan =
      plan(
        """{"each":"all","match":{"device_class":"battery"},"where":[{"state":["unavailable"]}],
          "cards":[{"type":"entities","entities":"{entities}"}]}""",
      )
    assertEquals(
      listOf(json("""{"type":"entities","entities":["sensor.broken_battery"]}""")),
      plan.cards(),
    )
  }

  test("one card for the first of them") {
    val plan =
      plan(
        """{"each":"all","match":{"device_class":"battery"},"where":[{"above":-1}],
          "sort":{"by":"state"},"limit":1,"cards":[{"type":"entities","entities":"{entities}"}]}""",
      )
    assertEquals(
      listOf(json("""{"type":"entities","entities":["sensor.remote_battery"]}""")),
      plan.cards(),
    )
  }

  test("a group nothing fits is left out") {
    val plan =
      plan(
        """{"title":"Printers","match":{"integration":"bambu_lab"},"cards":[{"type":"clock"}]}""",
      )
    assertEquals(true, plan.isEmpty)
  }

  test("a card that requires what an entity lacks is left out, and never says so") {
    val plan =
      plan(
        """{"each":"entity","match":{"device_class":"battery"},"where":[{"below":10}],
          "cards":[{"require":"{entity.entity_picture}","type":"picture"},
            {"require":"{entity.device_class}","type":"clock"}]}""",
      )
    assertEquals(listOf(json("""{"type":"clock"}""")), plan.cards())
  }

  for (state in listOf("unknown", "unavailable")) {
    test("a card that names a state is left out while that is $state") {
      val door = testHome.states.getValue("lock.front")
      val plan =
        plan(
          """{"each":"entity","match":{"domain":"lock"},"cards":[
            {"type":"markdown","content":"{entity.state}"},{"type":"clock"}]}""",
          testHome.copy(
            states = testHome.states + (door.entityId to door.copy(state = state)),
          ),
        )
      assertEquals(listOf(json("""{"type":"clock"}""")), plan.cards())
    }
  }

  test("Jinja in a card stays as it is") {
    val plan =
      plan(
        """{"each":"entity","match":{"domain":"lock"},
          "cards":[{"type":"markdown","content":"{entity.name}: {{ states('lock.front') }}"}]}""",
      )
    assertEquals(
      "Front door: {{ states('lock.front') }}".asJson(),
      plan.cards().single()["content"],
    )
  }

  for ((pattern, found) in
    mapOf(
      "ESP32" to 1,
      "esp*" to 2,
      "*8266" to 1,
      "E*P*2" to 1,
      "ESP" to 0,
      "*x*" to 0,
      "!ESP32" to 1,
      "!esp*" to 0,
    )) {
    test("model $pattern fits $found strips") {
      val plan =
        plan(
          """{"match":{"domain":"light","model":"$pattern"},"cards":[{"type":"clock"}]}""",
          strips,
        )
      assertEquals(found, plan.groups.sumOf { it.items.size })
    }
  }

  for ((what, text) in
    mapOf(
      "a name it doesn't define" to
        """{"id":"test","groups":[{"cards":[{"type":"tile","entity":"{lamp}"}]}]}""",
      "no cards" to """{"id":"test","groups":[{"cards":[]}]}""",
      "a newer schema" to """{"id":"test","schema":2}""",
      "another app's id" to """{"id":"other"}""",
      "something that isn't JSON" to "<html>",
      "a sort by an unknown entity" to
        """{"id":"test","groups":[{"sort":{"entity":"x"},"cards":[{"type":"clock"}]}]}""",
    )) {
    test("a template with $what is refused") {
      assertFailsWith<TemplateException> { AppTemplate.parse(text, "test") }
    }
  }
}
