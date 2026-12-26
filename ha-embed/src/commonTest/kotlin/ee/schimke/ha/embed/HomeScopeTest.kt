package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.components.ActionConfirmation
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private val scope = HomeScope(EntityRule(integration = "wled"), EntityRule(domain = "lock"))
private val home = scope.filter(testHome)

private fun call(domain: String, service: String, entity: String?, data: String = "{}") =
  HaAction.CallService(domain, service, entity, json(data))

val HomeScopeTest by testSuite {
  test("only entities a rule allows, and the sun, are kept") {
    assertEquals(
      setOf(
        "light.kitchen",
        "sensor.kitchen_wifi",
        "select.kitchen_preset",
        "light.porch",
        "lock.front",
        "sun.sun",
      ),
      home.states.keys,
    )
    assertNull(home.devices["light.lamp"])
  }

  test("a rule's fields all have to fit") {
    val both = HomeScope(EntityRule(integration = "wled", domain = "light")).filter(testHome)
    assertEquals(setOf("light.kitchen", "light.porch", "sun.sun"), both.states.keys)
  }

  test("a control in scope runs") {
    val tap = scope.judge(HaAction.Toggle("light.kitchen"), home)
    assertEquals(CardTap.Call(call("light", "toggle", "light.kitchen")), tap)
  }

  test("a card's own question is asked") {
    val asked = HaAction.Toggle("light.kitchen", ActionConfirmation("Sure?"))
    assertEquals("Sure?", assertIs<CardTap.Call>(scope.judge(asked, home)).question)
  }

  for ((what, action) in
    mapOf(
      "an entity outside it" to HaAction.Toggle("light.lamp"),
      "an entity in the data" to
        call("light", "turn_on", "light.kitchen", """{"entity_id":["light.lamp"]}"""),
      "an unreadable target" to call("light", "turn_on", null, """{"entity_id":{"a":1}}"""),
      "a room" to call("light", "turn_on", "light.kitchen", """{"area_id":"kitchen"}"""),
      "no entity" to call("script", "good_night", null),
      "another domain's service" to call("shell_command", "x", "light.kitchen"),
      "a general service that isn't a switch" to call("homeassistant", "restart", "light.kitchen"),
      "a lock" to call("lock", "unlock", "lock.front"),
      "a page over plain http" to HaAction.Url("http://example.com"),
      "details of an entity outside it" to HaAction.MoreInfo("light.lamp"),
    )) {
    test("an action on $what is refused") {
      assertIs<CardTap.Refused>(scope.judge(action, home))
    }
  }

  test("a lock an app may control asks first, by name") {
    val trusted = HomeScope(scope.rules, allowHighRisk = true)
    val tap = assertIs<CardTap.Call>(trusted.judge(call("lock", "unlock", "lock.front"), home))
    assertEquals("Unlock Front door?", tap.question)
  }

  test("a read-only app runs nothing") {
    val quiet = HomeScope(scope.rules, readOnly = true)
    assertIs<CardTap.Refused>(quiet.judge(HaAction.Toggle("light.kitchen"), home))
  }

  test("a home's own dashboard can't show more than the scope") {
    val cards =
      listOf(
          """{"type":"tile","entity":"light.lamp"}""",
          """{"type":"tile","entity":"light.porch"}""",
          """{"type":"entities","entities":["light.lamp",{"entity":"light.kitchen"}]}""",
          """{"type":"entities","entities":["light.lamp"]}""",
          """{"type":"vertical-stack","cards":[{"type":"tile","entity":"light.lamp"}]}""",
        )
        .map { cardOf(json(it)) }
    val plan = customPlan(cards, template(""), HomeState(snapshot = home))
    assertEquals<List<CardConfig>>(
      listOf(
          """{"type":"tile","entity":"light.porch"}""",
          """{"type":"entities","entities":[{"entity":"light.kitchen"}]}""",
        )
        .map { cardOf(json(it)) },
      plan.groups.single().items.flatMap { it.cards },
    )
  }
}
