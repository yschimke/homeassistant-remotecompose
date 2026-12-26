package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val HomeAddressTest by testSuite {
  for ((typed, address) in
    mapOf(
      "homeassistant.local" to "http://homeassistant.local:8123",
      " 192.168.1.20:8123 " to "http://192.168.1.20:8123",
      "http://10.0.0.2" to "http://10.0.0.2",
      "https://Home.Example.com/lovelace/0" to "https://home.example.com",
      "home.example.com" to "https://home.example.com",
      "home.example.com:8443" to "https://home.example.com:8443",
      "ha.tailnet.ts.net" to "https://ha.tailnet.ts.net",
      "100.100.1.1:8123" to "http://100.100.1.1:8123",
      "http://[fe80::1]:8123" to "http://[fe80::1]:8123",
      "http://home.example.com" to null,
      "http://172.32.0.1" to null,
      "http://192.168.1.20.example.com" to null,
      "https://user:pass@home.example.com" to null,
      "ftp://10.0.0.2" to null,
      "my home" to null,
      "" to null,
    )) {
    test("\"$typed\" is ${address ?: "refused"}") {
      assertEquals(address, HomeAddress.parse(typed)?.value)
    }
  }
}
