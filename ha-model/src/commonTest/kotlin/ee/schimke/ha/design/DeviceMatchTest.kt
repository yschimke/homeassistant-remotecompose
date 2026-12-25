package ee.schimke.ha.design

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

val DeviceMatchTest by testSuite {
  test("every set field must match ignoring case") {
    assertTrue(DeviceMatch(integration = "VAILLANT").matches(boiler))
    assertTrue(DeviceMatch(manufacturer = "vaillant", model = "ecoTEC plus 832").matches(boiler))
    assertFalse(DeviceMatch(integration = "vaillant", model = "aroTHERM").matches(boiler))
    assertFalse(DeviceMatch(manufacturer = "Vaillant").matches(DeviceInfo(integration = "mqtt")))
  }

  test("a model pattern takes wildcards") {
    assertTrue(DeviceMatch(model = "ecoTEC*").matches(boiler))
    assertTrue(DeviceMatch(model = "*plus*").matches(boiler))
    assertFalse(DeviceMatch(model = "ecoTEC").matches(boiler))
    // Pattern text is literal apart from `*`.
    assertFalse(DeviceMatch(model = "ecoTEC.plus*").matches(boiler))
  }

  test("an empty match matches nothing") {
    assertFalse(DeviceMatch().matches(boiler))
  }

  test("the most specific match wins then the generic design") {
    val candidates =
      listOf<Pair<DeviceMatch?, String>>(
        null to "generic",
        DeviceMatch(integration = "vaillant") to "vaillant",
        DeviceMatch(integration = "vaillant", model = "ecoTEC*") to "ecotec",
        DeviceMatch(integration = "nibe") to "nibe",
      )
    assertEquals("ecotec", DeviceMatch.pick(candidates, boiler))
    assertEquals("vaillant", DeviceMatch.pick(candidates, boiler.copy(model = "aroTHERM")))
    assertEquals("generic", DeviceMatch.pick(candidates, DeviceInfo(integration = "mqtt")))
    assertEquals("generic", DeviceMatch.pick(candidates, null))
    assertNull(DeviceMatch.pick(candidates.drop(1), DeviceInfo(integration = "mqtt")))
  }

  test("a model design beats a brand design that sets more fields") {
    val candidates =
      listOf<Pair<DeviceMatch?, String>>(
        DeviceMatch(integration = "vaillant", manufacturer = "Vaillant") to "brand",
        DeviceMatch(model = "ecoTEC*") to "model",
        DeviceMatch(translationKey = "flow_temperature") to "role",
      )
    assertEquals("model", DeviceMatch.pick(candidates, boiler))
    assertEquals("brand", DeviceMatch.pick(candidates, boiler.copy(model = "aroTHERM")))
    assertEquals(
      "role",
      DeviceMatch.pick(candidates, DeviceInfo(translationKey = "flow_temperature")),
    )
  }

  test("within a scope more fields rank higher") {
    val brand = DeviceMatch(integration = "vaillant")
    val brandRole = DeviceMatch(integration = "vaillant", translationKey = "flow_temperature")
    assertTrue(brandRole.rank > brand.rank)
    assertTrue(brand.rank > DeviceMatch(translationKey = "flow_temperature").rank)
    assertTrue(
      DeviceMatch(model = "ecoTEC*").rank >
        DeviceMatch(integration = "vaillant", manufacturer = "v", translationKey = "t").rank,
    )
    assertEquals(DeviceScope.Model, DeviceMatch(manufacturer = "v", model = "x").scope)
    assertEquals(0, DeviceMatch().rank)
    assertNull(DeviceMatch(model = " ").scope)
  }

  test("matches that differ only in case normalize to the same match") {
    assertEquals(
      DeviceMatch(manufacturer = "vaillant", model = "ecotec*"),
      DeviceMatch(manufacturer = " Vaillant ", model = "ecoTEC*", integration = " ").normalized(),
    )
    assertEquals(0, DeviceMatch(integration = "  ").normalized().specificity)
  }

  test("a class design matches any device of that class below every other scope") {
    val garage = DeviceMatch(deviceClass = "garage")
    val opener =
      DeviceInfo(integration = "ratgdo", manufacturer = "Chamberlain", deviceClass = "Garage")
    assertEquals(DeviceScope.Class, garage.scope)
    assertTrue(garage.matches(opener))
    assertTrue(!garage.matches(opener.copy(deviceClass = "gate")))
    assertTrue(!garage.matches(opener.copy(deviceClass = null)))
    assertTrue(DeviceMatch(translationKey = "door").rank > garage.rank)
    assertTrue(garage.rank > DeviceMatch().rank)
    assertEquals("garage", DeviceMatch(deviceClass = " Garage ").normalized().deviceClass)
  }
}

private val boiler =
  DeviceInfo(
    integration = "vaillant",
    manufacturer = "Vaillant",
    model = "ecoTEC plus 832",
    translationKey = "flow_temperature",
  )
