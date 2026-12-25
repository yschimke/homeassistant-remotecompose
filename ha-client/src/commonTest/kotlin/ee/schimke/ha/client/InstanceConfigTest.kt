package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

val InstanceConfigTest by testSuite {
  test("reads the unit systems temperature unit") {
    val config =
      config(
        """
        {
          "version": "2026.10.2",
          "location_name": "Home",
          "internal_url": null,
          "external_url": "https://example.ui.nabu.casa",
          "unit_system": {"length": "mi", "mass": "lb", "temperature": "°F", "volume": "gal"}
        }
        """,
      )
    assertEquals("°F", config.temperatureUnit)
    assertEquals("2026.10.2", config.version)
    assertNull(config.internalUrl)
    assertEquals("https://example.ui.nabu.casa", config.externalUrl)
  }

  test("a cloud home with no configured external url still has a public url") {
    assertEquals(
      "https://home.example.org",
      publicUrl(
        """
        {
          "internal": "http://homeassistant:8123",
          "external": "https://home.example.org/",
          "cloud": "https://home.example.org"
        }
        """,
      ),
    )
  }

  test("only an https address counts as public") {
    val http = """{"external": "http://home.example.org:8123", "cloud": null}"""
    assertNull(publicUrl(http))
    assertEquals(
      "https://abc.ui.nabu.casa",
      publicUrl("""{"external": "http://1.2.3.4:8123", "cloud": "https://abc.ui.nabu.casa"}"""),
    )
    assertNull(publicUrl("""{"internal": "https://192.168.1.5:8123", "external": null}"""))
  }

  test("a server without network url falls back to the configured external url") {
    assertEquals("https://home.example.org", publicUrl("{}", "https://home.example.org"))
    assertNull(publicUrl("{}"))
  }

  test("a config without a unit system has no temperature unit") {
    assertNull(config("""{"version": "2026.10.2"}""").temperatureUnit)
  }

  test("reads the loaded components") {
    val config = config("""{"components": ["lovelace", "terrazzo", "sensor.template"]}""")
    assertEquals(setOf("lovelace", "terrazzo", "sensor.template"), config.components)
    assertEquals(emptySet(), config("""{"version": "2026.10.2"}""").components)
  }
}

private fun config(json: String) = instanceConfigOf(Json.parseToJsonElement(json).jsonObject)

private fun publicUrl(urls: String, configured: String? = null) =
  publicUrlOf(Json.parseToJsonElement(urls).jsonObject, configured)
