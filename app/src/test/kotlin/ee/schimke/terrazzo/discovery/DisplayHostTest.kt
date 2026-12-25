package ee.schimke.terrazzo.discovery

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

/** How the "sign in again" line on the connect screen names the restored Home Assistant. */
val DisplayHostTest by testSuite {
  test("drops the scheme and keeps an explicit port") {
    assertEquals("192.168.1.50:8123", displayHost("http://192.168.1.50:8123"))
    assertEquals("homeassistant.local:8123", displayHost("http://homeassistant.local:8123"))
  }

  test("a url with no port is just the host") {
    assertEquals("ha.example.com", displayHost("https://ha.example.com"))
    assertEquals("ha.example.com", displayHost("https://ha.example.com/"))
  }

  test("something that is not a url is shown as it is") {
    assertEquals("homeassistant", displayHost("homeassistant"))
  }
}
