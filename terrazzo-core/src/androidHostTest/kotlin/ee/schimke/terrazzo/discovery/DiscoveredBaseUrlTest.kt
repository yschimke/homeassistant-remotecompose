package ee.schimke.terrazzo.discovery

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val DiscoveredBaseUrlTest by testSuite {
  test("prefers the advertised internal url then base url") {
    assertEquals(
      "http://ha.lan:8123",
      discoveredBaseUrl("http://ha.lan:8123", "https://ha.example", "192.168.1.5", 8123),
    )
    assertEquals(
      "https://ha.example",
      discoveredBaseUrl(null, "https://ha.example", "192.168.1.5", 8123),
    )
  }

  test("unset urls advertised as empty strings fall back to the address") {
    assertEquals("http://192.168.1.5:8123", discoveredBaseUrl("", "", "192.168.1.5", 8123))
    assertEquals("http://192.168.1.5:8123", discoveredBaseUrl(" ", null, "192.168.1.5", 8123))
  }

  test("ipv6 addresses are bracketed with their zone escaped") {
    assertEquals("http://[fd00::5]:8123", discoveredBaseUrl(null, null, "fd00::5", 8123))
    assertEquals(
      "http://[fe80::1%25wlan0]:8123",
      discoveredBaseUrl(null, null, "fe80::1%wlan0", 8123),
    )
  }

  test("no url and no address is not an instance") {
    assertNull(discoveredBaseUrl(null, "", null, 8123))
  }
}
