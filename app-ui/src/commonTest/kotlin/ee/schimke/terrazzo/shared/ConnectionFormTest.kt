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
}
