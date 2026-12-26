package ee.schimke.ha.client.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.StarterDashboard.Kind
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.lovelaceConditions
import ee.schimke.ha.room.HaArea
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val StarterDashboardsTest by testSuite {
  test("a home with nothing to show gets no dashboards") {
    assertEquals(emptyList(), starterDashboards(home("sun.sun" to "above_horizon")))
  }

  test("only the kinds this home has devices for are offered") {
    val kinds = starterDashboards(home("light.desk" to "on")).map { it.kind }
    assertEquals(listOf(Kind.Home, Kind.Lights), kinds)
  }

  test("lights are grouped by room, with the loose ones after") {
    val snapshot =
      home("light.desk" to "on", "light.sofa" to "off", "light.hall" to "on")
        .placing("light.sofa" to "living", "light.desk" to "office")
    val lights = snapshot.starter(Kind.Lights)
    assertEquals(
      listOf("Living room", "Office", "Other lights", "Whole home"),
      lights.headings(),
    )
    assertEquals("3 lights", lights.contents)
  }

  test("a home with no rooms still gets an everyday dashboard") {
    val everyday =
      home("light.desk" to "on", "climate.hall" to "heat", "weather.home" to "sunny")
        .starter(Kind.Home)
    assertEquals(listOf("Right now", "Lights", "Heating and cooling"), everyday.headings())
  }

  test("a card's name in its room's section drops the room") {
    val snapshot =
      home("light.sofa" to "off").placing("light.sofa" to "living").named("Living room sofa lamp")
    assertEquals("Sofa lamp", snapshot.starter(Kind.Lights).card("light.sofa")["name"].text())
  }

  test("hidden, diagnostic and unavailable entities are left out") {
    val snapshot =
      home(
          "light.desk" to "on",
          "light.secret" to "on",
          "light.status_led" to "on",
          "light.gone" to "unavailable",
        )
        .copy(
          devices =
            mapOf(
              "light.secret" to DeviceInfo(hidden = true),
              "light.status_led" to DeviceInfo(entityCategory = "diagnostic"),
            ),
        )
    assertEquals(listOf("light.desk"), snapshot.starter(Kind.Lights).entities())
  }

  test("only a light that dims gets a brightness slider") {
    val snapshot =
      home("light.lamp" to "on", "light.relay" to "on")
        .with("light.lamp", "supported_color_modes", JsonArray(listOf(JsonPrimitive("color_temp"))))
        .with("light.relay", "supported_color_modes", JsonArray(listOf(JsonPrimitive("onoff"))))
    val lights = snapshot.starter(Kind.Lights)
    assertTrue("features" in lights.card("light.lamp"))
    assertFalse("features" in lights.card("light.relay"))
  }

  test("a garage door is security and a blind is not") {
    val snapshot =
      home("cover.garage" to "closed", "cover.blind" to "open")
        .with("cover.garage", "device_class", JsonPrimitive("garage"))
        .with("cover.blind", "device_class", JsonPrimitive("blind"))
    assertEquals(listOf("cover.garage"), snapshot.starter(Kind.Security).entities())
  }

  for (kind in listOf("motion", "smoke", "moisture")) test("a $kind sensor alone gets security") {
    val security =
      home("binary_sensor.hall" to "off")
        .with("binary_sensor.hall", "device_class", JsonPrimitive(kind))
        .starter(Kind.Security)
    assertEquals(listOf("binary_sensor.hall"), security.entities())
    assertEquals("1 sensor", security.contents)
  }

  testSuite("upkeep shows what needs someone") {
    val low = home("sensor.door_battery" to "9", "update.core" to "off").battery()
    val fine = home("sensor.door_battery" to "80", "update.core" to "off").battery()
    val updating = home("sensor.door_battery" to "80", "update.core" to "on").battery()
    for ((name, snapshot, shown) in
      listOf(
        Triple("a low battery", low, listOf("sensor.door_battery")),
        Triple("a waiting update", updating, listOf("update.core")),
        Triple("nothing wrong", fine, listOf("markdown")),
      )) test(name) {
      // Made while all was well, looked at now.
      val needsYou = fine.starter(Kind.Upkeep).sections().first().cards().drop(1)
      assertEquals(
        shown,
        needsYou
          .filter { lovelaceConditions(it["visibility"], snapshot) == true }
          .map { it["entity"].text() ?: it["type"].text() },
      )
    }
  }

  test("a dashboard's address steps past the ones taken") {
    val lights = home("light.desk" to "on").starter(Kind.Lights)
    assertEquals("my-lights", lights.freeUrlPath(listOf(null, "lovelace")))
    assertEquals("my-lights-3", lights.freeUrlPath(listOf("my-lights", "my-lights-2")))
  }

  test("what is offered can be saved and drawn: explicit views, and a hyphen in each address") {
    val snapshot =
      home(
        "light.desk" to "on",
        "lock.front" to "locked",
        "climate.hall" to "heat",
        "update.a" to "on",
      )
    val starters = starterDashboards(snapshot)
    assertEquals(Kind.entries, starters.map { it.kind })
    for (starter in starters) {
      assertTrue('-' in starter.freeUrlPath(emptyList()), starter.kind.name)
      assertNull(starter.config["strategy"], starter.kind.name)
      assertTrue(starter.sections().all { it.cards().size > 1 }, starter.kind.name)
    }
  }
}

private fun home(vararg states: Pair<String, String>) =
  HaSnapshot(states = states.associate { (id, state) -> id to EntityState(id, state) })

private fun HaSnapshot.placing(vararg rooms: Pair<String, String>) =
  copy(
    areas =
      mapOf("living" to HaArea("living", "Living room"), "office" to HaArea("office", "Office")),
    devices = rooms.associate { (id, area) -> id to DeviceInfo(areaId = area) },
  )

private fun HaSnapshot.with(id: String, key: String, value: JsonElement) =
  states.getValue(id).let { state ->
    copy(
      states =
        states + (id to state.copy(attributes = JsonObject(state.attributes + (key to value)))),
    )
  }

private fun HaSnapshot.named(name: String) =
  with(states.keys.single(), "friendly_name", JsonPrimitive(name))

private fun HaSnapshot.battery() =
  with("sensor.door_battery", "device_class", JsonPrimitive("battery"))

private fun HaSnapshot.starter(kind: Kind) = starterDashboards(this).single { it.kind == kind }

private fun StarterDashboard.sections() =
  config.getValue("views").jsonArray.single().jsonObject.getValue("sections").jsonArray.map {
    it.jsonObject
  }

private fun JsonObject.cards() = getValue("cards").jsonArray.map { it.jsonObject }

private fun StarterDashboard.headings() = sections().map { it.cards().first()["heading"].text() }

private fun StarterDashboard.entities() =
  sections().flatMap { it.cards() }.mapNotNull { it["entity"].text() }

private fun StarterDashboard.card(entityId: String) =
  sections().flatMap { it.cards() }.first { it["entity"].text() == entityId }

private fun JsonElement?.text() = this?.jsonPrimitive?.content
