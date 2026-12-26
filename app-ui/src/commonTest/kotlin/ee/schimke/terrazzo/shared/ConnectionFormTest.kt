package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.*

val ConnectionFormTest by testSuite {
  for (url in listOf("https://home.example.com", "https://192.168.1.5:8123")) {
    test("accepts $url") { assertTrue(validServerUrl(url)) }
  }

  for (url in
    listOf(
      "http://192.168.1.5:8123",
      "https://",
      "file:///tmp/home",
      "https://bad host",
      "https://user:token@home.example.com",
      "https://home.example.com?token=x",
      "https://home.example.com#token",
    )) {
    test("refuses $url") { assertFalse(validServerUrl(url)) }
  }

  for ((typed, address) in
    listOf(
      " home.example.com " to "https://home.example.com",
      "https://home.example.com" to "https://home.example.com",
      // Kept as typed: the form says why it needs https rather than guess.
      "http://192.168.1.5:8123" to "http://192.168.1.5:8123",
      "" to "",
    )) test("\"$typed\" is $address") { assertEquals(address, serverAddress(typed)) }
}
