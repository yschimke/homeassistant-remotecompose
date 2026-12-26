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

  for ((typed, address) in
    listOf(
      "homeassistant.local:8123" to "http://homeassistant.local:8123",
      "192.168.1.5:8123" to "http://192.168.1.5:8123",
      "home.example.com" to "https://home.example.com",
      "https://homeassistant.local:8123" to "https://homeassistant.local:8123",
      "" to "",
    )) {
    test("\"$typed\" is $address in the desktop app") {
      assertEquals(address, serverAddress(typed, localHttp = true))
    }
  }

  for (url in
    listOf(
      "http://homeassistant.local:8123",
      "http://homeassistant:8123",
      "http://192.168.1.5:8123",
      "http://10.0.0.2:8123/",
      "http://172.20.0.2:8123",
      "http://127.0.0.1:8123",
      "http://[fd12:3456::1]:8123",
      "https://home.example.com",
    )) {
    test("the desktop app accepts $url") { assertTrue(validServerUrl(url, localHttp = true)) }
  }

  for (url in
    listOf(
      "http://home.example.com:8123",
      "http://8.8.8.8:8123",
      "http://172.32.0.1:8123",
      "http://10.evil.example",
      "http://192.168.1.5.example.com",
      "http://user:token@homeassistant.local:8123",
      "homeassistant.local:8123",
      "http://",
    )) {
    test("the desktop app refuses $url") { assertFalse(validServerUrl(url, localHttp = true)) }
  }

  test("a public http address says to use https") {
    assertEquals(
      "Use https:// for an address outside your home network.",
      serverUrlProblem("http://home.example.com", localHttp = true),
    )
  }
}
