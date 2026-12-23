package ee.schimke.ha.client

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class InstanceConfigTest {

  private fun config(json: String) = instanceConfigOf(Json.parseToJsonElement(json).jsonObject)

  @Test
  fun readsTheUnitSystemsTemperatureUnit() {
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

  private fun publicUrl(urls: String, configured: String? = null) =
    publicUrlOf(Json.parseToJsonElement(urls).jsonObject, configured)

  @Test
  fun aCloudHomeWithNoConfiguredExternalUrlStillHasAPublicUrl() {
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

  @Test
  fun onlyAnHttpsAddressCountsAsPublic() {
    val http = """{"external": "http://home.example.org:8123", "cloud": null}"""
    assertNull(publicUrl(http))
    assertEquals(
      "https://abc.ui.nabu.casa",
      publicUrl("""{"external": "http://1.2.3.4:8123", "cloud": "https://abc.ui.nabu.casa"}"""),
    )
    assertNull(publicUrl("""{"internal": "https://192.168.1.5:8123", "external": null}"""))
  }

  @Test
  fun aServerWithoutNetworkUrlFallsBackToTheConfiguredExternalUrl() {
    assertEquals("https://home.example.org", publicUrl("{}", "https://home.example.org"))
    assertNull(publicUrl("{}"))
  }

  @Test
  fun aConfigWithoutAUnitSystemHasNoTemperatureUnit() {
    assertNull(config("""{"version": "2026.10.2"}""").temperatureUnit)
  }

  @Test
  fun readsTheLoadedComponents() {
    val config = config("""{"components": ["lovelace", "terrazzo", "sensor.template"]}""")
    assertEquals(setOf("lovelace", "terrazzo", "sensor.template"), config.components)
    assertEquals(emptySet(), config("""{"version": "2026.10.2"}""").components)
  }
}
