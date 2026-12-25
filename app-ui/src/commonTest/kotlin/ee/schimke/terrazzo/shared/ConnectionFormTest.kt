package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.*

val ConnectionFormTest by testSuite {
  test("requires https without embedded credentials") {
    assertTrue(validServerUrl("https://home.example.com"))
    assertTrue(validServerUrl("https://192.168.1.5:8123"))
    listOf(
        "http://192.168.1.5:8123",
        "https://",
        "file:///tmp/home",
        "https://bad host",
        "https://user:token@home.example.com",
        "https://home.example.com?token=x",
        "https://home.example.com#token",
      )
      .forEach { assertFalse(validServerUrl(it), it) }
  }
}
