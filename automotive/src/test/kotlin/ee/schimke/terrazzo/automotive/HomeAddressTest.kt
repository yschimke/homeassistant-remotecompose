package ee.schimke.terrazzo.automotive

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

val HomeAddressTest by testSuite {
  test("an address as people type it") {
    assertEquals("https://example.ui.nabu.casa", homeAddress(" example.ui.nabu.casa/ "))
    assertEquals("https://ha.example.com:8443", homeAddress("ha.example.com:8443"))
    assertEquals("https://ha.example.com", homeAddress("https://ha.example.com/lovelace/0"))
    assertEquals("http://homeassistant.local:8123", homeAddress("homeassistant.local:8123"))
    assertEquals("http://192.168.1.50:8123", homeAddress("192.168.1.50:8123"))
  }

  test("only an address at home needs the local network") {
    assertTrue(needsLocalNetwork("http://homeassistant.local:8123", sdk = 37))
    assertTrue(needsLocalNetwork("http://192.168.1.50:8123", sdk = 36))
    assertFalse(needsLocalNetwork("http://192.168.1.50:8123", sdk = 35))
    assertFalse(needsLocalNetwork("https://example.ui.nabu.casa", sdk = 37))
  }

  test("what is no address") {
    assertNull(homeAddress(""))
    assertNull(homeAddress("my home"))
    assertNull(homeAddress("ftp://ha.example.com"))
  }
}
