package ee.schimke.terrazzo.discovery

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val HomeAddressTest by testSuite {
  for ((typed, address) in
    listOf(
      "homeassistant.local" to "http://homeassistant.local:8123",
      "homeassistant" to "http://homeassistant:8123",
      " 192.168.1.20 " to "http://192.168.1.20:8123",
      "192.168.1.20:8124" to "http://192.168.1.20:8124",
      "http://homeassistant.local:8123/" to "http://homeassistant.local:8123",
      "http://homeassistant.local" to "http://homeassistant.local",
      "HTTP://192.168.1.20:8123/lovelace/0" to "http://192.168.1.20:8123",
      "https://home.example.com/dashboard-hall/0?edit=1" to "https://home.example.com",
      "home.example.com" to "https://home.example.com",
      "home.example.com:8443" to "https://home.example.com:8443",
      "https://example.com/ha/" to "https://example.com/ha",
      "https://example.com/demo-ha" to "https://example.com/demo-ha",
      "" to "",
    )) test("\"$typed\" is $address") { assertEquals(address, homeAddress(typed)) }
}
